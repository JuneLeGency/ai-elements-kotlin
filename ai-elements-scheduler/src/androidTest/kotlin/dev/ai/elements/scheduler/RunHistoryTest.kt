package dev.ai.elements.scheduler

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class RunHistoryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val run = WorkRun("fixture", "periodic", WorkMode.PERIODIC, 1, 2, 1, 3, 0)

    @Before @After fun clear() = RunHistory.clear(context)

    @Test fun legacyAndInterruptedStartsCannotImplySuccess() {
        val fields = """"name":"fixture","id":"periodic","mode":"PERIODIC","enqueued":1,"started":2,"processStart":1,"pid":3,"attempt":0"""
        val file = File(context.noBackupFilesDir, "ai-elements-work-starts.json")
        file.writeText("""[{$fields},{$fields,"execution":"interrupted","outcome":"SUCCEEDED"}]""")
        val records = RunHistory.read(context)
        assertEquals(listOf(null, "interrupted"), records.map { it.executionId })
        assertTrue(records.all { it.run == run && it.outcome == WorkOutcome.UNKNOWN && it.finishedAt == null })
        RunHistory.start(context, run, "new")
        RunHistory.finish(context, "new", WorkOutcome.SUCCEEDED, 9, 7)
        assertEquals(3, RunHistory.read(context).size)
        assertEquals(WorkOutcome.UNKNOWN, RunHistory.read(context).last().outcome)
    }

    @Test fun lateCompletionCannotReviveClearedOrEvictedStarts() {
        repeat(101) { RunHistory.start(context, run, it.toString()) }
        RunHistory.finish(context, "0", WorkOutcome.SUCCEEDED, 9, 7)
        val records = RunHistory.read(context)
        assertEquals(100, records.size)
        assertEquals("100", records.first().executionId)
        assertTrue(records.all { it.outcome == WorkOutcome.RUNNING })
        RunHistory.clear(context)
        RunHistory.finish(context, "100", WorkOutcome.SUCCEEDED, 9, 7)
        assertTrue(RunHistory.read(context).isEmpty())
    }
}
