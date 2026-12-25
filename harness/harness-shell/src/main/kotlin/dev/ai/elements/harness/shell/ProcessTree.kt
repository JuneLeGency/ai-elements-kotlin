package dev.ai.elements.harness.shell

import java.io.File

internal data class ProcIdentity(
    val pid: Int,
    val ppid: Int,
    val startTime: String,
    val state: Char = 'S',
) {
    val isLive: Boolean get() = state != 'Z' && state != 'X'
}

private const val SIGTERM = 15
private const val SIGKILL = 9

/**
 * Parse `/proc/<pid>/stat` for every readable process (on Android, `hidepid` restricts this to
 * our own UID). Handles spaces and parentheses in `comm` by slicing after the last `)`.
 */
internal fun parseProcStat(pid: Int, stat: String): ProcIdentity? {
    val close = stat.lastIndexOf(')')
    if (close < 0 || close + 2 >= stat.length) return null
    val fields = stat.substring(close + 1).trim().split(Regex("\\s+"))
    // After `(comm)`, index 0 is state, index 1 is ppid, and index 19 is starttime (proc(5) field 22).
    if (fields.size <= 19) return null
    val state = fields[0].firstOrNull() ?: return null
    val ppid = fields[1].toIntOrNull() ?: return null
    val startTime = fields[19]
    if (startTime.isEmpty()) return null
    return ProcIdentity(pid = pid, ppid = ppid, startTime = startTime, state = state)
}

internal fun readProcTable(procDir: File = File("/proc")): List<ProcIdentity> {
    val entries = procDir.listFiles() ?: return emptyList()
    val result = ArrayList<ProcIdentity>(entries.size)
    for (entry in entries) {
        val pid = entry.name.toIntOrNull() ?: continue
        val stat = runCatching { File(entry, "stat").readText() }.getOrNull() ?: continue
        parseProcStat(pid, stat)?.let(result::add)
    }
    return result
}

/**
 * Collect all recursive descendants of [rootPid] in leaves-first order (deepest grandchildren
 * before their parents), guarding against cycles, init/PID 1, and [selfPid].
 */
internal fun collectDescendants(
    rootPid: Int,
    table: List<ProcIdentity>,
    selfPid: Int = -1,
): List<ProcIdentity> = collectDescendantsFrom(listOf(rootPid), table, selfPid)

internal fun collectDescendantsFrom(
    roots: Collection<Int>,
    table: List<ProcIdentity>,
    selfPid: Int = -1,
): List<ProcIdentity> {
    val validRoots = roots.filter { it > 1 }
    if (validRoots.isEmpty()) return emptyList()
    val byParent = table.groupBy { it.ppid }
    val visited = HashSet<Int>(validRoots)
    val queue = ArrayDeque<Int>(validRoots)
    val ordered = mutableListOf<ProcIdentity>()
    while (queue.isNotEmpty()) {
        val parent = queue.removeFirst()
        for (child in byParent[parent].orEmpty()) {
            if (child.pid <= 1 || child.pid == selfPid || !visited.add(child.pid)) continue
            ordered += child
            queue.addLast(child.pid)
        }
    }
    ordered.reverse()
    return ordered
}

/** True only if [identity]'s PID still refers to the same start time and is neither zombie (`Z`) nor dead (`X`). */
internal fun isSameProcessAlive(identity: ProcIdentity, procDir: File = File("/proc")): Boolean {
    val stat = runCatching { File(procDir, "${identity.pid}/stat").readText() }.getOrNull() ?: return false
    val current = parseProcStat(identity.pid, stat) ?: return false
    return current.startTime == identity.startTime && current.isLive
}

private val androidSendSignal by lazy {
    runCatching {
        Class.forName("android.os.Process")
            .getMethod("sendSignal", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
    }.getOrNull()
}

private fun currentProcessPid(): Int = runCatching {
    Class.forName("android.os.Process").getMethod("myPid").invoke(null) as Int
}.getOrDefault(-1)

private fun signalPid(pid: Int, signal: Int) {
    val method = androidSendSignal
    if (method != null) {
        bestEffortCleanup { method.invoke(null, pid, signal) }
    } else {
        bestEffortCleanup {
            ProcessBuilder("/system/bin/kill", "-$signal", pid.toString()).start().waitFor()
        }
    }
}

/**
 * Terminate an Android process tree across arbitrary grandchild depth:
 * 1. Snapshot all recursive descendants (with `starttime` identity) before signaling.
 * 2. Send `SIGTERM` to descendants (leaves first) and the root process (`process.destroy()`),
 *    giving `proot --kill-on-exit` and server shutdown handlers up to ~350 ms to exit cleanly.
 * 3. Re-scan and send `SIGKILL` to any surviving original descendants (matching `starttime`)
 *    plus newly spawned children, then `destroyForcibly()` the root.
 */
internal fun terminateAndroidProcessTree(process: Process, rootPid: Int) {
    val selfPid = currentProcessPid()
    val initial = collectDescendants(rootPid, readProcTable(), selfPid)
    // Phase 1: graceful SIGTERM so proot --kill-on-exit and server handlers release sockets cleanly.
    for (entry in initial) {
        if (isSameProcessAlive(entry)) signalPid(entry.pid, SIGTERM)
    }
    if (process.isAlive) process.destroy()

    val deadline = System.nanoTime() + 350_000_000L
    while (System.nanoTime() < deadline) {
        if (!process.isAlive && initial.none { isSameProcessAlive(it) }) return
        try {
            process.waitFor(25, java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            break
        }
    }

    // Phase 2: force-kill any surviving original descendants (startTime-guarded) and late children,
    // including children spawned under an original descendant that already reparented away from rootPid.
    val freshTable = readProcTable()
    val freshByPid = freshTable.associateBy { it.pid }
    val roots = buildList {
        add(rootPid)
        for (entry in initial) {
            val current = freshByPid[entry.pid]
            if (current != null && current.startTime == entry.startTime && current.isLive) add(entry.pid)
        }
    }
    val late = collectDescendantsFrom(roots, freshTable, selfPid)
    val survivors = LinkedHashMap<Int, ProcIdentity>()
    for (entry in late) survivors[entry.pid] = entry
    for (entry in initial) survivors.putIfAbsent(entry.pid, entry)
    for (entry in survivors.values) {
        if (isSameProcessAlive(entry)) signalPid(entry.pid, SIGKILL)
    }
    if (process.isAlive) process.destroyForcibly()
}
