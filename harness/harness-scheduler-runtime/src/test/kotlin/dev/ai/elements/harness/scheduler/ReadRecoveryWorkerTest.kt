package dev.ai.elements.harness.scheduler

import dev.ai.elements.harness.runtime.ReadRecoveryResult
import org.junit.Assert.*
import org.junit.Test

class ReadRecoveryWorkerTest {
    @Test fun onlyOfflineCanAskTheSchedulerForAnotherWake() {
        for (outcome in ReadRecoveryResult.entries) {
            val attempts = (0..3).map { wakeDecision(outcome, it) }
            when (outcome) {
                ReadRecoveryResult.WAIT_FOR_NETWORK ->
                    assertEquals(listOf(WakeDecision.WAIT, WakeDecision.WAIT, WakeDecision.STOP, WakeDecision.STOP), attempts)
                ReadRecoveryResult.COMPLETED, ReadRecoveryResult.STALE -> assertTrue(attempts.all { it == WakeDecision.DONE })
                else -> assertTrue(attempts.all { it == WakeDecision.STOP })
            }
        }
    }

    @Test fun workNamesSeparateRunsAndCannotCollideOnDelimiters() {
        assertEquals(ReadRecoveryWorker.workName("a", "b"), ReadRecoveryWorker.workName("a", "b"))
        assertNotEquals(ReadRecoveryWorker.workName("a", "b"), ReadRecoveryWorker.workName("a", "c"))
        assertNotEquals(ReadRecoveryWorker.workName("a:b", "c"), ReadRecoveryWorker.workName("a", "b:c"))
        for (invalid in listOf("", " ", "x".repeat(257))) {
            assertThrows(IllegalArgumentException::class.java) { ReadRecoveryWorker.workName(invalid, "b") }
            assertThrows(IllegalArgumentException::class.java) { ReadRecoveryWorker.workName("a", invalid) }
        }
    }
}
