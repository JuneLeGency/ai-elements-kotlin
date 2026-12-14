package dev.ai.elements.samples.memory

import dev.ai.elements.harness.memory.FileMemoryStore
import dev.ai.elements.harness.memory.Memory
import dev.ai.elements.harness.memory.MemoryConflictException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MemoryConsumerTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun onlyTheSelectedOwnerSeesTheReviewedVersion() = runBlocking<Unit> {
        val root = directory.root
        val old = FileMemoryStore(root.resolve("legacy"))
        old.write(Memory.MAIN, "fixture preference", null)
        val current = Notebooks(root, "owner-a")
        val preview = requireNotNull(current.preview(Memory.MAIN))
        assertNull(current.capability.context())
        current.importReviewed(preview)
        assertTrue(Notebooks(root, "owner-a").capability.context()!!.contains("fixture preference"))
        assertNull(Notebooks(root, "owner-b").capability.context())
        assertEquals(preview, current.preview(Memory.MAIN))
        assertTrue(runCatching { current.importReviewed(preview) }.exceptionOrNull() is MemoryConflictException)
        assertEquals(setOf("write_memory", "delete_memory"), current.capability.tools().filter { it.requiresApproval }.map { it.name }.toSet())
    }
}
