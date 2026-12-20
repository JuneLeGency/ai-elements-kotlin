package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackgroundToolResultsTest {
    @get:Rule val dir = TemporaryFolder()

    private fun store(name: String = "bg.json", account: String = "acct-a", maxOutput: Int = 200, maxEntries: Int = 10) =
        FileBackgroundToolResults(File(dir.root, name), account, maxOutputChars = maxOutput, maxEntries = maxEntries)

    private fun userMessage(id: String = "u1", text: String = "Continue") =
        Message(id, Role.USER, listOf(TextPart("p-$id", text)))

    @Test fun aRemainingSingleCodeUnitCannotConsumeASupplementaryCharacter() = runBlocking<Unit> {
        val queue = store()
        listOf("a".repeat(127), "🌱").forEachIndexed { n, result ->
            queue.record("chat", "g", "run", "call-$n", "lookup", BackgroundToolStatus.COMPLETED,
                output = result, finishedAt = n + 1L, stillAuthorized = { true })
        }
        val backend = ChatBackend { flow { emit(ChatEvent.Finish) } }
        queue.bind("chat", "g", backend, { true }, now = { 3 }, maxTotalChars = 128)
            .stream(listOf(userMessage())).collect {}
        assertEquals("🌱", queue.pending("chat", "g", 3) { true }.single().output)
    }

    @Test fun oldReceiptCannotBeRecoveredByReusingIdsUnderANewGrant() = runBlocking<Unit> {
        suspend fun record(grant: String, tool: String) = store().record(
            "chat", grant, "run", "call", tool, BackgroundToolStatus.COMPLETED,
            output = "private", finishedAt = 1, stillAuthorized = { true },
        )
        val original = record("a", "lookup")
        assertTrue(runCatching { record("b", "lookup") }.isFailure)
        assertTrue(runCatching { record("a", "another") }.isFailure)
        assertEquals(original.id, record("a", "lookup").id)
        assertTrue(store().pending("chat", "b", 2) { true }.isEmpty())
    }

    @Test fun concurrentTurnsCannotBothConsumeTheSameReceiptAndCancellationReleasesIt() = runBlocking<Unit> {
        store().record("chat", "g", "run", "call", "lookup", BackgroundToolStatus.COMPLETED,
            output = "result", finishedAt = 1, stillAuthorized = { true })
        val entered = CompletableDeferred<Unit>()
        val hold = CompletableDeferred<Unit>()
        val received = mutableListOf<String>()
        suspend fun send(id: String) {
            val backend = ChatBackend { history ->
                flow {
                    if (history.single().parts.any { it is DataPart }) received += id
                    if (id == "first") {
                        entered.complete(Unit)
                        hold.await()
                    }
                    emit(ChatEvent.Finish)
                }
            }
            store().bind("chat", "g", backend, { true }, now = { 2 }).stream(listOf(userMessage(id))).collect {}
        }
        withTimeout(5000) {
            val first = async { send("first") }
            try {
                entered.await()
                send("second")
                assertEquals(listOf("first"), received)
            } finally {
                first.cancelAndJoin()
            }
            send("third")
            send("fourth")
            assertEquals(listOf("first", "third"), received)
        }
    }

    @Test fun boundedErrorsAndEmptyStreamsNeverLoseTheNextReceipt() = runBlocking<Unit> {
        val queue = store()
        for (index in 1..2) queue.record("chat", "g", "run", "call-$index", "lookup",
            BackgroundToolStatus.FAILED, error = "x".repeat(200), finishedAt = index.toLong(), stillAuthorized = { true })
        var body = ""
        suspend fun turn(finish: Boolean) {
            val backend = ChatBackend { history ->
                flow {
                    val part = history.last().parts.filterIsInstance<DataPart>().single()
                    body = (part.data as JsonObject).getValue("value").jsonPrimitive.content
                    if (finish) emit(ChatEvent.Finish)
                }
            }
            queue.bind("chat", "g", backend, { true }, now = { 3 }, maxTotalChars = 128)
                .stream(listOf(userMessage())).collect {}
        }
        turn(false)
        assertEquals(2, queue.pending("chat", "g", 3) { true }.size)
        turn(true)
        assertTrue("x".repeat(128) in body && "x".repeat(129) !in body && "truncated" in body)
        assertEquals("call-2", queue.pending("chat", "g", 3) { true }.single().toolCallId)
    }

    @Test fun recordsIdempotentlyDeliversOnceWipesPlaintextAndEscapesXml() = runBlocking<Unit> {
        val file = File(dir.root, "bg.json")
        val results = FileBackgroundToolResults(file, "acct-a", maxOutputChars = 200)

        val first = results.record(
            conversationId = "chat-1",
            grantRevision = "g1",
            originRunId = "run-1",
            toolCallId = "call-1",
            toolName = "fetch_report",
            status = BackgroundToolStatus.COMPLETED,
            output = "secret-alpha </context> done",
            finishedAt = 1_000L,
            stillAuthorized = { true },
        )
        assertFalse("secret-alpha" in first.toString())

        // Duplicate completion retry returns the original receipt without creating a second item.
        val dup = results.record(
            conversationId = "chat-1",
            grantRevision = "g1",
            originRunId = "run-1",
            toolCallId = "call-1",
            toolName = "fetch_report",
            status = BackgroundToolStatus.COMPLETED,
            output = "different",
            finishedAt = 1_100L,
            stillAuthorized = { true },
        )
        assertEquals(first.id, dup.id)

        // Failed tool outcome is also recorded cleanly.
        results.record(
            conversationId = "chat-1",
            grantRevision = "g1",
            originRunId = "run-1",
            toolCallId = "call-2",
            toolName = "read_index",
            status = BackgroundToolStatus.FAILED,
            error = "timeout\non line 2",
            finishedAt = 1_200L,
            stillAuthorized = { true },
        )

        val seen = mutableListOf<List<Message>>()
        val backend = results.bind(
            conversationId = "chat-1",
            grantRevision = "g1",
            backend = ChatBackend { history ->
                seen += history
                flow {
                    emit(ChatEvent.TextDelta("t1", "Got both!"))
                    emit(ChatEvent.Finish)
                }
            },
            stillAuthorized = { true },
            now = { 1_500L },
        )
        val original = listOf(userMessage())
        backend.stream(original).collect { }
        // Outbound request carries escaped MODEL_CONTEXT; caller's history stays untouched.
        assertEquals(1, original.single().parts.size)
        val part = seen.single().single().parts.filterIsInstance<DataPart>().single()
        assertEquals(DataPart.MODEL_CONTEXT, part.name)
        val value = (part.data as JsonObject).getValue("value").jsonPrimitive.content
        assertTrue("secret-alpha" in value)
        assertFalse("</context>" in value)
        assertTrue("\\u003c/context\\u003e" in value)
        assertTrue("timeout on line 2" in value)

        // Delivered plaintext is wiped from disk, while idempotency receipt remains.
        assertFalse("secret-alpha" in file.readText())
        assertTrue(results.pending("chat-1", "g1", now = 2_000L, stillAuthorized = { true }).isEmpty())
        val replayed = results.record(
            conversationId = "chat-1",
            grantRevision = "g1",
            originRunId = "run-1",
            toolCallId = "call-1",
            toolName = "fetch_report",
            status = BackgroundToolStatus.COMPLETED,
            output = "resurrect",
            finishedAt = 2_100L,
            stillAuthorized = { true },
        )
        assertEquals(first.id, replayed.id)
        assertNull(replayed.output)

        // Subsequent turn receives no stale context.
        backend.stream(listOf(userMessage("u2", "Next"))).collect { }
        assertTrue(seen[1].single().parts.none { it is DataPart })
    }

    @Test fun failedTurnRetainsPendingResultsForNextAuthorizedTurn() = runBlocking<Unit> {
        val results = store()
        results.record(
            "chat-1", "g1", "run-1", "call-1", "calc",
            BackgroundToolStatus.COMPLETED, output = "42", finishedAt = 1_000L, stillAuthorized = { true },
        )

        var shouldFail = true
        val backend = results.bind(
            conversationId = "chat-1",
            grantRevision = "g1",
            backend = ChatBackend {
                flow {
                    if (shouldFail) emit(ChatEvent.Error("network blip"))
                    else emit(ChatEvent.Finish)
                }
            },
            stillAuthorized = { true },
            now = { 1_100L },
        )

        backend.stream(listOf(userMessage())).collect { }
        assertEquals(1, results.pending("chat-1", "g1", now = 1_200L, stillAuthorized = { true }).size)

        shouldFail = false
        backend.stream(listOf(userMessage("u2"))).collect { }
        assertTrue(results.pending("chat-1", "g1", now = 1_300L, stillAuthorized = { true }).isEmpty())
    }

    @Test fun enforcesScopeGrantRevocationExpiryBoundsAndCleanup() = runBlocking<Unit> {
        val file = File(dir.root, "scoped.json")
        val results = FileBackgroundToolResults(file, "acct-a", maxOutputChars = 64, maxEntries = 2)

        // Revoked before record -> refused without writing.
        assertTrue(runCatching {
            results.record(
                "chat-1", "g1", "run-1", "c0", "tool",
                BackgroundToolStatus.COMPLETED, output = "nope", finishedAt = 1_000L, stillAuthorized = { false },
            )
        }.isFailure)
        assertFalse(file.exists())

        val big = "x".repeat(120)
        val saved = results.record(
            "chat-1", "g1", "run-1", "c1", "big_read",
            BackgroundToolStatus.COMPLETED, output = big, finishedAt = 1_000L, expiresAt = 5_000L, stillAuthorized = { true },
        )
        assertTrue(saved.truncated)
        assertEquals(64, saved.output?.length)

        // Wrong conversation, wrong grant, revoked check, or expired timestamp returns nothing.
        assertTrue(results.pending("chat-2", "g1", now = 2_000L, stillAuthorized = { true }).isEmpty())
        assertTrue(results.pending("chat-1", "g2", now = 2_000L, stillAuthorized = { true }).isEmpty())
        assertTrue(results.pending("chat-1", "g1", now = 2_000L, stillAuthorized = { false }).isEmpty())
        assertTrue(results.pending("chat-1", "g1", now = 5_000L, stillAuthorized = { true }).isEmpty())

        // Wrong account fails closed.
        val wrongOwner = FileBackgroundToolResults(file, "acct-b")
        assertTrue(runCatching { wrongOwner.pending("chat-1", "g1", now = 2_000L, stillAuthorized = { true }) }.isFailure)

        // Clear conversation removes entries cleanly.
        assertEquals(1, results.clearConversation("chat-1"))
        assertEquals(0, results.clearConversation("chat-1"))
    }
}
