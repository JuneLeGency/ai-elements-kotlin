package dev.ai.elements.demo

import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.demo.data.CapabilitySettings
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ModelBinding
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class HistoryPolicyTest {
    @Test fun oldSettingsAndRemoteProfilesKeepTheOriginalBinding() {
        val legacy = Json.decodeFromString<CapabilitySettings>("""{"planning":true}""")
        assertFalse(legacy.limitHistory)
        val model = ModelBinding { _, _, _ -> error("no request") }
        for (kind in ProviderKind.entries) {
            val profile = ProviderProfile("profile", "Test", kind)
            assertSame(model, model.withConfiguredHistory(profile, legacy))
            val enabled = model.withConfiguredHistory(profile, legacy.copy(limitHistory = true))
            if (kind.serverSideAgent) assertSame(model, enabled) else assertNotSame(model, enabled)
        }
    }

    @Test fun enabledPolicyRetainsCompletedToolTurnsAndTheLatestQuestion() = runBlocking<Unit> {
        val history = buildList {
            repeat(20) { i ->
                add(Message("u$i", Role.USER, listOf(TextPart("t", "question $i"))))
                val part = if (i == 2) ToolPart("write", "save", ToolState.OUTPUT_AVAILABLE, output = "done")
                    else TextPart("a", "answer $i")
                add(Message("a$i", Role.ASSISTANT, listOf(part)))
            }
            add(Message("current", Role.USER, listOf(TextPart("t", "next"))))
        }
        var received = emptyList<Message>()
        val model = ModelBinding { _, _, _ -> ChatBackend {
            received = it
            flowOf(ChatEvent.Finish)
        } }
        val profile = ProviderProfile("local", "Test", ProviderKind.OLLAMA)
        val agent = AgentHarness(model.withConfiguredHistory(profile, CapabilitySettings(limitHistory = true)))
        agent.backend(ToolApprover.AlwaysApprove).stream(history).toList()
        assertEquals(HISTORY_MESSAGE_LIMIT, received.size)
        assertEquals(history.take(2) + history.slice(4..5) + history.takeLast(21), received)
        assertEquals(41, history.size)
    }

    @Test fun compactToolOutputsShortensOlderCompletedOutputsWithoutMutatingHistory() = runBlocking<Unit> {
        val legacy = Json.decodeFromString<CapabilitySettings>("""{"planning":true}""")
        assertFalse(legacy.compactToolOutputs)
        val longOutput = "A".repeat(1_200)
        val history = listOf(
            Message("u0", Role.USER, listOf(TextPart("t0", "q0"))),
            Message("a0", Role.ASSISTANT, listOf(ToolPart("c0", "read_file", ToolState.OUTPUT_AVAILABLE, output = longOutput))),
            Message("u1", Role.USER, listOf(TextPart("t1", "q1"))),
            Message("a1", Role.ASSISTANT, listOf(ToolPart("c1", "read_file", ToolState.OUTPUT_AVAILABLE, output = longOutput))),
            Message("u2", Role.USER, listOf(TextPart("t2", "q2"))),
            Message("a2", Role.ASSISTANT, listOf(ToolPart("c2", "read_file", ToolState.OUTPUT_AVAILABLE, output = longOutput))),
            Message("u3", Role.USER, listOf(TextPart("t3", "q3"))),
        )
        var received = emptyList<Message>()
        val model = ModelBinding { _, _, _ ->
            ChatBackend {
                received = it
                flowOf(ChatEvent.Finish)
            }
        }
        val profile = ProviderProfile("local", "Test", ProviderKind.OLLAMA)
        val agent = AgentHarness(model.withConfiguredHistory(profile, CapabilitySettings(compactToolOutputs = true)))
        agent.backend(ToolApprover.AlwaysApprove).stream(history).toList()

        assertEquals(history.size, received.size)
        val oldOut = (received[1].parts.single() as ToolPart).output!!
        val recentOut1 = (received[3].parts.single() as ToolPart).output!!
        val recentOut2 = (received[5].parts.single() as ToolPart).output!!
        assertTrue(oldOut.length < longOutput.length && "compacted" in oldOut)
        assertEquals(longOutput, recentOut1)
        assertEquals(longOutput, recentOut2)
        // Original caller transcript stays untouched.
        assertEquals(longOutput, (history[1].parts.single() as ToolPart).output)
    }
}
