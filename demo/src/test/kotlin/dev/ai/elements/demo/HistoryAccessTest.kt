package dev.ai.elements.demo

import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.demo.data.CapabilitySettings
import dev.ai.elements.demo.data.Conversation
import dev.ai.elements.harness.ConversationSearch
import dev.ai.elements.harness.HistoryScope
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class HistoryAccessTest {
    private val pair = listOf(Message("u", Role.USER, listOf(TextPart("t", "goal"))),
        Message("a", Role.ASSISTANT, listOf(TextPart("t", "reply"))))

    @Test fun legacyOrRelabeledMessagesDoNotAcquireOwnership() {
        val legacy = Json.decodeFromString<Conversation>("""{"id":"c","title":"old","updatedAt":0,"providerId":"active"}""")
        val scope = HistoryScope("grant", "c")
        assertTrue(pair.searchableTurns(scope, legacy.historyOwners).isEmpty())
        val tagged = legacy.copy(messages = pair, historyOwners = mapOf("a" to "grant:c:u"))
        val restored = Json.decodeFromString<Conversation>(Json.encodeToString(Conversation.serializer(), tagged))
        assertEquals(1, restored.messages.searchableTurns(scope, restored.historyOwners).size)
        assertNull(restored.messages.last().metadata)
        for (foreign in listOf(HistoryScope("changed", "c"), HistoryScope("grant", "other"), HistoryScope("grant", "c", "task"))) {
            assertTrue(pair.searchableTurns(foreign, tagged.historyOwners).isEmpty())
        }
        val changed = listOf(pair.first().copy(id = "new"), pair.last())
        assertTrue(changed.searchableTurns(scope, tagged.historyOwners).isEmpty())
    }

    @Test fun foregroundAndTaskAccessNeverImplyEachOther() {
        val legacy = Json.decodeFromString<CapabilitySettings>("""{"limitHistory":true}""")
        assertFalse(legacy.historySearch || legacy.taskHistorySearch)
        fun granted(role: String, settings: CapabilitySettings, assigned: Boolean, scheduled: Boolean = false) =
            ConversationSearch.TOOL_NAME in TaskToolProfile.forWorker(role, settings, scheduled,
                historyGranted = assigned).policy().allowedTools.orEmpty()
        assertFalse(granted("assistant", legacy.copy(historySearch = true), true))
        val active = legacy.copy(taskHistorySearch = true)
        assertTrue(granted("assistant", active, true))
        assertTrue(granted("researcher", active, true))
        assertFalse(granted("assistant", active, false))
        assertFalse(granted("writer", active, true))
        assertFalse(granted("assistant", active, true, scheduled = true))
    }
}
