package dev.ai.elements.demo

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.demo.ui.forInlineDisplay
import org.junit.Assert.*
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class ReferenceEvaluationTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun selectedSourcesReachOnlyTheRequestedTurn() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("goalPhase") == "references" && android.os.Build.VERSION.SDK_INT >= 33)
        val app = ApplicationProvider.getApplicationContext<DemoApplication>()
        check(app.packageName.startsWith("dev.ai.elements.demo.recovery.refs"))
        val port = requireNotNull(args.getString("evalPort")).toInt()
        require(port in 1024..65535)
        val profile = ProviderProfile("refs", "Bailian", ProviderKind.OPENAI, "http://127.0.0.1:$port/v1",
            requireNotNull(args.getString("modelId")), useTools = true)
        app.getSystemService(android.app.LocaleManager::class.java).applicationLocales =
            android.os.LocaleList.forLanguageTags("zh-CN")
        resetDemoApp(profile)
        app.leanAgent()
        app.agents.update { it.copy(workspaceFiles = true) }
        app.providers.setApiKey(profile.id, requireNotNull(args.getString("fixtureId")))
        fun node(tag: String): SemanticsNodeInteraction {
            compose.waitUntilAtLeastOneExists(hasTestTag(tag), 20000)
            return compose.onNodeWithTag(tag)
        }
        fun tap(tag: String) { node(tag).performClick() }
        fun shot(name: String) {
            compose.waitForIdle()
            Thread.sleep(350)
            app.filesDir.resolve("$name.png").outputStream().use {
                check(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                    .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: ChatViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
            fun send(text: String) { compose.submitTaskText(text); scenario.hideKeyboard() }
            fun inline(text: String) {
                val size = vm.chatState.value.messages.size
                send(text)
                compose.waitUntil(95000) {
                    val state = vm.chatState.value
                    !state.isBusy && state.messages.size >= size + 2 && state.messages.last().role == Role.ASSISTANT
                }
            }
            fun tasks() = app.tasks.tasks.value
            fun attach(type: ReferenceKind, index: Int) {
                tap("ref-add")
                node("ref-tab-${type.name}").performScrollTo().performClick()
                tap("ref-item-${type.name}-$index")
                tap("ref-confirm")
            }
            try {
                inline("Call calculate once with 8765 * 4321, then reply only ALPHA-41.")
                assertTrue(vm.chatState.value.messages.last().text.contains("ALPHA-41"))
                compose.onNodeWithTag("conversation").performScrollToNode(hasTestTag("tool-calculate"))
                shot("semantic")
                tap("tool-calculate")
                tap("quote-tool")
                node("ref-excerpt").assertTextContains("37873565", substring = true)
                tap("ref-confirm")
                tap("remove-reference-0")
                compose.onNodeWithTag("reference-0").assertDoesNotExist()
                tap("chat-mode")
                tap("mode-personal")
                send("Use publish_artifact once to create note.txt containing only ORBIT-427. Then reply only CARD-852.")
                compose.waitUntil(95000) { tasks().singleOrNull()?.isActive == false }
                val first = tasks().single().runId
                tap("edit-$first")
                node("revision-input").performTextReplacement("Replace ORBIT-427 with SKY-319. Then reply only NEW-777.")
                tap("revision-submit")
                compose.waitUntil(95000) { tasks().single().let { it.runId != first && !it.isActive } }
                val latest = tasks().single().runId
                tap("version-$latest")
                tap("quote-file-$latest")
                node("ref-excerpt").assertTextContains("ORBIT-427", substring = true)
                shot("file")
                tap("ref-confirm")
                attach(ReferenceKind.MESSAGE, 0)
                attach(ReferenceKind.TASK, 1)
                tap("ref-add")
                tap("ref-tab-TOOL")
                compose.waitUntilAtLeastOneExists(hasText("37873565", substring = true) and hasAnyAncestor(isDialog()), 15000)
                shot("choices")
                compose.onAllNodes(hasText("37873565", substring = true) and hasAnyAncestor(isDialog())).onFirst().performClick()
                tap("ref-confirm")
                node("reference-3")
                shot("attached")
                send("Read the four selected excerpts only. Return the file code, message code, task code and calculation result. No tools.")
                compose.waitUntil(95000) { tasks().size == 2 && tasks().none { it.isActive } }
                val result = tasks().single { it.runId != latest }
                assertEquals(AgentTaskStatus.COMPLETED, result.status)
                val payload = result.messages.first().parts.filterIsInstance<DataPart>().single().data.toString()
                assertTrue(payload.contains("ORBIT-427") && !payload.contains("SKY-319") && payload.contains("ALPHA-41") && payload.contains("37873565"))
                val raw = result.messages.first().parts.filterIsInstance<DataPart>().single().data
                val selected = kotlinx.serialization.json.Json.parseToJsonElement(
                    (raw as kotlinx.serialization.json.JsonObject).getValue("value").jsonPrimitive.content).jsonArray
                val groups = selected.associate { it.jsonObject.getValue("type").jsonPrimitive.content to
                    it.jsonObject.getValue("excerpt").jsonPrimitive.content }
                assertEquals(4, groups.size)
                assertEquals("ORBIT-427", groups["FILE"])
                assertTrue(groups.getValue("MESSAGE").contains("ALPHA-41"))
                assertTrue(groups.getValue("TASK").contains("CARD-852"))
                assertEquals("37873565", groups["TOOL"])
                val answer = result.messages.last().text
                check(answer.contains("ORBIT-427") && answer.contains("ALPHA-41") && answer.contains("37873565"))
                node("quote-task-${result.runId}")
                shot("answer")
                tap("quote-task-${result.runId}")
                tap("ref-confirm")
                tap("chat-mode")
                tap("mode-classic")
                inline("From the quoted task answer return only the code beginning with ORBIT.")
                check(vm.chatState.value.messages.last().text.contains("ORBIT-427"))
                inline("Call calculate twice, first 1234 * 42 and then 6543 * 87. Reply with the two results only.")
                val last = vm.chatState.value.messages.last()
                check(last.parts.filterIsInstance<ToolPart>().size == 2)
                node("inline-timeline")
                tap("timeline-toggle-inline-${last.id}")
                val step = "timeline-step-inline-${last.id}-1"
                compose.onNodeWithTag("conversation").performScrollToNode(hasTestTag(step))
                node(step).assertIsDisplayed()
                shot("multi")
                tap(step)
                tap("quote-inline-step")
                node("ref-excerpt").assertTextContains(requireNotNull(last.parts.filterIsInstance<ToolPart>()[1].output), substring = true)
                tap("ref-confirm")
                node("reference-0").assertExists()
                tap("remove-reference-0")
                check(vm.chatState.value.forInlineDisplay().messages.last().parts.none { it is ToolPart })
            } catch (e: Throwable) {
                shot("failure")
                throw e
            }
        }
    }
}
