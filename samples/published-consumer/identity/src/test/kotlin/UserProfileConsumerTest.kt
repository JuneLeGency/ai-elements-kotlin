package dev.ai.elements.samples.identity

import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatBackendException
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.harness.FileUserProfileLedgerStore
import dev.ai.elements.harness.ModelBinding
import dev.ai.elements.harness.ProfileAction
import dev.ai.elements.harness.ProfileCandidate
import dev.ai.elements.harness.ProfileField
import dev.ai.elements.harness.ProfileProposalStatus
import dev.ai.elements.harness.ProfileSource
import dev.ai.elements.harness.UserProfileReview
import dev.ai.elements.harness.runHeadless
import java.nio.file.Files
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class UserProfileConsumerTest {
    @Test fun revokeAndRegrantDoNotReviveTheOldBackend() = runBlocking<Unit> {
        val prompts = mutableListOf<String>()
        val model = ModelBinding { tools, prompt, _ ->
            assertTrue(tools.isEmpty())
            prompts += prompt
            ChatBackend { flowOf(ChatEvent.TextDelta("text", "ok")) }
        }
        var grant: String? = "local-1"
        val previous = personalGreeting(model, "Indigo", "local-1") { grant }
        runHeadless(previous, "hello")
        for (revision in listOf(null, "local-2")) {
            grant = revision
            assertTrue(runCatching { runHeadless(previous, "hello") }.exceptionOrNull() is ChatBackendException)
        }
        runHeadless(personalGreeting(model, "Kestrel", "local-2") { grant }, "hello")
        assertEquals(2, prompts.size)
        assertTrue("Indigo" in prompts[0] && "Indigo" !in prompts[1] && "Kestrel" in prompts[1])
        assertTrue(prompts.none { "local-" in it })
    }

    @Test fun profileReviewBlocksResurrectionThroughPublishedCoordinates() = runBlocking<Unit> {
        val dir = Files.createTempDirectory("profile-consumer-").toFile()
        try {
            val review = UserProfileReview(FileUserProfileLedgerStore.scoped(dir, "acct-1"))
            val candidate = ProfileCandidate(
                id = "p1",
                field = ProfileField.PREFERRED_NAME,
                action = ProfileAction.SET,
                scope = "chat",
                proposedValue = "Indigo",
                source = ProfileSource("home", "t1", excerpt = "Call me Indigo", recordedAt = 100L),
            )
            assertEquals(
                listOf(ProfileProposalStatus.QUEUED),
                review.propose(listOf(candidate), { _, _ -> null }, now = 110L).map { it.status },
            )
            review.withdraw(ProfileField.PREFERRED_NAME, "chat", "Indigo", now = 120L)
            assertEquals(
                listOf(ProfileProposalStatus.SUPPRESSED_WITHDRAWN),
                review.propose(listOf(candidate.copy(id = "p2")), { _, _ -> null }, now = 130L).map { it.status },
            )
        } finally {
            dir.deleteRecursively()
        }
    }
}
