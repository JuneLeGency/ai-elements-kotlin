package dev.ai.elements.demo

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.AgentTaskView
import dev.ai.elements.core.model.*
import dev.ai.elements.ui.chat.*
import dev.ai.elements.ui.theme.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class TimelineInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun compactReceiptKeepsOneAccessibleDetailActionAtLargeType() {
        val job = dev.ai.elements.harness.runtime.AgentTask("task", "chat", "run", "local", "Trip", 1,
            AgentTaskStatus.COMPLETED)
        val receipt = TaskReport(job.id, job.runId, job.conversationId, job.status, job.goal, "Ready", 2)
        val opened = mutableListOf<Pair<String, String>>()
        val row = dev.ai.elements.demo.ui.reportsFor("chat", listOf(job), listOf(receipt),
            { id, run -> opened.add(id to run) }).single()
        compose.setContent {
            AiElementsTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
                    Column(Modifier.width(276.dp)) { row.content() }
                }
            }
        }
        val label = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.route_open_run)
        compose.onNodeWithText(label, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("timeline-toggle-run", true).assertDoesNotExist()
        compose.onNodeWithTag("details-run").assertContentDescriptionEquals(label)
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(listOf("task" to "run"), opened)
    }

    @Test fun actionInspectionAndExpansionAreIndependentAndScoped() {
        var opened = 0
        var responded = 0
        var selected = ""
        val run = mutableStateOf("first")
        val step = AgentTimelineStep("search", "Search", ToolState.APPROVAL_REQUESTED)
        compose.setContent {
            AiElementsTheme {
                val style = AiElementStyles.mist()[AiElementSlot.Task]
                ProvideAiElementStyle(AiElementStyles.Plain.withSurface(AiElementSlot.Timeline, style)) {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
                        AgentTimeline(run.value, AgentTaskStatus.WAITING_APPROVAL, "Check permission",
                            { opened++ }, Modifier.width(276.dp), listOf(step, step.copy(id = "second")),
                            onInspect = { selected = it }) {
                            TextButton({ responded++ }) { Text("Respond") }
                        }
                    }
                }
            }
        }
        compose.onNodeWithTag("timeline-toggle-first").performClick()
        compose.onNodeWithTag("timeline-step-first-1").assertIsDisplayed().performClick()
        assertEquals("second", selected)
        assertEquals(0, responded)
        assertEquals(0, opened)
        compose.onNodeWithText("Respond").assertIsDisplayed().performClick()
        assertEquals(1, responded)
        compose.onNodeWithText("Check permission").performClick()
        assertEquals(1, opened)
        run.value = "next"
        compose.onNodeWithTag("timeline-step-next-0").assertDoesNotExist()
    }

    @Test fun stylesPreserveExpansionAndDoNotDispatchAmbiguousCalls() {
        val variant = mutableStateOf(0)
        val dark = mutableStateOf(false)
        val steps = listOf(
            AgentTimelineStep("lookup", "网页搜索", ToolState.OUTPUT_AVAILABLE),
            AgentTimelineStep("same", "阅读网页", ToolState.OUTPUT_AVAILABLE),
            AgentTimelineStep("same", "检索知识库", ToolState.INPUT_AVAILABLE),
        )
        compose.setContent {
            AiElementsTheme(darkTheme = dark.value, dynamicColor = false) {
                val look = when (variant.value) {
                    0 -> AiElementStyles.Plain
                    1 -> AiElementStyles.bloom()
                    2 -> AiElementStyles.ink()
                    else -> AiElementStyles.mist()
                }
                ProvideAiElementStyle(look) {
                    androidx.compose.material3.Surface(Modifier.fillMaxWidth().testTag("sample")) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            AgentTimeline("run", AgentTaskStatus.RUNNING, "正在查找知识库资料", {},
                                steps = steps, context = "对比三份旅行攻略", onInspect = { error("Unexpected dispatch") })
                            AgentTimeline("wait", AgentTaskStatus.WAITING_APPROVAL, "需要确认搜索范围", {}) {
                                TextButton({}) { Text("在此处理") }
                            }
                            AgentTimeline("done", AgentTaskStatus.COMPLETED, "已生成旅行清单", {},
                                steps = listOf(AgentTimelineStep("save", "保存文件", ToolState.OUTPUT_AVAILABLE)))
                        }
                    }
                }
            }
        }
        compose.onNodeWithTag("timeline-toggle-run").performClick()
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        for (i in 0..3) {
            variant.value = i
            for (night in listOf(false, true)) {
                dark.value = night
                compose.onNodeWithTag("timeline-step-run-0").assertHasClickAction()
                compose.onNodeWithTag("timeline-step-run-1").assertHasNoClickAction()
                compose.onNodeWithTag("timeline-step-run-2").assertHasNoClickAction()
                if (app.packageName.startsWith("dev.ai.elements.demo.recovery.") && android.os.Build.VERSION.SDK_INT >= 26) {
                    val image = compose.onNodeWithTag("sample").captureToImage().asAndroidBitmap()
                    app.filesDir.resolve("style-$i-$night.png").outputStream().use {
                        check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
            }
        }
    }

    @Test fun resultExtensionOnlyRunsOnFinalSuccessAndNeverInHistory() {
        val part = mutableStateOf(ToolPart("call", "lookup", ToolState.OUTPUT_AVAILABLE, output = "ready", preliminary = true))
        val inspect = mutableStateOf(false)
        val duplicate = mutableStateOf(false)
        val action = ToolResultAction { Text("result control", Modifier.testTag("result-action")) }
        compose.setContent {
            AiElementsTheme {
                CompositionLocalProvider(LocalToolResultActions provides mapOf("lookup" to action)) {
                    if (!inspect.value) ToolPartView(part.value)
                    else {
                        val parts = if (duplicate.value) listOf(part.value, part.value) else listOf(part.value)
                        AgentToolInspection(AgentTaskView("task", "chat", "first", "Read",
                            1, AgentTaskStatus.COMPLETED, messages = listOf(Message("m", Role.ASSISTANT, parts))), "call")
                    }
                }
            }
        }
        compose.onNodeWithTag("tool-lookup").performClick()
        compose.onNodeWithTag("result-action", useUnmergedTree = true).assertDoesNotExist()
        part.value = part.value.copy(preliminary = false)
        compose.onNodeWithTag("result-action", useUnmergedTree = true).assertExists()
        part.value = part.value.copy(state = ToolState.OUTPUT_DENIED)
        compose.onNodeWithTag("result-action", useUnmergedTree = true).assertDoesNotExist()
        part.value = part.value.copy(state = ToolState.OUTPUT_AVAILABLE)
        inspect.value = true
        compose.onNodeWithTag("agent-tool-inspection").assertExists()
        compose.onNodeWithTag("result-action", useUnmergedTree = true).assertDoesNotExist()
        duplicate.value = true
        compose.onNodeWithTag("tool-lookup").assertDoesNotExist()
    }
}
