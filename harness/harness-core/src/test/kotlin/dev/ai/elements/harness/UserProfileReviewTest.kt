package dev.ai.elements.harness

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UserProfileReviewTest {
    @get:Rule val temp = TemporaryFolder()

    private fun source(turn: String = "t1", excerpt: String = "Call me Lin") = ProfileSource(
        conversationId = "home",
        turnId = turn,
        excerpt = excerpt,
        recordedAt = 100L,
    )

    @Test fun accessRevokedDuringLedgerReadDoesNotExposePendingValues() = runTest {
        var granted = true
        val store = object : UserProfileLedgerStore by FileUserProfileLedgerStore(File(temp.root, "ledger")) {
            override suspend fun read(): UserProfileLedger {
                granted = false
                return UserProfileLedger()
            }
        }
        val review = UserProfileReview(store)
        assertTrue(runCatching { review.ledger { granted } }.exceptionOrNull() is IllegalStateException)
        granted = true
        var called = false
        val candidate = ProfileCandidate("c", ProfileField.PREFERRED_NAME, ProfileAction.SET,
            "home", proposedValue = "Lin", source = source())
        assertTrue(runCatching {
            review.propose(listOf(candidate), { _, _ -> called = true; null }, 200, { granted })
        }.isFailure)
        assertFalse(called)
    }

    @Test fun runAndTaskSourcesHaveDifferentReplayKeys() {
        val record = source()
        assertEquals("home:t1", record.turnKey)
        assertEquals("home:id:t1", record.copy(taskId = "id").turnKey)
        assertFalse(record.copy(taskId = "id").turnKey == record.copy(runId = "id").turnKey)
    }

    @Test fun concurrentReviewersMustNotApplyTheSameDecisionTwice() = runBlocking<Unit> {
        val file = File(temp.root, "profile.json")
        fun open() = UserProfileReview(FileUserProfileLedgerStore(file))
        val a = open()
        val b = open()
        val candidate = ProfileCandidate("c", ProfileField.PREFERRED_NAME, ProfileAction.SET,
            "home", proposedValue = "Lin", source = source())
        a.propose(listOf(candidate), { _, _ -> null }, 200)
        val revision = a.ledger().revision
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var writes = 0
        suspend fun confirm(reviewer: UserProfileReview) = runCatching {
            reviewer.confirm("c", revision, { _, _ -> null }, {
                writes++
                entered.complete(Unit)
                release.await()
            }, 300)
        }
        withTimeout(5000) {
            val first = async { confirm(a) }
            entered.await()
            val second = async { confirm(b) }
            delay(200)
            release.complete(Unit)
            assertTrue(first.await().isSuccess)
            assertTrue(second.await().exceptionOrNull() is IllegalStateException)
            assertEquals(1, writes)
        }
    }

    @Test fun aProcessedTurnCannotReintroduceThePreviousNameAfterCorrectionAndRemoval() = runTest {
        val review = UserProfileReview(FileUserProfileLedgerStore(File(temp.root, "ledger")))
        var name: String? = null
        suspend fun propose(item: ProfileCandidate) = review.propose(listOf(item), { _, _ -> name },
            200, processedTurnKey = item.source.turnKey).single().status
        suspend fun accept(item: ProfileCandidate) {
            assertEquals(ProfileProposalStatus.QUEUED, propose(item))
            review.confirm(item.id, review.ledger().revision, { _, _ -> name }, { name = it.proposedValue }, 300)
        }
        val first = ProfileCandidate("one", ProfileField.PREFERRED_NAME, ProfileAction.SET,
            "home", proposedValue = "Lin", source = source())
        accept(first)
        accept(first.copy(id = "two", action = ProfileAction.UPDATE, previousValue = "Lin", proposedValue = "Bo",
            source = source("t2", "Use Bo")))
        accept(first.copy(id = "three", action = ProfileAction.REMOVE, previousValue = "Bo", proposedValue = null,
            source = source("t3", "Remove Bo")))
        assertEquals(ProfileProposalStatus.DUPLICATE, propose(first.copy(id = "retry")))
        assertTrue(review.ledger().pending.isEmpty())
        assertEquals(ProfileProposalStatus.QUEUED, propose(first.copy(id = "new", source = source("t4"))))
    }

    @Test fun withdrawalPurgesPendingReplacementAndMissingTombstonesFailClosed() = runTest {
        val file = File(temp.root, "ledger")
        val review = UserProfileReview(FileUserProfileLedgerStore(file))
        val edit = ProfileCandidate("edit", ProfileField.PREFERRED_NAME, ProfileAction.UPDATE,
            "chat", "old value", "new value", source())
        assertEquals(ProfileProposalStatus.QUEUED, review.propose(listOf(edit), { _, _ -> "old value" }, 200).single().status)
        review.withdraw(edit.field, edit.scope, "old value", 300)
        assertTrue(review.ledger().pending.isEmpty())
        assertFalse("old value" in file.readText())
        file.writeText(file.readText().replace("withdrawnFingerprints", "missing"))
        assertTrue(runCatching { review.ledger() }.isFailure)
    }

    @Test fun confirmUpdateRejectAndWithdrawRespectCasAndHashOnlyTombstones() = runTest {
        val values = mutableMapOf<Pair<ProfileField, String>, String>()
        val store = FileUserProfileLedgerStore.scoped(temp.newFolder("profile"), "acct-1")
        val review = UserProfileReview(store)

        val setName = ProfileCandidate(
            id = "c1",
            field = ProfileField.PREFERRED_NAME,
            action = ProfileAction.SET,
            scope = "chat",
            proposedValue = "Lin",
            source = source("t1", "Call me Lin"),
            expiresAt = 1_000L,
            reason = "User stated preferred name",
        )
        assertTrue("Lin" !in setName.toString() && "Call me Lin" !in setName.toString())

        val queued = review.propose(
            candidates = listOf(setName),
            currentValue = { field, scope -> values[field to scope] },
            now = 200L,
            processedTurnKey = setName.source.turnKey,
        )
        assertEquals(listOf(ProfileProposalStatus.QUEUED), queued.map { it.status })

        val rev1 = review.ledger().revision
        val accepted = review.confirm(
            candidateId = "c1",
            expectedRevision = rev1,
            currentValue = { field, scope -> values[field to scope] },
            apply = { c -> values[c.field to c.scope] = requireNotNull(c.proposedValue) },
            now = 250L,
        )
        assertEquals(ProfileDecision.ACCEPTED, accepted.decision)
        assertEquals("Lin", values[ProfileField.PREFERRED_NAME to "chat"])
        assertEquals(setOf("home:t1"), review.ledger().processedTurns)

        // Proposing an UPDATE with stale previousValue conflicts; matching previousValue queues.
        val staleUpdate = ProfileCandidate(
            id = "c2-stale",
            field = ProfileField.PREFERRED_NAME,
            action = ProfileAction.UPDATE,
            scope = "chat",
            previousValue = "OldName",
            proposedValue = "Chen",
            source = source("t2", "Switch to Chen"),
        )
        assertEquals(
            ProfileProposalStatus.CONFLICT,
            review.propose(listOf(staleUpdate), { f, s -> values[f to s] }, now = 300L).single().status,
        )

        val validUpdate = staleUpdate.copy(id = "c2", previousValue = "Lin")
        assertEquals(
            ProfileProposalStatus.QUEUED,
            review.propose(listOf(validUpdate), { f, s -> values[f to s] }, now = 300L).single().status,
        )

        // Reject stores only a SHA-256 fingerprint and blocks re-proposing the same value.
        val rev2 = review.ledger().revision
        assertEquals(ProfileDecision.REJECTED, review.reject("c2", rev2, now = 310L).decision)
        assertEquals(
            ProfileProposalStatus.SUPPRESSED_REJECTED,
            review.propose(listOf(validUpdate.copy(id = "c2-again")), { f, s -> values[f to s] }, now = 320L).single().status,
        )

        // Withdraw drops pending items and persists only a hash tombstone (no deleted plaintext on disk).
        val removeEntry = review.withdraw(ProfileField.PREFERRED_NAME, "chat", "SecretNickname", now = 400L)
        assertEquals(ProfileDecision.WITHDRAWN, removeEntry.decision)
        values.remove(ProfileField.PREFERRED_NAME to "chat")

        val ledgerFile = temp.root.walkTopDown().first { it.name == FileUserProfileLedgerStore.FILENAME }
        assertFalse("SecretNickname" in ledgerFile.readText())
        assertFalse("Chen" in ledgerFile.readText())

        val resurrected = setName.copy(id = "c3", proposedValue = "SecretNickname", source = source("t3", "old chat"))
        assertEquals(
            ProfileProposalStatus.SUPPRESSED_WITHDRAWN,
            review.propose(listOf(resurrected), { f, s -> values[f to s] }, now = 450L).single().status,
        )

        // Prune expired candidates and verify reopening preserves tombstones.
        val expiring = ProfileCandidate(
            id = "c4",
            field = ProfileField.LANGUAGE,
            action = ProfileAction.SET,
            scope = "tasks",
            proposedValue = "Japanese",
            source = source("t4", "Prefer Japanese"),
            expiresAt = 500L,
        )
        assertEquals(ProfileProposalStatus.QUEUED, review.propose(listOf(expiring), { f, s -> values[f to s] }, now = 460L).single().status)
        assertEquals(1, review.pruneExpired(now = 500L))
        assertTrue(review.ledger().pending.isEmpty())

        val reopened = UserProfileReview(FileUserProfileLedgerStore(ledgerFile))
        assertTrue(reopened.ledger().withdrawnFingerprints.isNotEmpty())
        assertTrue(reopened.ledger().rejectedFingerprints.isNotEmpty())
    }

    @Test fun staleRevisionRevocationAndSingleLineValidationFailClosed() = runTest {
        val store = FileUserProfileLedgerStore(File(temp.newFolder("profile-guard"), FileUserProfileLedgerStore.FILENAME))
        val review = UserProfileReview(store)
        val candidate = ProfileCandidate(
            id = "c1",
            field = ProfileField.HABITS,
            action = ProfileAction.SET,
            scope = "chat",
            proposedValue = "Bullet summaries",
            source = source("t1", "Bullet summaries"),
        )
        review.propose(listOf(candidate), { _, _ -> null }, now = 10L)

        var applied = false
        val badRev = runCatching {
            review.confirm("c1", "wrong-revision", { _, _ -> null }, { applied = true }, now = 20L)
        }.exceptionOrNull()
        assertTrue(badRev is IllegalStateException)
        assertFalse(applied)

        val rev = review.ledger().revision
        val revoked = runCatching {
            review.confirm("c1", rev, { _, _ -> null }, { applied = true }, now = 20L, stillAuthorized = { false })
        }.exceptionOrNull()
        assertTrue(revoked is IllegalStateException)
        assertFalse(applied)

        assertTrue(
            runCatching {
                ProfileCandidate(
                    id = "bad",
                    field = ProfileField.PREFERRED_NAME,
                    action = ProfileAction.SET,
                    scope = "chat",
                    proposedValue = "Lin\nInjected",
                    source = source("t2", "bad"),
                )
            }.exceptionOrNull() is IllegalArgumentException,
        )
        assertEquals("Lin", ProfileField.PREFERRED_NAME.valueOf(UserProfile(preferredName = " Lin ")))
        assertTrue(runCatching { review.clear(stillAuthorized = { false }) }.isFailure)
    }

    @Test fun corruptLedgerFailsClosedInsteadOfLosingTombstones() = runTest {
        val file = File(temp.newFolder("profile-corrupt"), FileUserProfileLedgerStore.FILENAME)
        file.writeText("{corrupt")
        val review = UserProfileReview(FileUserProfileLedgerStore(file))
        assertTrue(runCatching { review.ledger() }.isFailure)
    }
}
