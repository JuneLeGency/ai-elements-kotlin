package dev.ai.elements.demo

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.harness.ModelBinding
import dev.ai.elements.harness.memory.FileMemoryLedgerStore
import dev.ai.elements.harness.memory.FileMemoryStore
import dev.ai.elements.harness.memory.Memory
import dev.ai.elements.harness.memory.MemoryAction
import dev.ai.elements.harness.memory.MemoryCandidate
import dev.ai.elements.harness.memory.MemoryDecision
import dev.ai.elements.harness.memory.MemoryReview
import dev.ai.elements.harness.memory.MemorySource
import dev.ai.elements.harness.memory.ProposalStatus
import java.io.IOException
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.TaskWakeups
import kotlinx.coroutines.flow.flowOf
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Invoke in two separate instrumentations with a force-stop between them on an isolated emulator. */
@RunWith(AndroidJUnit4::class)
class TaskProcessTest {
    @Test fun completedNoteSurvivesMissingFinalLedgerWrite() = runBlocking<Unit> {
        val phase = InstrumentationRegistry.getArguments().getString("processPhase")
        assumeTrue(phase == "prepare" || phase == "recover")
        val app = ApplicationProvider.getApplicationContext<DemoApplication>()
        val state = app.getSharedPreferences("memory-restart-test", Context.MODE_PRIVATE)
        val directory = app.filesDir.resolve("memory-restart-test")
        val notes = FileMemoryStore(directory)
        val file = directory.resolve(FileMemoryLedgerStore.FILENAME)
        val ledger = FileMemoryLedgerStore(file)
        val review = MemoryReview(notes, ledger)
        val item = MemoryCandidate("tea", Memory.MAIN, MemoryAction.ADD, proposedText = "Jasmine",
            source = MemorySource("chat", "one", excerpt = "Tea", recordedAt = 1))
        if (phase == "prepare") {
            ledger.clear()
            notes.read(Memory.MAIN, 128)?.let { notes.delete(it.name, it.version) }
            assertEquals(ProposalStatus.QUEUED, review.propose(item, 10).status)
            val rev = review.state().revision
            // Fail only the final ledger replacement. Leave the actual interrupted state on disk.
            val failure = runCatching {
                review.confirm(item.id, rev, 20) {
                    if ("\"version\":2" in file.readText()) check(directory.resolve(".${file.name}.tmp").mkdir())
                    true
                }
            }
            assertTrue(failure.exceptionOrNull() is IOException)
            assertEquals("Jasmine\n", notes.read(Memory.MAIN, 128)?.content)
            check(state.edit().putString("rev", rev).putInt("pid", android.os.Process.myPid()).commit())
        } else {
            assertNotEquals(state.getInt("pid", -1), android.os.Process.myPid())
            val rev = requireNotNull(state.getString("rev", null))
            val restored = review.state()
            assertTrue(restored.pending.isEmpty())
            assertEquals(MemoryDecision.ACCEPTED, restored.audit.single().decision)
            assertTrue(runCatching { review.confirm(item.id, rev, 30) { true } }.isFailure)
            val note = requireNotNull(notes.read(Memory.MAIN, 128))
            assertEquals("Jasmine\n", note.content)
            assertEquals(note.version, restored.audit.single().resultingVersion)
            assertFalse("Jasmine" in file.readText())
            notes.delete(note.name, note.version)
            ledger.clear()
            state.edit().clear().commit()
        }
    }

    @Test fun pendingDecisionAfterProcessLoss() {
        val phase = InstrumentationRegistry.getArguments().getString("processPhase")
        assumeTrue(phase == "prepare" || phase == "recover")
        val app = ApplicationProvider.getApplicationContext<DemoApplication>()
        val probe = app.getSharedPreferences("restart-test", Context.MODE_PRIVATE)
        val runtime = app.tasks
        runBlocking {
            withTimeout(60_000) {
                val state = app.filesDir.resolve("process-brief-test.json")
                val completed = AgentTask("brief", "owner", "run", "agent", "goal", 1,
                    AgentTaskStatus.COMPLETED, finishedAt = 2)
                val wake = TaskWakeups(state, { listOf(completed) }, { true }) { _, _ ->
                    check(phase == "prepare") { "Replayed a paid request after process loss" }
                    ModelBinding { _, _, _ -> ChatBackend { flowOf(ChatEvent.TextDelta("a", "done")) } }
                }
                if (phase == "prepare") {
                    wake.forget(completed.id)
                    assertTrue(wake.runNext(6000) { true })
                    resetDemoApp(ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK })
                    val owner = UUID.randomUUID().toString()
                    val id = runtime.submit(owner, app.runtime.localTaskAgent, "Copy a draft to my clipboard")
                    val pending = runtime.tasks.first { list ->
                        list.any { it.id == id && it.status == AgentTaskStatus.WAITING_APPROVAL }
                    }.single { it.id == id }
                    assertTrue(runtime.followUp(id, pending.runId, "What is 12 * 8?"))
                    check(probe.edit().putString("id", id).putString("run", pending.runId)
                        .putString("approval", pending.approvalId).putInt("pid", android.os.Process.myPid()).commit())
                } else {
                    assertNotEquals(probe.getInt("pid", -1), android.os.Process.myPid())
                    assertFalse(wake.runNext(7000) { true })
                    assertEquals("done", wake.reports().single().text)
                    wake.forget(completed.id)
                    val id = requireNotNull(probe.getString("id", null))
                    val run = requireNotNull(probe.getString("run", null))
                    val approval = requireNotNull(probe.getString("approval", null))
                    runtime.restore()
                    val saved = runtime.tasks.value.single { it.id == id }
                    assertEquals(AgentTaskStatus.INTERRUPTED, saved.status)
                    assertEquals(listOf("What is 12 * 8?"), saved.followUps)
                    assertFalse(runtime.decide(id, run, approval, ToolDecision(true)))
                    assertTrue(runtime.restart(id, run))
                    val next = runtime.tasks.first { list ->
                        list.any { it.id == id && it.status == AgentTaskStatus.WAITING_APPROVAL }
                    }.single { it.id == id }
                    assertNotEquals(run, next.runId)
                    assertFalse(runtime.decide(id, run, approval, ToolDecision(true)))
                    assertTrue(runtime.decide(id, next.runId, requireNotNull(next.approvalId), ToolDecision(false)))
                    val end = runtime.tasks.first { list -> list.any { it.id == id && !it.isActive } }.single { it.id == id }
                    assertEquals(AgentTaskStatus.COMPLETED, end.status)
                    assertTrue(end.messages.last().text.contains("96"))
                    assertEquals(3, end.attempts.size)
                    probe.edit().clear().commit()
                }
            }
        }
    }
}
