package dev.ai.elements.harness

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.agent.ToolCallContext
import dev.ai.elements.core.agent.runTool
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.model.ToolCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Test

class ToolOutputLimitsTest {
    private val args = JsonObject(emptyMap())
    private var calls = 0
    private var payload = "start" + "😀".repeat(120) + "end"
    private val origin = StaticCapability("tips", listOf(object : AgentTool {
        override val name = "lookup"
        override val description = "Look up text"
        override val parameters = args
        override val requiresApproval = true
        override val source = "Local"
        override fun categoryFor(arguments: JsonObject) = ToolCategory.SEARCH
        override suspend fun execute(arguments: JsonObject): String {
            calls++
            ToolCallContext.current()?.source("https://example.org/", "Reference")
            if (payload == "cancel") throw CancellationException("cancel")
            return payload
        }
    }))

    @Test fun visibleAndModelResultsAreIdenticalAndApprovalsStayInForce() = runTest {
        val bounded = origin.withTextOutputLimit(96)
        assertEquals("tips", bounded.instructions)
        val tools = bounded.tools()
        var result = ""
        suspend fun invoke(allow: Boolean) = flow<ChatEvent> {
            result = runTool(tools, ToolApprover { allow }, "call", "lookup", "{}")
        }.toList()
        assertTrue(invoke(false).last() is ChatEvent.ToolDenied)
        assertEquals(0, calls)
        val events = invoke(true)
        assertEquals(1, calls)
        val start = events.filterIsInstance<ChatEvent.ToolInputAvailable>().single()
        assertEquals("Local", start.source)
        assertEquals(ToolCategory.SEARCH, start.category)
        assertEquals(1, events.filterIsInstance<ChatEvent.SourceUrl>().size)
        assertEquals(result, (events.last() as ChatEvent.ToolOutput).output)
        assertTrue(result.length <= 96 && result.contains("truncated"))
        assertTrue(result.startsWith("start") && result.endsWith("end"))
        assertEquals(result, result.toByteArray().decodeToString())
        assertEquals(payload, origin.tools().single().execute(args))
    }

    @Test fun exactLimitCancellationAndSurrogateBoundaries() = runTest {
        assertTrue(runCatching { origin.withTextOutputLimit(63) }.isFailure)
        for (limit in 64..94) {
            val tool = origin.withTextOutputLimit(limit).tools().single()
            val result = tool.execute(args)
            assertTrue(result.length <= limit)
            assertEquals(result, result.toByteArray().decodeToString())
        }
        val tool = origin.withTextOutputLimit(64).tools().single()
        payload = "x".repeat(64)
        assertEquals(payload, tool.execute(args))
        payload = "cancel"
        assertTrue(runCatching { tool.execute(args) }.exceptionOrNull() is CancellationException)
    }
}
