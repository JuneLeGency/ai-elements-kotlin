package dev.ai.elements.demo

import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import android.content.Context
import android.content.ContentValues
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.util.UUID
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.isEnabled
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.chat.ChatState
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URL

/**
 * The app as a pure client of remote agents, end to end against the reference server
 * (`server/main.py`: Pydantic AI + Harness, AG-UI 1.0, AI SDK 6, A2A 1.0). The server's
 * offline scripted model picks a capability by keyword, so no model key is needed.
 * Skips when the server is not reachable (override with `-e agentServer <url>`).
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class CapabilitiesFlowTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val server = InstrumentationRegistry.getArguments().getString("agentServer") ?: "http://10.0.2.2:8788"
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun checkServer() = assumeTrue("Agent server not reachable at $server", reachable("$server/health"))

    @After
    fun tearDown() {
        scenario?.close()
    }

    private fun launchWith(kind: ProviderKind) {
        resetDemoApp(ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK })
        val activity = ActivityScenario.launch(MainActivity::class.java)
        scenario = activity
        compose.connectRemoteAgent(activity, kind, server)
    }

    private fun send(prompt: String) {
        // An IME transition can move the composer between locating a node and tapping it.
        compose.onNodeWithTag("prompt-input").performTextReplacement(prompt)
        compose.onNodeWithTag("prompt-input").assertTextEquals(prompt)
        compose.waitUntilAtLeastOneExists(hasTestTag("send-button") and isEnabled(), 10_000)
        compose.onNodeWithTag("send-button").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun scrollTo(tag: String) = compose.onNodeWithTag("conversation").performScrollToNode(hasTestTag(tag))

    @Test
    fun agUi_subAgentDelegation_rendersAsSubagent() {
        launchWith(ProviderKind.AG_UI)
        send("please delegate this")
        compose.awaitTurnEnd(60_000)
        scrollTo("subagent-researcher")
    }

    @Test
    fun agUi_interrupt_approvalInTheUi_resumesTheRun() {
        launchWith(ProviderKind.AG_UI)
        send("save a note")
        compose.waitUntil(60_000) { compose.onAllNodesWithTag("approve").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("approve").performClick()
        compose.awaitTurnEnd(60_000)
        scrollTo("tool-save_note")
        compose.onNodeWithTag("conversation").performScrollToNode(hasText("Saved note", substring = true))
    }

    /** AG-UI approve-with-edits: the server (Pydantic AI) runs the call with the arguments the user edited. */
    @Test
    fun agUi_interrupt_editArgumentsBeforeApproving() {
        launchWith(ProviderKind.AG_UI)
        send("save a note")
        compose.waitUntil(60_000) { compose.onAllNodesWithTag("approval-more").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("approval-more").performClick()
        compose.onNodeWithTag("edit-and-approve", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("edit-arguments").performTextReplacement("""{"title":"Edited in the app","content":"From the approval card"}""")
        scenario!!.hideKeyboard()
        compose.waitForIdle()
        compose.onNodeWithTag("edit-and-approve-send", useUnmergedTree = true).performClick()
        compose.waitUntil(60_000) {
            runCatching { compose.onNodeWithTag("conversation").performScrollToNode(hasText("Saved note “Edited in the app”", substring = true)) }.isSuccess
        }
    }

    /** AI SDK 6 approval with a reason: the call is denied and the reason is kept with it. */
    @Test
    fun aiSdk_approval_denyWithAReason() {
        launchWith(ProviderKind.AGENT_SERVER)
        lateinit var model: ChatViewModel
        requireNotNull(scenario).onActivity { model = ViewModelProvider(it)[ChatViewModel::class.java] }
        send("save a note")
        compose.waitUntil(60_000) { compose.onAllNodesWithTag("approval-more").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("approval-more").performClick()
        compose.onNodeWithTag("deny-with-reason", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("deny-reason").performTextReplacement("Not today")
        scenario!!.hideKeyboard()
        compose.waitForIdle()
        compose.onNodeWithTag("deny-with-reason-send", useUnmergedTree = true).performClick()

        val denied = runBlocking {
            withTimeoutOrNull(60_000) {
                model.chatState.first { state ->
                    !state.isBusy && state.messages.lastOrNull()?.parts?.filterIsInstance<ToolPart>()?.any { tool ->
                        tool.name == "save_note" && tool.state == ToolState.OUTPUT_DENIED && tool.errorText == "Not today"
                    } == true
                }
            }
        }
        checkNotNull(denied) { "Did not receive the denied save_note result. Chat status: ${model.chatState.value.status}" }
        assertTrue(denied.error == null)
        val saved = java.io.File(context.filesDir, "conversations.json")
        compose.waitUntil(10_000) { saved.exists() && saved.readText().contains("Not today") }
        assertTrue(saved.readText().contains("OUTPUT_DENIED"))
    }

    @Test
    fun aiSdk_skillLoad_andPlan() {
        launchWith(ProviderKind.AGENT_SERVER)
        send("use a skill")
        compose.awaitTurnEnd(60_000)
        scrollTo("tool-load_capability")
        send("make a plan")
        compose.waitUntil(60_000) { runCatching { scrollTo("data-plan") }.isSuccess }
    }

    /** Generative UI round trip: the agent sends an A2UI form, the user fills and submits it, the agent acts on it. */
    private fun a2uiBookingRoundTrip(kind: ProviderKind) {
        launchWith(kind)
        lateinit var model: ChatViewModel
        requireNotNull(scenario).onActivity { model = ViewModelProvider(it)[ChatViewModel::class.java] }
        send("Find me a hotel in Kyoto.")
        requireNotNull(scenario).hideKeyboard()
        // createSurface may precede updateComponents. Wait for the settled turn and
        // both controls on this surface, not a transient row during streaming.
        val surface = hasTestTag("a2ui-surface-booking-kyoto")
        val book = hasTestTag("a2ui-book") and hasAnyAncestor(surface)
        val guest = hasTestTag("a2ui-guest") and hasAnyAncestor(surface)
        compose.waitUntil(60_000) {
            val state = model.chatState.value
            !state.isBusy && state.messages.any { message ->
                message.parts.filterIsInstance<DataPart>().any { it.name == DataPart.A2UI }
            } && runCatching {
                compose.onNodeWithTag("conversation").performScrollToNode(book)
                compose.onNode(guest).assertExists()
                compose.onNode(book).assertExists()
            }.isSuccess
        }
        compose.onNode(book).assertIsNotEnabled() // the guest name is required
        compose.onNode(guest).performTextReplacement("Jane")
        // Close the keyboard first: on a tablet it re-lays out the screen and would move the button.
        scenario!!.hideKeyboard()
        compose.waitForIdle()
        compose.onNodeWithTag("conversation").performScrollToNode(book)
        compose.onNode(book).assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        // The action's userMessage becomes the user's turn; wait for the agent's tool call on it
        // (an earlier turn's actions row would satisfy awaitTurnEnd too early).
        compose.waitUntil(60_000) { runCatching { scrollTo("tool-confirm_booking") }.isSuccess }
        // The tool's result carries the submitted form (a real model may word its reply differently):
        // open the tool call and find it there.
        val booked = hasText("Booked a deluxe room at Hotel Lumen for Jane", substring = true)
        compose.waitUntil(60_000) {
            runCatching { compose.onNodeWithTag("conversation").performScrollToNode(booked) }.isSuccess || runCatching {
                scrollTo("tool-confirm_booking")
                compose.onNodeWithTag("tool-confirm_booking").performClick()
                compose.onNodeWithTag("conversation").performScrollToNode(booked)
            }.isSuccess
        }
    }

    private fun supportingPdfRoundTrip(kind: ProviderKind) {
        assumeTrue("Pass attachmentPicker=true on an English Android test device",
            Build.VERSION.SDK_INT >= 29 && InstrumentationRegistry.getArguments().getString("attachmentPicker") == "true")
        val resolver = context.contentResolver
        val filename = "sample-support-${UUID.randomUUID().toString().take(8)}.pdf"
        val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }))
        try {
            val document = PdfDocument()
            try {
                val page = document.startPage(PdfDocument.PageInfo.Builder(100, 100, 1).create())
                document.finishPage(page)
                checkNotNull(resolver.openOutputStream(uri)).use(document::writeTo)
            } finally {
                document.close()
            }
            launchWith(kind)
            send("Supporting PDF demo")
            compose.waitUntil(60_000) { runCatching { scrollTo("a2ui-attach") }.isSuccess }
            compose.waitUntil(60_000) { compose.onAllNodesWithTag("stop-button").fetchSemanticsNodes().isEmpty() }
            val picker = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            val control = compose.onNodeWithTag("a2ui-attach")
            control.performClick()
            check(picker.wait(Until.hasObject(By.pkg("com.google.android.documentsui").depth(0)), 10_000))
            picker.pressBack()
            compose.onNodeWithText("Supporting PDF received").assertDoesNotExist()
            scrollTo("a2ui-attach")
            control.performClick()
            val file = By.text(filename)
            if (!picker.wait(Until.hasObject(file), 3_000)) {
                picker.findObject(By.desc("Show roots"))?.click()
                checkNotNull(picker.wait(Until.findObject(By.text("Downloads")), 10_000)).click()
            }
            checkNotNull(picker.wait(Until.findObject(file), 15_000)).click()
            val receipt = hasText("Supporting PDF received")
            compose.waitUntil(60_000) {
                runCatching { compose.onNodeWithTag("conversation").performScrollToNode(receipt) }.isSuccess
            }
            compose.onNode(receipt).assertExists()
        } finally {
            resolver.delete(uri, null, null)
        }
    }

    @Test
    fun agUi_supportingPdf_pickerAndReceipt() = supportingPdfRoundTrip(ProviderKind.AG_UI)

    @Test
    fun aiSdk_supportingPdf_pickerAndReceipt() = supportingPdfRoundTrip(ProviderKind.AGENT_SERVER)

    private fun awaitSettledCard(model: ChatViewModel, expected: String): String {
        fun surfaces(state: ChatState) = state.messages.asReversed().asSequence()
            .flatMap { it.parts.filterIsInstance<DataPart>() }
            .filter { it.name == DataPart.A2UI }
            .flatMap { (it.data as? JsonArray).orEmpty() }
            .mapNotNull { (it as? JsonObject)?.get("createSurface") as? JsonObject }

        fun contents(surface: JsonObject) = (surface["components"] as? JsonArray).orEmpty()
            .filterIsInstance<JsonObject>()
            .flatMap { node -> listOfNotNull((node["text"] as? JsonPrimitive)?.contentOrNull,
                (node["detail"] as? JsonPrimitive)?.contentOrNull) }

        val state = runBlocking {
            withTimeoutOrNull(60_000) {
                model.chatState.first { !it.isBusy && surfaces(it).any { card -> expected in contents(card) } }
            }
        }
        val observed = model.chatState.value
        checkNotNull(state) {
            "A2UI card '$expected' missing from conversation state. Status: ${observed.status}; " +
                "error: ${observed.error}; received A2UI text: ${surfaces(observed).flatMap(::contents).toList()}"
        }
        val card = surfaces(state).first { expected in contents(it) }
        val id = requireNotNull((card["surfaceId"] as? JsonPrimitive)?.contentOrNull)
        return "a2ui-surface-$id".also(::scrollTo)
    }

    private fun appointmentRoundTrip(kind: ProviderKind) {
        launchWith(kind)
        lateinit var model: ChatViewModel
        requireNotNull(scenario).onActivity { model = ViewModelProvider(it)[ChatViewModel::class.java] }

        fun clickControl(surface: String, nodeName: String) {
            val control = hasTestTag("a2ui-$nodeName") and hasAnyAncestor(hasTestTag(surface))
            compose.onNodeWithTag("conversation").performScrollToNode(control)
            compose.onNode(control).assertIsEnabled().performClick()
        }

        send("Appointment demo")
        val selecting = awaitSettledCard(model, "Choose a sample appointment")
        scrollTo("a2ui-review")
        compose.onNodeWithTag("a2ui-review").assertIsNotEnabled()
        val slot = hasText("Central studio · Tuesday 10:00") and hasAnyAncestor(hasTestTag(selecting))
        compose.onNodeWithTag("conversation").performScrollToNode(slot)
        compose.onNode(slot).performClick()
        clickControl(selecting, "review")
        val reviewing = awaitSettledCard(model, "Review your appointment")
        clickControl(reviewing, "confirm")
        val receipt = awaitSettledCard(model, "Sample appointment confirmed")
        compose.onNode(hasText("Sample appointment confirmed") and hasAnyAncestor(hasTestTag(receipt))).assertExists()
    }

    @Test
    fun agUi_appointment_selectReviewConfirm() = appointmentRoundTrip(ProviderKind.AG_UI)

    @Test
    fun aiSdk_appointment_selectReviewConfirm() = appointmentRoundTrip(ProviderKind.AGENT_SERVER)

    private fun reportTaskRoundTrip(kind: ProviderKind) {
        launchWith(kind)
        lateinit var model: ChatViewModel
        requireNotNull(scenario).onActivity { model = ViewModelProvider(it)[ChatViewModel::class.java] }

        fun reveal(text: String, actionLabel: Int? = null) {
            val card = hasAnyAncestor(hasTestTag(awaitSettledCard(model, text)))
            val detail = card and hasText(text)
            compose.onNodeWithTag("conversation").performScrollToNode(detail)
            compose.onNode(detail).assertExists()
            if (actionLabel != null) {
                val control = card and hasTestTag("a2ui-task-step-action") and hasText(context.getString(actionLabel))
                compose.onNodeWithTag("conversation").performScrollToNode(control)
                compose.onNode(control).assertIsEnabled().performClick()
            }
        }

        send("Report task demo")
        reveal("Sample export interrupted", dev.ai.elements.genui.R.string.genui_task_retry)
        reveal("Exported 2 sample records", dev.ai.elements.genui.R.string.genui_task_continue)
        reveal("Sample review confirmed")
    }

    @Test
    fun agUi_reportTask_retryAndReview() = reportTaskRoundTrip(ProviderKind.AG_UI)

    @Test
    fun aiSdk_reportTask_retryAndReview() = reportTaskRoundTrip(ProviderKind.AGENT_SERVER)

    private fun financeCardsRoundTrip(kind: ProviderKind) {
        // Some device ROMs block instrumentation-originated background activity starts.
        // Launch the configured test activity from the ADB shell on those devices.
        if (InstrumentationRegistry.getArguments().getString("shellLaunch") == "true") {
            resetDemoApp(ProviderProfile("finance-test", "Finance test", kind, server, ""))
            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
            val component = android.content.ComponentName(context, MainActivity::class.java).flattenToShortString()
            android.os.ParcelFileDescriptor.AutoCloseInputStream(
                automation.executeShellCommand("am start -W -n $component")
            ).use { check(it.bufferedReader().readText().contains("Status: ok")) }
        } else {
            launchWith(kind)
        }
        for ((prompt, card) in listOf("股票卡片" to "stock", "理财卡片" to "fund", "银行存单卡" to "deposit")) {
            // IME key events cannot represent arbitrary Unicode on all emulator keyboards.
            compose.onNodeWithTag("prompt-input").performTextReplacement(prompt)
            compose.onNodeWithTag("send-button").performClick()
            compose.waitUntil(60_000) {
                runCatching { scrollTo("a2ui-surface-finance-$card") }.isSuccess
            }
            compose.waitUntil(60_000) { compose.onAllNodesWithTag("stop-button").fetchSemanticsNodes().isEmpty() }
            val details = hasTestTag("a2ui-more") and hasAnyAncestor(hasTestTag("a2ui-surface-finance-$card"))
            compose.onNodeWithTag("conversation").performScrollToNode(details)
            compose.onNode(details).performClick()
            compose.waitUntil(60_000) {
                runCatching { scrollTo("a2ui-surface-finance-$card-detail") }.isSuccess
            }
            compose.waitUntil(60_000) { compose.onAllNodesWithTag("stop-button").fetchSemanticsNodes().isEmpty() }
        }
    }

    @Test
    fun agUi_financeCards_roundTrip() = financeCardsRoundTrip(ProviderKind.AG_UI)

    @Test
    fun aiSdk_financeCards_roundTrip() = financeCardsRoundTrip(ProviderKind.AGENT_SERVER)

    @Test
    fun agUi_a2uiForm_roundTrip() = a2uiBookingRoundTrip(ProviderKind.AG_UI)

    @Test
    fun aiSdk_a2uiForm_roundTrip() = a2uiBookingRoundTrip(ProviderKind.AGENT_SERVER)

    /** The server mirrors its Harness plan as an AG-UI STATE_SNAPSHOT; the `state` part renders as a Plan. */
    @Test
    fun agUi_stateSnapshot_rendersThePlan() {
        launchWith(ProviderKind.AG_UI)
        send("make a plan")
        compose.waitUntil(60_000) { runCatching { scrollTo("data-plan") }.isSuccess }
    }

    @Test
    fun a2a_remoteAgent_streamsItsAnswer() {
        launchWith(ProviderKind.A2A)
        send("What is AG-UI?")
        compose.awaitTurnEnd(60_000)
        compose.onNodeWithTag("conversation").performScrollToNode(hasText("Agent run complete", substring = true))
        scrollTo("data-task")
    }

    /**
     * Agent Client Protocol (Pydantic AI Harness ACP adapter): a plan update renders as the Plan,
     * and the next turn in the same session asks permission, which offers yes / no only.
     */
    @Test
    fun acp_planThenPermission_inOneSession() {
        launchWith(ProviderKind.ACP)
        send("please plan")
        compose.awaitTurnEnd(60_000)
        scrollTo("data-plan")
        send("please note")
        scenario!!.hideKeyboard()
        compose.waitUntil(60_000) { compose.onAllNodesWithTag("approve").fetchSemanticsNodes().isNotEmpty() }
        // ACP answers are allow / reject (once or always): the menu offers always allow only (the
        // agent's allow_always option), no edited arguments and no reason.
        compose.onNodeWithTag("approval-more").performClick()
        assertTrue(compose.onAllNodesWithTag("edit-and-approve", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithTag("deny-with-reason", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("approve-always", useUnmergedTree = true).performClick()
        compose.waitUntil(60_000) {
            runCatching { compose.onNodeWithTag("conversation").performScrollToNode(hasText("Saved note", substring = true)) }.isSuccess
        }
    }

    private fun reachable(url: String) = runCatching {
        (URL(url).openConnection() as HttpURLConnection).run {
            connectTimeout = 2_000
            readTimeout = 2_000
            responseCode == 200
        }
    }.getOrDefault(false)
}
