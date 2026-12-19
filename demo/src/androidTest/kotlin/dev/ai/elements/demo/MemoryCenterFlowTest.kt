package dev.ai.elements.demo

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.data.AgentsStore
import dev.ai.elements.demo.data.SubAgentDef
import dev.ai.elements.demo.data.TaskSpendSettings
import dev.ai.elements.demo.ui.SettingsPage
import dev.ai.elements.harness.HistoryScope
import dev.ai.elements.harness.HistoryTurn
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.harness.memory.FileMemoryStore
import dev.ai.elements.harness.memory.Memory
import dev.ai.elements.harness.memory.MemoryAction
import dev.ai.elements.harness.memory.MemoryCandidate
import dev.ai.elements.harness.memory.MemoryDecision
import dev.ai.elements.harness.memory.MemorySource
import dev.ai.elements.harness.memory.ProposalStatus
import dev.ai.elements.harness.runHeadless
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.TaskRuntime
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class MemoryCenterFlowTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val answer = """{"message":{"role":"assistant","content":"ok"},"done":true}"""

    private fun tap(tag: String) {
        compose.waitUntilAtLeastOneExists(hasTestTag(tag), 12_000)
        val node = compose.onNodeWithTag(tag)
        if (tag != "notes-back" && tag != "notes-confirm-delete") node.performScrollTo()
        node.performClick()
    }

    private fun openNotes() {
        tap("capabilities-button")
        tap("capabilities-manage")
        val page = "settings-${SettingsPage.DEVICE}"
        compose.onNodeWithTag("settings-list").performScrollToNode(hasTestTag(page))
        tap(page)
        compose.onNodeWithTag("settings-page").performScrollToNode(hasTestTag("memory-center"))
        tap("memory-center")
    }

    private fun profile(port: Int) = ProviderProfile(UUID.randomUUID().toString(), "Notebook", ProviderKind.OLLAMA,
        "http://127.0.0.1:$port", "local")

    private fun app(profile: ProviderProfile) = resetDemoApp(profile).also { app ->
        app.leanAgent()
        app.agents.update { it.copy(memory = true) }
    }

    private fun JsonObject.prompt() = getValue("messages").jsonArray.first().jsonObject.getValue("content").jsonPrimitive.content

    @Test fun previewAndCopyOneLegacyNoteThenEditSearchPauseAndDelete() = runBlocking<Unit> {
        val profile = profile(1)
        val app = app(profile)
        val books = app.runtime.notebooks
        val owner = books.owner(profile)
        val legacy = FileMemoryStore(app.filesDir.resolve("memory"))
        val name = "legacy-${UUID.randomUUID()}.md"
        val version = legacy.write(name, "old fixture", null)
        try {
            assertTrue(books.list(owner, false).isEmpty())
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                openNotes()
                tap("notes-legacy")
                tap("note-$name")
                compose.onNodeWithTag("notes-body").assertTextContains("old fixture", substring = true)
                assertTrue(books.list(owner, false).isEmpty())
                tap("notes-save")
                tap("note-$name")
                compose.onNodeWithTag("notes-body").performTextReplacement("new fixture")
                scenario.hideKeyboard()
                tap("notes-save")
                compose.waitUntilAtLeastOneExists(hasTestTag("notes-search"), 12_000)
                compose.onNodeWithTag("notes-search").performTextReplacement("new fixture")
                scenario.hideKeyboard()
                tap("note-$name")
                compose.onNodeWithTag("notes-body").assertTextContains("new fixture", substring = true)
                tap("notes-back")
                tap("notes-share")
                compose.waitUntil(8_000) { app.agents.settings.value.notebooks[owner]?.shareMain == true }
                assertTrue(AgentsStore(app).settings.value.notebooks.getValue(owner).shareMain)
                tap("notes-enabled")
                compose.waitUntil(8_000) { app.agents.settings.value.notebooks[owner]?.enabled == false }
                assertFalse(app.agents.settings.value.notebooks.getValue(owner).shareMain)
                tap("note-$name")
                tap("notes-delete")
                tap("notes-confirm-delete")
                compose.waitUntilAtLeastOneExists(hasTestTag("notes-new"), 10_000)
                assertTrue(books.list(owner, false).isEmpty())
                tap("notes-new")
                compose.onNodeWithTag("notes-body").performTextReplacement("local only")
                scenario.hideKeyboard()
                tap("notes-save")
                compose.waitUntilAtLeastOneExists(hasTestTag("note-MEMORY.md"), 10_000)
                assertEquals("local only", books.read(owner, Memory.MAIN, false).content)
            }
            assertEquals("old fixture", legacy.read(name, 100)!!.content)
        } finally {
            legacy.delete(name, version)
            app.providers.remove(profile.id)
        }
    }

    @Test fun onlyBoundNewTasksCanReadTheMainNoteAndTheyCannotReadTopicContents() = runBlocking<Unit> {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 15_000
            val profile = profile(server.localPort)
            val app = app(profile)
            val runtime = app.runtime
            val owner = runtime.notebooks.owner(profile)
            runtime.notebooks.save(owner, Memory.MAIN, "main-only-fixture", null)
            runtime.notebooks.save(owner, "private", "do-not-delegate", null)
            val old = runtime.taskAgent
            val initial = app.agents.settings.value
            assertTrue(app.agents.saveNotebook(initial, owner, enabled = true, shareMain = true))
            val shared = runtime.taskAgent
            assertNotEquals(old, shared)
            assertFalse(app.agents.saveNotebook(initial, owner, enabled = true, shareMain = false))
            val tasks = TaskRuntime(this, FileTaskStore(app.cacheDir.resolve("notes-${UUID.randomUUID()}.json")),
                policy = runtime::taskPolicy, backend = runtime::taskBackend)
            suspend fun run(key: String): AgentTask {
                val id = tasks.submit("parent", key, "check")
                val run = tasks.tasks.value.single { it.id == id }.runId
                return withTimeout(12_000) { requireNotNull(tasks.await(id, run)) }
            }
            try {
                val requests = async(Dispatchers.IO) { List(3) { server.ollamaReply(200, answer) } }
                assertEquals(AgentTaskStatus.COMPLETED, run(old).status)
                val bound = run(shared)
                assertEquals(AgentTaskStatus.COMPLETED, bound.status)
                assertEquals(AgentTaskStatus.COMPLETED, run("scheduled:$shared").status)
                val prompts = requests.await().map { it.prompt() }
                assertEquals(listOf(false, true, false), prompts.map { "main-only-fixture" in it })
                assertTrue(prompts.none { "do-not-delegate" in it })
                assertTrue(app.agents.saveNotebook(app.agents.settings.value, owner, true, false))
                assertTrue(runCatching { runtime.taskPolicy(bound) }.isFailure)
                assertTrue(app.agents.saveNotebook(app.agents.settings.value, owner, true, true))
                assertTrue(runCatching { runtime.taskPolicy(bound) }.isFailure)
                assertEquals("POLICY", run(shared).attempts.single().failure)
                app.providers.setApiKey(profile.id, UUID.randomUUID().toString())
                assertEquals("POLICY", run(old).attempts.single().failure)
                assertTrue(runCatching { runtime.notebooks.save(owner, "wrong", "stale", null) }.isFailure)
            } finally {
                runtime.clearTaskData(tasks.tasks.value)
                app.providers.remove(profile.id)
            }
        }
    }

    @Test fun switchingProfilesCredentialsAndCallingChildrenCannotCarryNotebookContext() = runBlocking<Unit> {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 15_000
            val a = profile(server.localPort)
            val b = profile(server.localPort)
            val app = app(a)
            val runtime = app.runtime
            val books = runtime.notebooks
            val owner = books.owner(a)
            assertEquals(owner, books.owner(a.copy(name = "changed", systemPrompt = "short")))
            assertNotEquals(owner, books.owner(a.copy(model = "other")))
            assertNotEquals(owner, books.owner(a.copy(baseUrl = "http://localhost:1")))
            books.save(owner, Memory.MAIN, "notebook-owner-A", null)
            app.providers.upsert(b)
            app.agents.update { it.copy(subAgents = listOf(SubAgentDef("child", "child", "Helper", "child role", providerId = b.id))) }
            val old = FileMemoryStore(app.filesDir.resolve("memory"))
            val name = "unassigned-${UUID.randomUUID()}.md"
            val version = old.write(name, "unassigned", null)
            try {
                val requests = async(Dispatchers.IO) {
                    val delegate = """{"message":{"role":"assistant","tool_calls":[{"id":"a","function":{"name":"delegate_task","arguments":{"agent_name":"child","task":"help"}}}]},"done":true}"""
                    listOf(server.ollamaReply(200, delegate)) + List(5) { server.ollamaReply(200, answer) }
                }
                suspend fun chat() = withTimeout(12_000) { runHeadless(runtime.backend(ToolApprover { false }), "check") }
                chat()
                app.providers.select(b.id)
                chat()
                app.providers.select(a.id)
                assertTrue(app.agents.saveNotebook(app.agents.settings.value, owner, false, false))
                chat()
                assertTrue(app.agents.saveNotebook(app.agents.settings.value, owner, true, false))
                app.providers.setApiKey(a.id, UUID.randomUUID().toString())
                chat()
                val prompts = requests.await().map { it.prompt() }
                assertEquals(listOf(true, false, true, false, false, false), prompts.map { "notebook-owner-A" in it })
                assertTrue(prompts.none { name in it })
            } finally {
                old.delete(name, version)
                app.providers.remove(a.id)
                app.providers.remove(b.id)
            }
        }
    }

    @Test fun revokingAccessDuringTheFirstRequestStopsAContinuationWithOldNotes() = runBlocking<Unit> {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 10_000
            val profile = profile(server.localPort)
            val app = app(profile)
            val books = app.runtime.notebooks
            val owner = books.owner(profile)
            books.save(owner, Memory.MAIN, "temporary fixture", null)
            try {
                val request = async(Dispatchers.IO) {
                    val call = """{"message":{"role":"assistant","tool_calls":[{"id":"calc","function":{"name":"calculate","arguments":{"expression":"4+5"}}}]},"done":true}"""
                    server.ollamaReply(200, call) {
                        app.agents.update { it.copy(memory = false) }
                    }
                }
                val result = runCatching {
                    withTimeout(5_000) { runHeadless(app.runtime.backend(ToolApprover { false }), "check") }
                }
                assertTrue("temporary fixture" in request.await().prompt())
                assertTrue(result.isFailure)
                server.soTimeout = 400
                assertTrue(runCatching { server.accept().close() }.exceptionOrNull() is java.net.SocketTimeoutException)
            } finally {
                app.providers.remove(profile.id)
            }
        }
    }

    @Test fun reviewSuggestionsConfirmRejectAndDeletedNotesStayForgotten() = runBlocking<Unit> {
        val profile = profile(1)
        val other = profile(2)
        val app = app(profile)
        val books = app.runtime.notebooks
        val owner = books.owner(profile)
        val now = System.currentTimeMillis()
        val addOk = MemoryCandidate(
            id = "accept-me",
            file = Memory.MAIN,
            action = MemoryAction.ADD,
            proposedText = "- Prefers concise replies",
            source = MemorySource("chat-1", "turn-1", excerpt = "Keep answers short", recordedAt = now),
        )
        val addNo = MemoryCandidate(
            id = "reject-me",
            file = Memory.MAIN,
            action = MemoryAction.ADD,
            proposedText = "- Dislikes reminders",
            source = MemorySource("chat-1", "turn-2", excerpt = "Stop reminding me", recordedAt = now),
        )
        app.providers.upsert(other)
        try {
            assertEquals(ProposalStatus.QUEUED, books.proposeCandidate(owner, addOk, now).status)
            assertEquals(ProposalStatus.QUEUED, books.proposeCandidate(owner, addNo, now).status)
            assertTrue(books.list(owner, false).isEmpty())

            ActivityScenario.launch(MainActivity::class.java).use {
                openNotes()
                tap("notes-suggestions")
                compose.waitUntilAtLeastOneExists(hasTestTag("candidate-accept-me"), 10_000)
                compose.onNodeWithTag("candidate-accept-me")
                    .assert(hasAnyDescendant(hasText("Keep answers short", substring = true)))
                tap("candidate-confirm-accept-me")
                compose.waitUntil(8_000) { runBlocking { books.reviewState(owner).pending.none { it.id == "accept-me" } } }
                tap("candidate-reject-reject-me")
                compose.waitUntil(8_000) { runBlocking { books.reviewState(owner).pending.isEmpty() } }

                assertEquals("- Prefers concise replies\n", books.read(owner, Memory.MAIN, false).content)
                val audit = books.reviewState(owner).audit
                assertEquals(listOf(MemoryDecision.ACCEPTED, MemoryDecision.REJECTED), audit.map { it.decision })

                // Re-proposing the rejected fact from a new turn is suppressed.
                val retryRejected = addNo.copy(
                    id = "reject-again",
                    source = addNo.source.copy(turnId = "turn-3"),
                )
                assertEquals(ProposalStatus.SUPPRESSED_REJECTED, books.proposeCandidate(owner, retryRejected, now + 10).status)

                // Delete MEMORY.md via UI -> must record forgotten tombstone and prevent resurrection.
                tap("notes-current")
                tap("note-MEMORY.md")
                tap("notes-delete")
                tap("notes-confirm-delete")
                compose.waitUntilAtLeastOneExists(hasTestTag("notes-new"), 10_000)
                assertTrue(books.list(owner, false).isEmpty())

                val retryForgotten = addOk.copy(
                    id = "accept-again",
                    source = addOk.source.copy(turnId = "turn-4"),
                )
                assertEquals(ProposalStatus.SUPPRESSED_FORGOTTEN, books.proposeCandidate(owner, retryForgotten, now + 20).status)
            }

            // Another profile never inherits pending candidates or audit entries.
            app.providers.select(other.id)
            val otherOwner = books.owner(other)
            assertTrue(books.reviewState(otherOwner).pending.isEmpty())
            assertTrue(books.reviewState(otherOwner).audit.isEmpty())
        } finally {
            app.providers.remove(profile.id)
            app.providers.remove(other.id)
        }
    }

    @Test fun budgetedExtractionChargesSpendLedgerDropsHallucinationsAndSkipsClaimedTurns() = runBlocking<Unit> {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 15_000
            val profile = profile(server.localPort)
            val app = app(profile)
            val runtime = app.runtime
            val owner = runtime.notebooks.owner(profile)
            val routeOwner = runtime.routeOwner(profile)
            val spend = TaskSpendSettings(
                owner = routeOwner,
                input = "2.00",
                output = "4.00",
                request = "0.001",
                task = "0.0015",
                account = "0.0015",
            )
            app.agents.update { it.copy(spending = mapOf(profile.id to spend)) }
            val conv = "conv-${UUID.randomUUID()}"
            val scope = HistoryScope(owner, conv)
            val turn1 = HistoryTurn(
                scope = scope,
                user = Message("u1", Role.USER, listOf(TextPart("pu1", "I prefer oat milk in coffee."))),
                assistant = Message("a1", Role.ASSISTANT, listOf(TextPart("pa1", "Noted."))),
            )
            val turn2 = HistoryTurn(
                scope = scope,
                user = Message("u2", Role.USER, listOf(TextPart("pu2", "I work in Berlin."))),
                assistant = Message("a2", Role.ASSISTANT, listOf(TextPart("pa2", "Got it."))),
            )
            try {
                val now = System.currentTimeMillis()
                assertTrue(runtime.canExtractMemory(profile, app.agents.settings.value))
                val extractionJson = """[{\"file\":\"MEMORY.md\",\"action\":\"ADD\",\"proposedText\":\"- Prefers oat milk\",\"excerpt\":\"prefer oat milk\"},{\"file\":\"MEMORY.md\",\"action\":\"ADD\",\"proposedText\":\"- Lives on Mars\",\"excerpt\":\"lives on Mars\"}]"""
                val reply = """{"message":{"role":"assistant","content":"$extractionJson"},"done":true,"prompt_eval_count":10,"eval_count":5}"""
                val reqAsync = async(Dispatchers.IO) { server.ollamaReply(200, reply) }
                val report = runtime.consolidateMemory(profile, owner, conv, listOf(turn1), now = now)
                val req = reqAsync.await()
                assertFalse("tools" in req)
                assertEquals(1, report.queued)
                assertEquals(1, report.droppedUngrounded)
                assertEquals(0, report.failedTurns)
                assertFalse(report.stoppedByBudget)
                assertTrue(runtime.notebooks.list(owner, false).isEmpty())

                // Real FileTaskSpend ledger recorded the exact metered extraction request.
                val charges = runtime.accountSpend(profile)
                assertEquals(1, charges.size)
                assertEquals("memory:$owner", charges.single().taskId)
                assertEquals(0, java.math.BigDecimal("0.000040").compareTo(charges.single().estimatedUsd))

                // Re-running skips the claimed turn and makes zero network requests.
                val repeat = runtime.consolidateMemory(profile, owner, conv, listOf(turn1), now = now + 10)
                assertEquals(1, repeat.skippedTurns)
                assertEquals(0, repeat.claimedTurns)

                // Exhausted budget stops BEFORE claiming turn2.
                val tiny = spend.copy(request = "0.001", task = "0.001", account = "0.001")
                app.agents.update { it.copy(spending = mapOf(profile.id to tiny)) }
                val blocked = runtime.consolidateMemory(profile, owner, conv, listOf(turn2), now = now + 20)
                assertTrue(blocked.stoppedByBudget)
                assertEquals(0, blocked.claimedTurns)
                assertFalse(runtime.notebooks.reviewState(owner).processedTurns.any { it.endsWith(":a2") })

                // Confirming the queued suggestion writes it into MEMORY.md.
                val state = runtime.notebooks.reviewState(owner)
                val cand = state.pending.single()
                runtime.notebooks.confirmCandidate(owner, cand.id, state.revision, now = now + 30)
                assertEquals("- Prefers oat milk\n", runtime.notebooks.read(owner, Memory.MAIN, false).content)
            } finally {
                app.providers.remove(profile.id)
            }
        }
    }
}
