package dev.ai.elements.samples.backgroundwork

import android.os.Process
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.scheduler.WorkScheduler
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Two explicit instrumentation invocations, with the app process gone between them. */
class ColdStartProbe {
    @Test
    fun processRecovery() = runBlocking<Unit> {
        val phase = InstrumentationRegistry.getArguments().getString("probe")
        assumeTrue(phase == "enqueue" || phase == "verify")
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val scheduler = WorkScheduler(app)
        val probes = setOf("probe-bills", "probe-budget", "probe-deposits")
        val prefs = app.getSharedPreferences("cold-start-probe", 0)
        if (phase == "enqueue") {
            scheduler.clearHistory()
            assertTrue(prefs.edit().putInt("originalPid", Process.myPid()).commit())
            for (name in probes) {
                scheduler.once(name, Duration.ofSeconds(30)).result.get(10, TimeUnit.SECONDS)
            }
        } else {
            val runs = scheduler.history().filter { it.name in probes }
            assertEquals(probes, runs.map { it.name }.toSet())
            assertEquals(probes.size, runs.size)
            for (run in runs) {
                assertTrue(run.pid != prefs.getInt("originalPid", run.pid))
                assertTrue(run.processStartedAt > run.enqueuedAt)
                assertTrue(run.startedAt - run.enqueuedAt >= 30_000)
            }
        }
    }
}
