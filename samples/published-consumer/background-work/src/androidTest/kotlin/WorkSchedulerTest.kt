package dev.ai.elements.samples.backgroundwork

import android.os.Process
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.Operation
import androidx.work.WorkInfo
import dev.ai.elements.scheduler.BackgroundAccess
import dev.ai.elements.scheduler.WorkMode
import dev.ai.elements.scheduler.WorkScheduler
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exercise only the public API of the Maven consumer against a real WorkManager. */
class WorkSchedulerTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val scheduler = WorkScheduler(app)

    private fun Operation.waitForCommit() {
        result.get(15, TimeUnit.SECONDS)
    }

    @After
    fun cleanUp() = runBlocking {
        scheduler.cancelAll().waitForCommit()
        scheduler.clearHistory()
    }

    @Test
    fun oneTimeAndExpeditedDispatchToApplication() = runBlocking<Unit> {
        scheduler.clearHistory()
        scheduler.once("test-once").waitForCommit()
        scheduler.expedited("test-urgent").waitForCommit()
        for (name in listOf("test-once", "test-urgent")) {
            withTimeout(60_000) {
                scheduler.observe(name, false).first { items -> items.any { it.state == WorkInfo.State.SUCCEEDED } }
            }
        }
        val history = WorkScheduler(app).history()
        assertEquals(setOf(WorkMode.ONCE, WorkMode.EXPEDITED), history.map { it.mode }.toSet())
        assertEquals(2, history.size)
        for (run in history) {
            assertTrue(run.enqueuedAt <= run.startedAt)
            assertTrue(run.processStartedAt <= run.startedAt)
            assertEquals(Process.myPid(), run.pid)
            assertEquals(0, run.attempt)
        }
        assertTrue(BackgroundAccess.read(app).manufacturer.isNotBlank())
        scheduler.clearHistory()
        assertTrue(scheduler.history().isEmpty())
    }

    @Test
    fun periodicRegistrationKeepsIdentityAndCancellationIsScoped() = runBlocking<Unit> {
        val interval = Duration.ofMinutes(15)
        val delay = Duration.ofHours(1)
        scheduler.periodic("same", interval, delay).waitForCommit()
        val id = scheduler.observe("same", true).first().single().id
        scheduler.periodic("same", interval, delay).waitForCommit()
        assertEquals(id, scheduler.observe("same", true).first().single().id)
        scheduler.once("same", delay).waitForCommit()
        scheduler.cancel("same", true).waitForCommit()
        assertTrue(scheduler.observe("same", true).first().all { it.state.isFinished })
        assertTrue(scheduler.observe("same", false).first().any { !it.state.isFinished })
        scheduler.cancelAll().waitForCommit()
        assertTrue(scheduler.work.first().all { it.state.isFinished })
    }

    @Test
    fun invalidRequestsFailBeforeEnqueue() {
        assertTrue(runCatching { scheduler.once(" ") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { scheduler.once("bad", Duration.ofSeconds(-1)) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { scheduler.periodic("bad", Duration.ofMinutes(14)) }.exceptionOrNull() is IllegalArgumentException)
    }
}
