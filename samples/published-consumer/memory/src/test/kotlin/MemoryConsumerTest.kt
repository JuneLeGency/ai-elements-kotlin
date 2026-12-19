package dev.ai.elements.samples.memory

import dev.ai.elements.harness.memory.FileMemoryLedgerStore
import dev.ai.elements.harness.memory.FileMemoryStore
import dev.ai.elements.harness.memory.Memory
import dev.ai.elements.harness.memory.MemoryAction
import dev.ai.elements.harness.memory.MemoryCandidate
import dev.ai.elements.harness.memory.MemoryConflictException
import dev.ai.elements.harness.memory.MemoryReview
import dev.ai.elements.harness.memory.MemorySource
import dev.ai.elements.harness.memory.ProposalStatus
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

    @Test fun reviewRequiresConfirmationAndBlocksForgottenFacts() = runBlocking<Unit> {
        val root = directory.root
        val store = FileMemoryStore.scoped(root, "owner-a")
        val review = MemoryReview(store, FileMemoryLedgerStore.scoped(root, "owner-a"))
        val src = MemorySource("chat-1", "turn-1", excerpt = "Call me Sam", recordedAt = 1_000L)
        val candidate = MemoryCandidate("c1", Memory.MAIN, MemoryAction.ADD, proposedText = "- Prefers Sam", source = src)
        assertEquals(ProposalStatus.QUEUED, review.propose(candidate, now = 1_000L).status)
        assertNull(store.read(Memory.MAIN, 100))
        review.reject("c1", review.state().revision, now = 1_100L)
        val retry = candidate.copy(id = "c2", source = src.copy(turnId = "turn-2"))
        assertEquals(ProposalStatus.SUPPRESSED_REJECTED, review.propose(retry, now = 1_200L).status)
    }
}
