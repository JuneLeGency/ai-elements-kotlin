package dev.ai.elements.demo

import dev.ai.elements.demo.samples.BriefItem
import dev.ai.elements.demo.samples.selectedBrief
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SelectedBriefTest {
    @Test fun onlyRenderKnownEntriesWhileStillAllowed() = runBlocking<Unit> {
        val items = listOf(BriefItem("a", "local", "approved"), BriefItem("b", "other", "private"))
        assertNull(selectedBrief(items, { false }) { error("empty selection must stay local") })
        var authorized = true
        fun allowed(item: BriefItem) = authorized && item.topic == "local"
        assertNull(selectedBrief(items, ::allowed) { "b" })
        assertNull(selectedBrief(items, ::allowed) { "a plus arbitrary text" })
        assertEquals("approved", selectedBrief(items, ::allowed) { "a" })
        assertNull(selectedBrief(items, ::allowed) {
            assertEquals(listOf(items.first()), it)
            authorized = false
            "a"
        })
    }
}
