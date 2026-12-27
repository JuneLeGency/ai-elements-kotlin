package dev.ai.elements.demo

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.AgentTaskView
import dev.ai.elements.core.model.*
import dev.ai.elements.ui.chat.*
import dev.ai.elements.ui.theme.AiElementsTheme
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class TranscriptIsolationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun formattedReplayDoesNotMountLiveExtensions() {
        val reply = Message("reply", Role.ASSISTANT, listOf(
            TextPart("text", "## Saved result\n\n```jsx\n<button>Sample</button>\n```"),
            DataPart("data", "app", JsonPrimitive("hidden context")),
            ToolPart("call", "lookup", ToolState.OUTPUT_AVAILABLE, "{}", "done"),
            ToolPart("pending", "write", ToolState.APPROVAL_REQUESTED, "{}"),
            FilePart("remote", "image/png", "https://example.invalid/test.png", "remote.png"),
        ))
        val run = AgentTaskView("task", "owner", "turn", "Review", 1, AgentTaskStatus.COMPLETED, messages = listOf(reply))
        compose.setContent {
            AiElementsTheme {
                CompositionLocalProvider(
                    LocalAiElementsRenderers provides AiElementsRenderers(
                        codeBlocks = mapOf("jsx" to CodeBlockRenderer { _, _ -> error("Mounted JSX") }),
                        tool = { error("Mounted tool renderer") },
                        data = mapOf("app" to DataRenderer { error("Mounted data renderer") }),
                    ),
                    LocalFileLoader provides FileLoader { error("Remote load") },
                    LocalToolResultActions provides mapOf("lookup" to ToolResultAction { error("Live action") }),
                ) { AgentRunTranscript(run) }
            }
        }
        val list = compose.onNodeWithTag("agent-run-history")
        list.performScrollToNode(hasText("Saved result"))
        list.performScrollToNode(hasText("jsx"))
        list.performScrollToNode(hasTestTag("tool-lookup"))
        compose.onNodeWithTag("tool-lookup").performClick()
        list.performScrollToNode(hasTestTag("tool-write"))
        compose.onNodeWithTag("approve", true).assertDoesNotExist()
        compose.onNodeWithTag("deny", true).assertDoesNotExist()
        compose.onNodeWithText("hidden context", true).assertDoesNotExist()
        list.performScrollToNode(hasText("remote.png"))
    }
}
