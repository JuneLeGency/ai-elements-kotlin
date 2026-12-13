package dev.ai.elements.demo

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.agent.BuiltinTools
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.agent.collectTools
import dev.ai.elements.core.agent.runTool
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.TaskRuntime
import dev.ai.elements.harness.runtime.selectedCapabilities
import java.util.UUID
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The same policy the Demo installs, real built-in tool, persistent task store, no network. */
@RunWith(AndroidJUnit4::class)
class TaskLoopTest {
    @Test fun calculatorLoopStopsAndTheLastResultSurvivesReopening() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = context.cacheDir.resolve("loop-${UUID.randomUUID()}.json")
        val runtime = TaskRuntime(this, FileTaskStore(file)) { _, approver ->
            ChatBackend {
                flow {
                    val caps = selectedCapabilities(setOf("local"), mapOf("local" to { StaticCapability(tools = BuiltinTools) }))
                    val tools = collectTools(caps)
                    repeat(9) { index ->
                        runTool(tools, approver, "c$index", "calculate", """{"expression":"2+2"}""")
                    }
                }
            }.withTaskLoopDetection()
        }
        val id = runtime.submit("local", "assistant", "compute")
        val run = runtime.tasks.value.single().runId
        withTimeout(30_000) { requireNotNull(runtime.await(id, run)) }
        val task = FileTaskStore(file).load().single()
        assertEquals(AgentTaskStatus.FAILED, task.status)
        assertEquals("TOOL_LIMIT", task.attempts.single().failure)
        assertEquals(3, task.attempts.single().toolCalls)
        assertEquals("4", task.messages.last().parts.filterIsInstance<ToolPart>().last().output)
    }
}
