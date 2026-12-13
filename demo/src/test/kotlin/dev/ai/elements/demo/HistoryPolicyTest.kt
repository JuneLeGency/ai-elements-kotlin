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
}
