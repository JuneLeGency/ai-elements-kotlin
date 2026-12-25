package dev.ai.elements.samples.sites

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.scheduler.EventSignal
import dev.ai.elements.harness.scheduler.EventTriageRule
import dev.ai.elements.harness.scheduler.ExecutionWindow
import dev.ai.elements.harness.scheduler.MissedWindowPolicy
import dev.ai.elements.harness.scheduler.ScheduledRoute
import dev.ai.elements.harness.scheduler.ScheduledTask
import dev.ai.elements.harness.scheduler.WindowAction
import dev.ai.elements.harness.scheduler.evaluateEventTriage
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SiteBoundaryTest {
    @get:Rule val dir = TemporaryFolder()
    private val a = Site("A-private", "A-inbox", "A-ref")
    private val b = Site("B-private", "B-inbox", "B-ref")
    private val registry = Registry(6).apply { add(a); add(b) }

    @Test fun changingPagesDoesNotRetargetRunningWork() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val host = SiteHost(this, dir.root, registry, afterRead = {
            if (it === a) { started.complete(Unit); release.await() }
        })
        val old = async { host.scheduled(a.ticket, "same") }
        withTimeout(5000) { started.await() }
        host.scheduled(b.ticket, "same")
        release.complete(Unit)
        old.await()
        assertEquals(listOf("B-inbox", "A-inbox"), registry.notices)
        for (site in listOf(a, b)) {
            val task = host.runtime.tasks.value.single { it.agent == site.ticket }
            val other = if (site === a) b else a
            assertTrue(site.source in task.messages.toString())
            assertFalse(other.source in task.messages.toString())
        }
    }

    @Test fun aRevokedReadDoesNotReachTaskStorageOrNotification() = runBlocking<Unit> {
        val host = SiteHost(this, dir.root, registry, afterRead = { registry.remove(it.ticket) })
        assertTrue(runCatching { host.scheduled(a.ticket, "same") }.isFailure)
        val end = FileTaskStore(dir.root.resolve("tasks.json")).load().single()
        assertEquals(AgentTaskStatus.FAILED, end.status)
        assertFalse("result-A-private" in end.messages.toString())
        assertTrue(registry.notices.isEmpty())
        assertEquals(listOf("A-ref"), registry.requests)
    }

    @Test fun occurrenceDedupSurvivesReopeningAndRemoval() = runBlocking<Unit> {
        val first = SiteHost(this, dir.root, registry)
        first.scheduled(a.ticket, "08:00")
        first.scheduled(b.ticket, "08:00")
        assertEquals(4, registry.requests.size)
        val reopened = registry.reopen()
        val restored = SiteHost(this, dir.root, reopened)
        restored.runtime.restore()
        restored.scheduled(a.ticket, "08:00")
        val retargeted = ScheduledRoute(restored.runtime, a.ticket, b.ticket)
        val work = ScheduledTask("other", "Inspection", "inspect", "2026-12-01T08:00:00Z")
        assertTrue(runCatching { retargeted.execute(work, "08:00") { true } }.isFailure)
        assertTrue(reopened.requests.isEmpty())
        assertTrue(reopened.notices.isEmpty())
        reopened.remove(a.ticket)
        assertTrue(runCatching { reopened.add(a) }.isFailure)
        assertTrue(runCatching { restored.scheduled(a.ticket, "08:00") }.isFailure)
        restored.scheduled(b.ticket, "09:00")
        assertEquals(listOf("B-inbox"), reopened.notices)
        assertTrue(runCatching { restored.scheduled(b.ticket, "10:00") }.isFailure)
        assertEquals(listOf("B-ref", "B-ref"), reopened.requests)
    }

    @Test fun revokedContextCannotBecomeInstructionsOrChargeTheBudget() = runBlocking<Unit> {
        val host = SiteHost(this, dir.root, registry, afterContext = { registry.remove(it.ticket) })
        assertTrue(runCatching { host.scheduled(a.ticket, "same") }.isFailure)
        val task = host.runtime.tasks.value.single()
        assertEquals("TOOL_NOT_ALLOWED", task.attempts.single().failure)
        assertTrue(host.modelInputs.isEmpty())
        assertTrue(registry.requests.isEmpty())
        assertTrue(registry.notices.isEmpty())
        val renewed = Site("A-new", "A-new-inbox", "A-new-ref")
        registry.add(renewed)
        val next = SiteHost(this, dir.root, registry)
        next.runtime.restore()
        assertTrue(runCatching { next.scheduled(a.ticket, "same") }.isFailure)
        next.scheduled(renewed.ticket, "same")
        assertEquals(listOf("A-new-inbox"), registry.notices)
        assertTrue(next.modelInputs.all { "A-new" in it })
    }

    @Test fun orphanedQueuedWorkIsRetainedButNeverAdmitted() = runBlocking<Unit> {
        val orphan = UUID.randomUUID().toString()
        val file = File(dir.root, "tasks.json")
        val seed = SiteHost(this, dir.newFolder("seed"), registry)
        seed.scheduled(a.ticket, "time")
        val old = seed.runtime.tasks.value.single()
        val queued = old.copy(agent = orphan, conversationId = orphan, status = AgentTaskStatus.QUEUED,
            attempts = emptyList(), messages = old.messages.take(1), finishedAt = null)
        FileTaskStore(file).save(listOf(queued))
        val host = SiteHost(this, dir.root, registry)
        host.runtime.restore()
        assertEquals("POLICY", host.runtime.tasks.value.single().attempts.last().failure)
        assertTrue(host.modelInputs.isEmpty())
        assertFalse(registry.requests.contains("B-ref"))
    }

    @Test fun executionWindowAndEventTriageWorkThroughPublishedCoordinates() {
        val zone = ZoneId.of("UTC")
        val scheduled = ZonedDateTime.parse("2026-12-25T09:00:00Z").toInstant().toEpochMilli()
        val lateOpen = ZonedDateTime.parse("2026-12-25T11:30:00Z").toInstant().toEpochMilli()
        val window = ExecutionWindow(9, 18, maxLatenessMillis = 3_600_000L, missedPolicy = MissedWindowPolicy.RUN_ONCE_COALESCE)
        val decision = window.evaluate(scheduled, lateOpen, zone, "site-check")
        assertEquals(WindowAction.RUN_NOW, decision.action)
        assertEquals("site-check:coalesced", decision.occurrenceId)

        val rule = EventTriageRule("site-rule", sources = setOf("site"), categories = setOf("status"), minIntervalMillis = 60_000L)
        val signal = EventSignal("site", "status", 1L, "fp-1", observedAtMs = 200_000L)
        assertTrue(evaluateEventTriage(rule, signal, emptyList()))
        assertFalse(evaluateEventTriage(rule, signal, listOf(180_000L)))
    }
}
