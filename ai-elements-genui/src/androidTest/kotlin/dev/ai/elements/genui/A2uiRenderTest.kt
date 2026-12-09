package dev.ai.elements.genui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.genui.a2ui.A2uiAction
import dev.ai.elements.genui.a2ui.A2uiPresentationCatalog
import dev.ai.elements.genui.a2ui.A2uiState
import dev.ai.elements.genui.a2ui.A2uiSurfaceView
import dev.ai.elements.ui.chat.FileLoader
import dev.ai.elements.ui.chat.LocalFileLoader
import dev.ai.elements.ui.theme.AiElementsTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

/** A2UI surfaces rendered natively from the official Basic Catalog examples. */
@RunWith(AndroidJUnit4::class)
class A2uiRenderTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun example(name: String): A2uiState {
        val text = instrumentation.context.assets.open("a2ui/$name").bufferedReader().readText()
        return A2uiState().also { state -> (Json.parseToJsonElement(text).jsonObject["messages"] as JsonArray).forEach { state.process(it) } }
    }

    @Test
    fun carousel_mixesCatalogsAndPagesBetweenBasicCards() {
        val catalogs = listOf(A2uiPresentationCatalog)
        val state = A2uiState(catalogs = catalogs)
        val fixture = instrumentation.context.assets.open("presentation/carousel.json").bufferedReader().use { it.readText() }
        val errors = state.processText(fixture)
        assertTrue(errors.toString(), errors.isEmpty())
        val previous = instrumentation.targetContext.getString(R.string.genui_carousel_previous)
        val next = instrumentation.targetContext.getString(R.string.genui_carousel_next)
        compose.setContent {
            AiElementsTheme(dynamicColor = false) { A2uiSurfaceView(state.surfaces.single(), catalogs = catalogs) }
        }
        compose.onNodeWithText("City museum").assertIsDisplayed()
        compose.onNodeWithText(previous).assertIsNotEnabled()
        compose.onNodeWithText(next).performClick()
        compose.onNodeWithText("Botanical garden").assertIsDisplayed()
        compose.onNodeWithText(next).assertIsNotEnabled()
        compose.onNodeWithText(previous).performClick()
        compose.onNodeWithText("City museum").assertIsDisplayed()
        compose.onNodeWithTag("a2ui-carousel-pages").performTouchInput { swipeLeft() }
        compose.onNodeWithText("Botanical garden").assertIsDisplayed()
    }

    @Test
    fun table_adaptsAndTracksDataModelUpdates() {
        val catalogs = listOf(A2uiPresentationCatalog)
        val state = A2uiState(catalogs = catalogs)
        val fixture = instrumentation.context.assets.open("presentation/table.json").bufferedReader().use { it.readText() }
        val errors = state.processText(fixture)
        assertTrue(errors.toString(), errors.isEmpty())
        var compact by mutableStateOf(false)
        compose.setContent {
            AiElementsTheme(dynamicColor = false) {
                Box(Modifier.widthIn(max = if (compact) 280.dp else 480.dp)) {
                    A2uiSurfaceView(state.surfaces.single(), catalogs = catalogs)
                }
            }
        }
        compose.onNodeWithTag("a2ui-table-grid").assertExists()
        compose.onNodeWithText("Metro").assertIsDisplayed()
        compose.runOnIdle { compact = true }
        compose.onNodeWithTag("a2ui-table-stacked").assertExists()
        compose.onNodeWithText("25 min").assertIsDisplayed()
        compose.runOnIdle {
            state.processText("""{"version":"1.0","updateDataModel":{"surfaceId":"travel-options","path":"/options","value":[]}}""")
        }
        compose.onNodeWithText("Metro").assertDoesNotExist()
        compose.onNodeWithText("No routes available").assertIsDisplayed()
    }

    @Test
    fun trend_readsValuesAndRespondsToBoundUpdates() {
        val catalogs = listOf(A2uiPresentationCatalog)
        val state = A2uiState(catalogs = catalogs)
        val fixture = instrumentation.context.assets.open("presentation/trend.json").bufferedReader().use { it.readText() }
        val errors = state.processText(fixture)
        assertTrue(errors.toString(), errors.isEmpty())
        val context = instrumentation.targetContext
        compose.setContent {
            AiElementsTheme(dynamicColor = false) { A2uiSurfaceView(state.surfaces.single(), catalogs = catalogs) }
        }
        val plotDescription = context.getString(R.string.genui_trend_summary, "8 °C", "-3 °C", "8 °C")
        compose.onNodeWithContentDescription(plotDescription).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.genui_trend_show_values)).performClick()
        compose.onNodeWithText(context.getString(R.string.genui_table_cell, "Tuesday", "—")).assertIsDisplayed()
        compose.runOnIdle {
            state.processText("""{"version":"1.0","updateDataModel":{"surfaceId":"temperature-trend","path":"/observations","value":[4]}}""")
        }
        compose.onNodeWithContentDescription(context.getString(R.string.genui_trend_summary, "4 °C", "4 °C", "4 °C")).assertIsDisplayed()
        compose.runOnIdle {
            state.processText("""{"version":"1.0","updateDataModel":{"surfaceId":"temperature-trend","path":"/observations","value":[]}}""")
        }
        compose.onNodeWithTag("a2ui-trend-plot").assertDoesNotExist()
        compose.onNodeWithText("No temperatures yet").assertIsDisplayed()
    }

    @Test
    fun v1Form_validatesAndDispatchesWithStandardPropertyNames() {
        val state = A2uiState()
        val fixture = instrumentation.context.assets.open("official-v1/booking-form.json").bufferedReader().use { it.readText() }
        val errors = state.processText(fixture)
        assertTrue(errors.toString(), errors.isEmpty())
        val actions = mutableListOf<A2uiAction>()
        compose.setContent {
            AiElementsTheme(dynamicColor = false) { A2uiSurfaceView(state.surfaces.single(), onAction = actions::add) }
        }
        val button = compose.onNodeWithTag("a2ui-submit")
        button.assertIsNotEnabled()
        compose.onNodeWithContentDescription("Book this visit. Sends the guest name").assertExists()
        compose.onNodeWithText("Visit preview").assertIsDisplayed()
        compose.onNodeWithTag("a2ui-guest").performTextReplacement("Jane")
        button.assertIsEnabled().performClick()
        assertEquals("Jane", state.surfaces.single().read("/guest")!!.jsonPrimitive.content)
        assertEquals("Jane", actions.single().context.getValue("guest").jsonPrimitive.content)
        assertEquals("Book for Jane", actions.single().userMessage)
    }

    @Test
    fun taskProgress_dispatchesOnlyTheFailedStepAndUpdatesInPlace() {
        val catalogs = listOf(A2uiPresentationCatalog)
        val state = A2uiState(catalogs = catalogs)
        val fixture = instrumentation.context.assets.open("presentation/task-progress.json").bufferedReader().use { it.readText() }
        val errors = state.processText(fixture)
        assertTrue(errors.toString(), errors.isEmpty())
        val ctx = instrumentation.targetContext
        val actions = mutableListOf<A2uiAction>()
        fun update(path: String, value: String) {
            state.processText("""{"version":"1.0","updateDataModel":{"surfaceId":"report-task","path":"$path","value":"$value"}}""")
        }
        compose.setContent {
            AiElementsTheme(dynamicColor = false) {
                A2uiSurfaceView(state.surfaces.single(), catalogs = catalogs, onAction = actions::add)
            }
        }
        compose.onNodeWithText(ctx.getString(R.string.genui_task_completed_count, 1, 3)).assertIsDisplayed()
        compose.onNodeWithText("Output file is busy").assertIsDisplayed()
        compose.onNodeWithText(ctx.getString(R.string.genui_task_retry)).performClick()
        assertEquals("retry_step", actions.single().name)
        assertEquals("export", actions.single().sourceComponentId)
        assertEquals("export", actions.single().context.getValue("stepId").jsonPrimitive.content)
        compose.runOnIdle {
            update("/exportStatus", "running")
            update("/error", "")
        }
        compose.onNodeWithText(ctx.getString(R.string.genui_task_running)).assertIsDisplayed()
        compose.onNodeWithText(ctx.getString(R.string.genui_task_retry)).assertDoesNotExist()
        compose.runOnIdle { update("/exportStatus", "complete") }
        compose.onNodeWithText(ctx.getString(R.string.genui_task_completed_count, 2, 3)).assertIsDisplayed()
        compose.onNodeWithText(ctx.getString(R.string.genui_task_continue)).performClick()
        assertEquals("open_review", actions.last().name)
        assertEquals("review", actions.last().sourceComponentId)
    }

    @Test
    fun resources_openSourceAndLoadAttachmentOnlyAfterConsent() {
        val catalogs = listOf(A2uiPresentationCatalog)
        val state = A2uiState(catalogs = catalogs)
        val fixture = instrumentation.context.assets.open("presentation/resources.json").bufferedReader().use { it.readText() }
        val errors = state.processText(fixture)
        assertTrue(errors.toString(), errors.isEmpty())
        val ctx = instrumentation.targetContext
        val opened = mutableListOf<String>()
        val requested = mutableListOf<String>()
        val png = ByteArrayOutputStream().use { buffer ->
            Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply {
                eraseColor(android.graphics.Color.BLUE)
                compress(Bitmap.CompressFormat.PNG, 100, buffer)
                recycle()
            }
            buffer.toByteArray()
        }
        val loader = FileLoader { url ->
            requested.add(url)
            if (requested.size == 1) null else png
        }
        val uriHandler = object : UriHandler {
            override fun openUri(uri: String) { opened.add(uri) }
        }
        compose.setContent {
            AiElementsTheme(dynamicColor = false) {
                CompositionLocalProvider(LocalFileLoader provides loader, LocalUriHandler provides uriHandler) {
                    A2uiSurfaceView(state.surfaces.single(), catalogs = catalogs)
                }
            }
        }
        compose.runOnIdle { assertTrue(requested.isEmpty()) }
        compose.onNodeWithText("Unsupported source").assertDoesNotExist()
        compose.onNodeWithText(ctx.getString(R.string.genui_attachment_unavailable)).assertIsDisplayed()
        compose.onNodeWithText("Report source").performClick()
        compose.runOnIdle { assertEquals(listOf("https://example.com/report"), opened) }
        compose.onNodeWithTag("a2ui-attachment-preview").performClick()
        compose.onNodeWithText(ctx.getString(R.string.genui_attachment_failed)).assertIsDisplayed()
        compose.onNodeWithTag("a2ui-attachment-preview").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("report.png")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("report.png").assertIsDisplayed()
        compose.runOnIdle { assertEquals(List(2) { "https://example.com/report.png" }, requested) }
    }

    @Test
    fun everyOfficialExample_rendersWithoutErrors_andIsScreenshotted() {
        val names = instrumentation.context.assets.list("a2ui")!!.sorted()
        val out = File(instrumentation.targetContext.getExternalFilesDir(null), "a2ui").apply { mkdirs() }
        var current by mutableStateOf(example(names.first()))
        compose.setContent {
            AiElementsTheme(dynamicColor = false) {
                Surface {
                    Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)) {
                        current.surfaces.forEach { A2uiSurfaceView(it) }
                    }
                }
            }
        }
        names.forEach { name ->
            current = example(name)
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(2_000)
            Thread.sleep(1_500) // real time for images to download (the test clock does not wait for I/O)
            compose.waitForIdle()
            val surfaceId = current.surfaces.first().id
            compose.onNodeWithTag("a2ui-surface-$surfaceId").assertExists()
            instrumentation.uiAutomation.takeScreenshot()?.let { shot ->
                File(out, name.removeSuffix(".json") + ".png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 80, it) }
            }
        }
    }

    @Test
    fun loginForm_twoWayBindingChecksAndAction() {
        val state = example("09_login-form.json")
        val actions = mutableListOf<A2uiAction>()
        compose.setContent {
            AiElementsTheme(dynamicColor = false) {
                Surface { A2uiSurfaceView(state.surfaces.single(), onAction = { actions += it }) }
            }
        }
        val surface = state.surfaces.single()
        val button = compose.onNodeWithText("Sign in", useUnmergedTree = true)
        // Empty email / password fail their checks: the action is disabled.
        compose.onNodeWithTag("a2ui-login_btn").assertIsNotEnabled()
        compose.onNodeWithTag("a2ui-email_field").performTextReplacement("jane@example.com")
        compose.onNodeWithTag("a2ui-password_field").performTextReplacement("hunter22")
        assertEquals("jane@example.com", surface.read("/email")!!.jsonPrimitive.content) // two-way binding
        compose.onNodeWithTag("a2ui-login_btn").assertIsEnabled().performClick()
        val action = actions.single()
        assertEquals("gallery-login-form", action.surfaceId)
        assertTrue(action.context.toString(), action.context.toString().contains("jane@example.com") || action.dataModel.toString().contains("jane@example.com"))
        button.assertExists()
    }
}
