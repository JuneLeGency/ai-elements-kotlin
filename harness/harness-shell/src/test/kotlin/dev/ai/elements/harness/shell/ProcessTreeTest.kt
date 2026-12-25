package dev.ai.elements.harness.shell

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProcessTreeTest {
    @get:Rule val temp = TemporaryFolder()

    private fun fakeStat(pid: Int, comm: String, ppid: Int, startTime: String): String {
        // After `(comm)`, fields start at proc(5) field 3 (state) -> field 4 is ppid, field 22 is starttime.
        val tail = MutableList(20) { "0" }
        tail[0] = "S"
        tail[1] = ppid.toString()
        tail[19] = startTime
        return "$pid ($comm) ${tail.joinToString(" ")}"
    }

    @Test fun parsesCommWithSpacesAndParentheses() {
        val parsed = parseProcStat(42, fakeStat(42, "python3 (http svc)", 10, "987654"))
        assertNotNull(parsed)
        assertEquals(ProcIdentity(42, 10, "987654"), parsed)
    }

    @Test fun collectsNestedDescendantsLeavesFirstAndIgnoresCyclesAndSelf() {
        val table = listOf(
            ProcIdentity(100, 1, "1"),      // proot
            ProcIdentity(101, 100, "2"),    // /bin/sh
            ProcIdentity(102, 101, "3"),    // python3
            ProcIdentity(103, 102, "4"),    // worker
            ProcIdentity(104, 100, "5"),    // selfPid (should be excluded)
            ProcIdentity(105, 105, "6"),    // self cycle
            ProcIdentity(200, 1, "7"),      // unrelated process
        )
        val result = collectDescendants(rootPid = 100, table = table, selfPid = 104)
        assertEquals(listOf(103, 102, 101), result.map { it.pid })
    }

    @Test fun readsProcDirAndChecksStartTimeAgainstPidReuse() {
        val proc = temp.newFolder("proc")
        File(proc, "300").apply { mkdirs(); File(this, "stat").writeText(fakeStat(300, "proot", 1, "100")) }
        File(proc, "301").apply { mkdirs(); File(this, "stat").writeText(fakeStat(301, "sh", 300, "101")) }
        File(proc, "302").apply { mkdirs(); File(this, "stat").writeText(fakeStat(302, "python3", 301, "102")) }
        File(proc, "not-a-pid").apply { mkdirs() }

        val table = readProcTable(proc)
        val tree = collectDescendants(300, table)
        assertEquals(listOf(302, 301), tree.map { it.pid })
        assertTrue(isSameProcessAlive(tree.first(), proc))

        // Zombie entries with the same start time count as exited so shutdown does not stall or signal them.
        File(proc, "302/stat").writeText("302 (python3) Z 301 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 102")
        assertFalse(isSameProcessAlive(tree.first(), proc))

        // Simulate OS PID reuse with a different start time.
        File(proc, "302/stat").writeText(fakeStat(302, "unrelated", 1, "999"))
        assertFalse(isSameProcessAlive(tree.first(), proc))
    }

    @Test fun collectsLateChildrenUnderReparentedSurvivors() {
        val table = listOf(
            ProcIdentity(201, 1, "11", 'S'),   // original child reparented to PID 1
            ProcIdentity(202, 201, "12", 'S'), // child spawned under the reparented survivor
            ProcIdentity(300, 1, "99", 'S'),   // unrelated process
        )
        val late = collectDescendantsFrom(roots = listOf(200, 201), table = table)
        assertEquals(listOf(202), late.map { it.pid })
    }
}
