package dev.ai.elements.harness.memory

import java.io.File
import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReviewRecoveryTest {
    @get:Rule val temp = TemporaryFolder()
    private val ledger get() = temp.root.resolve(FileMemoryLedgerStore.FILENAME)
    private val notes get() = FileMemoryStore(temp.root)
    private fun open() = MemoryReview(notes, FileMemoryLedgerStore(ledger))
    private val source = MemorySource("chat", "turn", excerpt = "User preference", recordedAt = 1)
    private val add = MemoryCandidate("one", Memory.MAIN, MemoryAction.ADD, proposedText = "Jasmine", source = source)

    private suspend fun queue(candidate: MemoryCandidate): String {
        assertEquals(ProposalStatus.QUEUED, open().propose(candidate, 10).status)
        return open().state().revision
    }

    /** Simulate an unavailable final checkpoint after the prepared ledger reached disk. */
    private suspend fun interrupt(candidate: MemoryCandidate): String {
        val revision = queue(candidate)
        val result = runCatching {
            open().confirm(candidate.id, revision, 20) {
                if ("\"version\":2" in ledger.readText()) {
                    check(temp.root.resolve(".${ledger.name}.tmp").mkdir())
                }
                true
            }
        }
        assertTrue(result.exceptionOrNull() is IOException)
        assertTrue("\"version\":2" in ledger.readText())
        return revision
    }

    @Test fun revokedBeforeReplacementLeavesPendingForFreshReview() = runBlocking<Unit> {
        val rev = queue(add)
        val failed = runCatching { open().confirm(add.id, rev, 20) { "\"version\":2" !in ledger.readText() } }
        assertTrue(failed.isFailure)
        assertNull(notes.read(Memory.MAIN, 200))
        val state = open().state()
        assertEquals(add, state.pending.single())
        assertTrue(state.audit.isEmpty())
        assertNotEquals(rev, state.revision)
        assertTrue(runCatching { open().confirm(add.id, rev, 30) { true } }.isFailure)
        open().confirm(add.id, state.revision, 40) { true }
        assertEquals("Jasmine\n", notes.read(Memory.MAIN, 200)?.content)
    }

    @Test fun concurrentReopenFinalizesOneAdditionWithoutAppendingAgain() = runBlocking<Unit> {
        val rev = interrupt(add)
        val original = requireNotNull(notes.read(Memory.MAIN, 200))
        val states = List(5) { async { open().state() } }.awaitAll()
        val state = states.distinct().single()
        assertTrue(state.pending.isEmpty())
        assertEquals(original.version, state.audit.single().resultingVersion)
        assertEquals(20L, state.audit.single().decidedAt)
        assertEquals(MemoryDecision.ACCEPTED, state.audit.single().decision)
        assertTrue(runCatching { open().confirm(add.id, rev, 30) { true } }.isFailure)
        assertEquals(original, notes.read(Memory.MAIN, 200))
        assertEquals("Jasmine\n", original.content)
        assertFalse("Jasmine" in ledger.readText())
        assertFalse("\"commit\"" in ledger.readText())
    }

    @Test fun removedTopicsAndEmptyMainRecoverTheirTombstones() = runBlocking<Unit> {
        for (file in listOf("tea.md", Memory.MAIN)) {
            val version = notes.write(file, "Jasmine\n", null)
            val remove = MemoryCandidate(file, file, MemoryAction.REMOVE, previousText = "Jasmine",
                source = source, baseVersion = version)
            interrupt(remove)
            val state = open().state()
            val saved = notes.read(file, 200)
            if (file == Memory.MAIN) assertTrue(requireNotNull(saved).content.isBlank()) else assertNull(saved)
            assertEquals(saved?.version, state.audit.last().resultingVersion)
            assertTrue(remove.fingerprint in state.forgottenFingerprints)
            assertFalse("Jasmine" in ledger.readText())
            assertEquals(ProposalStatus.SUPPRESSED_FORGOTTEN,
                open().propose(add.copy(file = file), 40).status)
        }
    }

    @Test fun divergentNoteDoesNotGetOverwrittenOrFalselyAccepted() = runBlocking<Unit> {
        val version = notes.write(Memory.MAIN, "Jasmine\n", null)
        val edit = MemoryCandidate("two", Memory.MAIN, MemoryAction.UPDATE, "Jasmine", "Mint", source, version)
        interrupt(edit)
        val pending = ledger.readText()
        val written = requireNotNull(notes.read(Memory.MAIN, 200))
        assertEquals("Mint\n", written.content)
        val other = notes.write(Memory.MAIN, "Rose\n", written.version)
        assertTrue(runCatching { open().state() }.exceptionOrNull() is MemoryConflictException)
        assertEquals(pending, ledger.readText())
        assertEquals("Rose\n", notes.read(Memory.MAIN, 200)?.content)
        // Manual reconciliation puts the exact reviewed result back.
        notes.write(Memory.MAIN, written.content, other)
        assertEquals(MemoryAction.UPDATE, open().state().audit.single().action)
    }

    @Test fun incompletePreparationCannotEraseAReview() = runBlocking<Unit> {
        interrupt(add)
        val broken = ledger.readText().replace("\"after\"", "\"missing\"")
        ledger.writeText(broken)
        assertTrue(runCatching { open().state() }.isFailure)
        assertEquals(broken, ledger.readText())
    }
}
