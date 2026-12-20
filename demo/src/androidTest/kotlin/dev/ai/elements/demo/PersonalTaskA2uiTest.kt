package dev.ai.elements.demo

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.demo.ui.TaskScopedDetail
import dev.ai.elements.genui.a2ui.a2uiRenderer
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.TaskAttempt
import dev.ai.elements.harness.runtime.runProgress
import dev.ai.elements.ui.chat.AgentRunProgress
import dev.ai.elements.ui.chat.AiElementsRenderers
import dev.ai.elements.ui.chat.LocalAiElementsRenderers
import dev.ai.elements.ui.theme.AiElementsTheme
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verifies task-scoped A2UI cards inside [TaskScopedDetail]:
 * - overrides any ambient main-chat A2UI renderer so actions never leak into the main chat;
 * - binds each button click strictly to its owning `(taskId, runId)`;
 * - read-only [AgentRunProgress] renders zero interactive A2UI action buttons.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class PersonalTaskA2uiTest {
    @get:Rule val compose = createComposeRule()

    private val payload = Json.parseToJsonElement(
        """
        [
          {
            "version": "1.0",
            "createSurface": {
              "surfaceId": "report-task",
              "catalogId": "https://a2ui.org/specification/v1_0/catalogs/basic/catalog.json",
              "dataModel": {"exportStatus":"failed", "error":"Output file is busy"},
              "components": [
                {"id":"root","component":"TaskProgress","@catalogId":"https://junelegency.github.io/ai-elements-kotlin/catalogs/presentation/v1/catalog.json","title":"Share report","children":["export"]},
                {"id":"export","component":"TaskStep","@catalogId":"https://junelegency.github.io/ai-elements-kotlin/catalogs/presentation/v1/catalog.json","label":"Export report","status":{"@path":"/exportStatus"},"detail":{"@path":"/error"},"action":{"event":{"name":"retry_step","context":{"stepId":"export"}}}}
              ]
            }
          }
        ]
        """.trimIndent(),
    )

    @Test fun taskScopedA2uiOverridesAmbientMainChatRendererAndHistoryStaysReadOnly() {
        val mainChatActions = mutableListOf<String>()
        val taskFollowUps = mutableListOf<Triple<String, String, String>>()
        val task = AgentTask(
            id = "task-1",
            conversationId = "conv-1",
            runId = "run-1",
            agent = "assistant",
            goal = "Share report",
            createdAt = 1_000L,
            finishedAt = 2_000L,
            status = AgentTaskStatus.COMPLETED,
            messages = listOf(
                Message("u1", Role.USER, listOf(TextPart("p1", "Share report"))),
                Message("a1", Role.ASSISTANT, listOf(DataPart("card-1", DataPart.A2UI, payload))),
            ),
            attempts = listOf(
                TaskAttempt(
                    runId = "run-1",
                    status = AgentTaskStatus.COMPLETED,
                    queuedAt = 1_000L,
                    startedAt = 1_100L,
                    finishedAt = 2_000L,
                    reportMessageId = "a1",
                ),
            ),
        )
        var showHistory by mutableStateOf(false)
        compose.setContent {
            AiElementsTheme(dynamicColor = false) {
                if (showHistory) {
                    AgentRunProgress(requireNotNull(task.runProgress("run-1")))
                } else {
                    CompositionLocalProvider(
                        LocalAiElementsRenderers provides AiElementsRenderers(
                            data = mapOf(DataPart.A2UI to a2uiRenderer { mainChatActions += it.name }),
                        ),
                    ) {
                        TaskScopedDetail(
                            task = task,
                            onFollowUp = { taskId, runId, text -> taskFollowUps += Triple(taskId, runId, text) },
                            onToolDecision = { _, _, _, _ -> },
                            onInputResponse = { _, _, _, _ -> },
                        )
                    }
                }
            }
        }

        compose.onAllNodesWithTag("a2ui-task-step-action").onFirst().performClick()
        assertTrue("Ambient main-chat A2UI renderer must never fire", mainChatActions.isEmpty())
        assertEquals(listOf(Triple("task-1", "run-1", "Retry step")), taskFollowUps)

        compose.runOnIdle { showHistory = true }
        compose.waitForIdle()
        assertTrue("Historical run view must have no interactive A2UI buttons", compose.onAllNodesWithTag("a2ui-task-step-action").fetchSemanticsNodes().isEmpty())
    }
}
