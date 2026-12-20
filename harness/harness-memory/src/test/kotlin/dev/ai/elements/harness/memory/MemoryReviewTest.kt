package dev.ai.elements.harness.memory

import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.harness.HistoryScope
import dev.ai.elements.harness.HistoryTurn
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MemoryReviewTest {
    @get:Rule val dir = TemporaryFolder()

    private fun source(
        conversationId: String = "chat-a",
        turnId: String = "turn-1",
        taskId: String? = null,
        runId: String? = null,
        excerpt: String = "I prefer green tea",
        recordedAt: Long = 1_000L,
    ) = MemorySource(conversationId, turnId, taskId, runId, excerpt, recordedAt)

    private fun addCandidate(
        id: String = "c1",
        file: String = Memory.MAIN,
        text: String = "- Prefers green tea",
        source: MemorySource = source(),
        baseVersion: String? = null,
        expiresAt: Long? = null,
        reason: String = "User preference",
    ) = MemoryCandidate(
        id = id,
        file = file,
        action = MemoryAction.ADD,
        proposedText = text,
        source = source,
        baseVersion = baseVersion,
        expiresAt = expiresAt,
        reason = reason,
    )

    private fun turn(
        account: String = "acct-a",
        conversation: String = "chat-a",
        taskId: String? = null,
        userText: String = "I like green tea",
        assistantId: String = "m1",
        assistantParts: List<dev.ai.elements.core.model.Part> = listOf(TextPart("p-$assistantId", "Got it!")),
    ) = HistoryTurn(
        scope = HistoryScope(account, conversation, taskId),
        user = Message(id = "u-$assistantId", role = Role.USER, parts = listOf(TextPart("pu-$assistantId", userText))),
        assistant = Message(id = assistantId, role = Role.ASSISTANT, parts = assistantParts),
    )

    @Test fun distinguishesAStandaloneRunFromATaskWithTheSameId() {
        assertFalse(source(taskId = "same").turnKey == source(runId = "same").turnKey)
    }

    @Test fun rejectionCannotCommitBetweenAnotherReviewersReadAndNoteWrite() = runBlocking<Unit> {
        val root = dir.newFolder("parallel")
        val notes = FileMemoryStore.scoped(root, "owner")
        fun ledger() = FileMemoryLedgerStore.scoped(root, "owner")
        val other = MemoryReview(notes, ledger())
        val draft = addCandidate()
        other.propose(draft, now = 2000L)
        val version = other.state().revision
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val slow = object : MemoryStore by notes {
            override suspend fun read(name: String, maxChars: Int): MemoryFile? {
                val value = notes.read(name, maxChars)
                entered.complete(Unit)
                release.await()
                return value
            }
        }
        val first = MemoryReview(slow, ledger())
        withTimeout(5000) {
            val accepted = async { runCatching { first.confirm(draft.id, version, 2100L) { true } } }
            entered.await()
            val rejected = async { runCatching { other.reject(draft.id, version, 2200L) } }
            delay(200)
            release.complete(Unit)
            val written = accepted.await().isSuccess
            assertEquals(!written, rejected.await().isSuccess)
            assertEquals(written, notes.read(Memory.MAIN, 500) != null)
            assertEquals(written, other.state().audit.single().decision == MemoryDecision.ACCEPTED)
        }
    }

    @Test fun forgettingAnOldValueDropsPendingEditsAndRequiresTombstonesOnReload() = runBlocking<Unit> {
        val file = File(dir.root, "ledger")
        val store = FileMemoryStore.scoped(dir.root, "owner")
        val review = MemoryReview(store, FileMemoryLedgerStore(file))
        val v = store.write(Memory.MAIN, "- old value", null)
        val edit = MemoryCandidate("edit", Memory.MAIN, MemoryAction.UPDATE, "- old value",
            "- new value", source(), baseVersion = v)
        assertEquals(ProposalStatus.QUEUED, review.propose(edit, 2000).status)
        review.forget(Memory.MAIN, "- old value", 3000)
        assertTrue(review.state().pending.isEmpty())
        assertFalse("old value" in file.readText())
        file.writeText(file.readText().replace("forgottenFingerprints", "missing"))
        assertTrue(runCatching { review.state() }.isFailure)
    }

    @Test fun confirmAddsNoteAndRecordsAuditWithoutExposingTextInToString() = runBlocking<Unit> {
        val root = dir.newFolder("confirm")
        val store = FileMemoryStore.scoped(root, "user-a")
        val ledgerStore = FileMemoryLedgerStore.scoped(root, "user-a")
        val review = MemoryReview(store, ledgerStore)

        val candidate = addCandidate(text = "- Secret preference omega", source = source(excerpt = "Do not log omega"), baseVersion = MemoryReview.ABSENT_VERSION)
        assertFalse("omega" in candidate.toString())
        assertFalse("omega" in candidate.source.toString())

        val outcome = review.propose(candidate, now = 2_000L)
        assertEquals(ProposalStatus.QUEUED, outcome.status)
        assertNull(store.read(Memory.MAIN, 100))
        // Dotfile ledger must never appear as a memory note.
        assertTrue(store.list(100).isEmpty())

        val revision = review.state().revision
        val entry = review.confirm(candidate.id, expectedRevision = revision, now = 2_500L) { true }
        assertEquals(MemoryDecision.ACCEPTED, entry.decision)
        assertEquals(Memory.MAIN, entry.file)
        assertNotNull(entry.resultingVersion)
        assertEquals("- Secret preference omega\n", store.read(Memory.MAIN, 200)?.content)
        assertTrue(review.state().pending.isEmpty())
        assertEquals(1, review.state().audit.size)

        // Restarting with fresh instances preserves the audit trail.
        val reopened = MemoryReview(FileMemoryStore.scoped(root, "user-a"), FileMemoryLedgerStore.scoped(root, "user-a"))
        assertEquals(1, reopened.state().audit.size)
        assertEquals(entry, reopened.state().audit.single())
    }

    @Test fun rejectedAndForgottenFactsNeverResurrectOrRetainPlaintext() = runBlocking<Unit> {
        val root = dir.newFolder("tombstones")
        val store = FileMemoryStore.scoped(root, "user-a")
        val ledgerFile = File(root, "ledger.json")
        val review = MemoryReview(store, FileMemoryLedgerStore(ledgerFile))

        val rejected = addCandidate(id = "r1", text = "- Dislikes reminders", source = source(excerpt = "No reminders please"))
        assertEquals(ProposalStatus.QUEUED, review.propose(rejected, now = 1_000L).status)
        review.reject("r1", review.state().revision, now = 1_100L)
        assertFalse("Dislikes reminders" in ledgerFile.readText())
        assertFalse("No reminders please" in ledgerFile.readText())

        // Same normalized fact from a later turn is suppressed.
        val retryRejected = addCandidate(id = "r2", text = "  - dislikes   reminders ", source = source(turnId = "turn-2"))
        assertEquals(ProposalStatus.SUPPRESSED_REJECTED, review.propose(retryRejected, now = 2_000L).status)
        assertTrue(review.state().pending.isEmpty())

        // Forget an existing passage via manual deletion API.
        store.write(Memory.MAIN, "- Lives in Tokyo\n- Prefers tea\n", null)
        val pendingForget = addCandidate(id = "f-pending", text = "- Lives in Tokyo", source = source(turnId = "turn-3"))
        // Already present so duplicate:
        assertEquals(ProposalStatus.DUPLICATE, review.propose(pendingForget, now = 2_100L).status)
        review.forget(Memory.MAIN, "- Lives in Tokyo", now = 2_200L)
        assertFalse("Lives in Tokyo" in ledgerFile.readText())

        // Even after deleting the note text itself, old turns cannot resurrect the forgotten fact.
        val current = requireNotNull(store.read(Memory.MAIN, 200))
        store.write(Memory.MAIN, "- Prefers tea\n", current.version)
        val resurrect = addCandidate(id = "f-retry", text = "- lives in tokyo", source = source(turnId = "turn-9"))
        assertEquals(ProposalStatus.SUPPRESSED_FORGOTTEN, review.propose(resurrect, now = 3_000L).status)
        assertTrue(review.state().pending.isEmpty())
    }

    @Test fun removeCandidateDeletesPassageAndBlocksResurrection() = runBlocking<Unit> {
        val root = dir.newFolder("remove")
        val store = FileMemoryStore.scoped(root, "user-a")
        val review = MemoryReview(store, FileMemoryLedgerStore.scoped(root, "user-a"))
        val version = store.write("prefs.md", "- Old secret token\n", null)

        val remove = MemoryCandidate(
            id = "rm-1",
            file = "prefs.md",
            action = MemoryAction.REMOVE,
            previousText = "- Old secret token",
            source = source(excerpt = "Forget my old secret"),
            baseVersion = version,
        )
        assertEquals(ProposalStatus.QUEUED, review.propose(remove, now = 1_000L).status)
        review.confirm("rm-1", review.state().revision, now = 1_100L) { true }
        assertNull(store.read("prefs.md", 100))

        // Re-proposing the removed fact must be blocked as forgotten.
        val addAgain = addCandidate(id = "add-again", file = "prefs.md", text = "- Old secret token", source = source(turnId = "turn-2"))
        assertEquals(ProposalStatus.SUPPRESSED_FORGOTTEN, review.propose(addAgain, now = 1_200L).status)
    }

    @Test fun detectsDuplicatesConflictsAndExpiry() = runBlocking<Unit> {
        val root = dir.newFolder("conflicts")
        val store = FileMemoryStore.scoped(root, "user-a")
        val review = MemoryReview(store, FileMemoryLedgerStore.scoped(root, "user-a"))
        val v1 = store.write(Memory.MAIN, "- Timezone: UTC\n", null)

        // Short substring must NOT falsely collide with full line.
        val partial = addCandidate(id = "p0", text = "Timezone")
        assertEquals(ProposalStatus.QUEUED, review.propose(partial, now = 1_000L).status)

        // Exact normalized bullet line IS a duplicate.
        val dup = addCandidate(id = "p1", text = "timezone: utc")
        assertEquals(ProposalStatus.DUPLICATE, review.propose(dup, now = 1_000L).status)

        // Duplicate pending candidate is rejected as DUPLICATE.
        val dupPending = addCandidate(id = "p0-dup", text = "timezone")
        assertEquals(ProposalStatus.DUPLICATE, review.propose(dupPending, now = 1_000L).status)

        // Expired candidate is never queued.
        val expired = addCandidate(id = "exp", text = "- Temporary fact", expiresAt = 900L)
        assertEquals(ProposalStatus.EXPIRED, review.propose(expired, now = 1_000L).status)

        // Two conflicting UPDATE candidates on the same previousText.
        val u1 = MemoryCandidate("u1", Memory.MAIN, MemoryAction.UPDATE, "- Timezone: UTC", "- Timezone: JST", source(), baseVersion = v1, expiresAt = 2_000L)
        val u2 = MemoryCandidate("u2", Memory.MAIN, MemoryAction.UPDATE, "- Timezone: UTC", "- Timezone: PST", source(), baseVersion = v1)
        assertEquals(ProposalStatus.QUEUED, review.propose(u1, now = 1_000L).status)
        assertEquals(ProposalStatus.CONFLICT, review.propose(u2, now = 1_000L).status)

        // Confirming an expired candidate fails without modifying memory.
        val revBefore = review.state().revision
        assertTrue(runCatching { review.confirm("u1", revBefore, now = 2_500L) { true } }.exceptionOrNull() is MemoryConflictException)
        assertEquals("- Timezone: UTC\n", store.read(Memory.MAIN, 200)?.content)
        assertEquals(1, review.pruneExpired(now = 2_500L))

        // Concurrent external edit invalidates baseVersion on confirm.
        val stale = MemoryCandidate("u3", Memory.MAIN, MemoryAction.UPDATE, "- Timezone: UTC", "- Timezone: CST", source(), baseVersion = v1)
        assertEquals(ProposalStatus.QUEUED, review.propose(stale, now = 2_600L).status)
        store.write(Memory.MAIN, "- Timezone: EST\n", v1)
        val revAfter = review.state().revision
        assertTrue(runCatching { review.confirm("u3", revAfter, now = 2_700L) { true } }.exceptionOrNull() is MemoryConflictException)
        assertEquals("- Timezone: EST\n", store.read(Memory.MAIN, 200)?.content)
    }

    @Test fun scanSkipsOtherScopesIncompleteTurnsAndAlreadyProcessedTurns() = runBlocking<Unit> {
        val root = dir.newFolder("scan")
        val store = FileMemoryStore.scoped(root, "acct-a")
        val review = MemoryReview(store, FileMemoryLedgerStore.scoped(root, "acct-a"))
        val scope = HistoryScope("acct-a", "chat-a")

        val turns = listOf(
            turn(account = "acct-b", assistantId = "other-acct"),
            turn(conversation = "chat-b", assistantId = "other-chat"),
            turn(taskId = "task-1", assistantId = "task-turn"),
            turn(assistantId = "streaming", assistantParts = listOf(TextPart("ps", "partial", isStreaming = true))),
            turn(assistantId = "waiting", assistantParts = listOf(ToolPart("t1", "write_file", state = ToolState.APPROVAL_REQUESTED))),
            turn(assistantId = "good-1", userText = "Prefer concise replies"),
            turn(assistantId = "good-2", userText = "Fail after first"),
        )

        var calls = mutableListOf<String>()
        val result = runCatching {
            review.scan(scope, turns, now = 1_000L, stillAuthorized = { true }) { t ->
                calls += t.assistant.id
                if (t.assistant.id == "good-2") error("Simulated network failure")
                listOf(addCandidate(id = "from-${t.assistant.id}", text = "- Concise replies", source = source(turnId = t.assistant.id)))
            }
        }
        assertTrue(result.isFailure)
        assertEquals(listOf("good-1", "good-2"), calls)
        assertEquals(1, review.state().pending.size)

        // Restart scan: good-1 is already persisted in processedTurns so it MUST NOT be extracted/billed again.
        calls = mutableListOf()
        val outcomes = review.scan(scope, turns, now = 2_000L, stillAuthorized = { true }) { t ->
            calls += t.assistant.id
            listOf(addCandidate(id = "from-${t.assistant.id}", text = "- Second fact", source = source(turnId = t.assistant.id)))
        }
        assertEquals(listOf("good-2"), calls)
        assertEquals(listOf(ProposalStatus.QUEUED), outcomes.map { it.status })
        assertEquals(2, review.state().pending.size)
    }

    @Test fun revocationAndConcurrentConfirmationsProtectMemory() = runBlocking<Unit> {
        val root = dir.newFolder("auth")
        val store = FileMemoryStore.scoped(root, "user-a")
        val review = MemoryReview(store, FileMemoryLedgerStore.scoped(root, "user-a"))
        val candidate = addCandidate(id = "c1", text = "- Only if authorized")
        review.propose(candidate, now = 1_000L)
        val rev = review.state().revision

        // Revoked right before confirm -> fails with no write.
        var allowed = false
        assertTrue(runCatching { review.confirm("c1", rev, now = 1_100L) { allowed } }.isFailure)
        assertNull(store.read(Memory.MAIN, 100))
        assertEquals(1, review.state().pending.size)

        // Two simultaneous confirms with the same revision -> exactly one wins.
        allowed = true
        val results = List(2) {
            async { runCatching { review.confirm("c1", rev, now = 1_200L) { allowed } } }
        }.awaitAll()
        assertEquals(1, results.count { it.isSuccess })
        assertEquals(1, results.count { it.exceptionOrNull() is MemoryConflictException })
        assertEquals("- Only if authorized\n", store.read(Memory.MAIN, 100)?.content)
    }

    @Test fun corruptLedgerFailsClosedInsteadOfWipingTombstones() = runBlocking<Unit> {
        val root = dir.newFolder("corrupt")
        val ledgerFile = File(root, "ledger.json").apply { writeText("{corrupt") }
        val review = MemoryReview(FileMemoryStore.scoped(root, "user-a"), FileMemoryLedgerStore(ledgerFile))
        assertTrue(runCatching { review.state() }.isFailure)
        assertTrue(runCatching { review.propose(addCandidate(), now = 1_000L) }.isFailure)
    }

    @Test fun scopesAndTaskCleanupAreIsolated() = runBlocking<Unit> {
        val root = dir.newFolder("scopes")
        val userReview = MemoryReview(FileMemoryStore.scoped(root, "u1"), FileMemoryLedgerStore.scoped(root, "u1"))
        val taskReview = MemoryReview(
            FileMemoryStore.scoped(root, "u1", "p1", "c1", "t1"),
            FileMemoryLedgerStore.scoped(root, "u1", "p1", "c1", "t1"),
        )
        userReview.propose(addCandidate(id = "u-item", text = "- User level"), now = 1_000L)
        taskReview.propose(addCandidate(id = "t-item", text = "- Task level"), now = 1_000L)
        assertEquals(1, userReview.state().pending.size)
        assertEquals(1, taskReview.state().pending.size)

        taskReview.clear()
        assertTrue(taskReview.state().pending.isEmpty())
        assertEquals(1, userReview.state().pending.size)
    }
}
