package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.Role
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Single-owner task snapshots in an app-private file. Supply a distinct file for each account.
 * A missing file starts empty. An unreadable snapshot fails closed so recovery never overwrites
 * an unknown queue. File writes combine an in-process mutex with an advisory [java.nio.channels.FileLock]
 * on a sidecar `.lock` file; keep one active [TaskRuntime] owner per queue for read-modify-write
 * consistency. The host controls retention and backup of transcripts and tool output.
 */
class FileTaskStore(private val file: File) : TaskStore {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(AgentTask.serializer())

    override suspend fun load(): List<AgentTask> = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext emptyList()
        json.decodeFromString(serializer, file.readText()).also(::validate)
    }

    override suspend fun save(tasks: List<AgentTask>) = withContext(Dispatchers.IO) {
        validate(tasks)
        file.replaceSnapshot(json.encodeToString(serializer, tasks))
    }

    /** Reject ambiguous ownership and unstartable work before replacing a healthy snapshot. */
    private fun validate(tasks: List<AgentTask>) {
        val ids = mutableSetOf<String>()
        for (task in tasks) {
            require(ids.add(task.id) && task.id.isNotBlank() && task.runId.isNotBlank() &&
                task.conversationId.isNotBlank() && task.agent.isNotBlank() && task.goal.isNotBlank()
            ) { "Invalid task identity in snapshot" }
            require(task.historyStart in 0..task.messages.lastIndex.coerceAtLeast(0)) { "Invalid task history boundary" }
            if (task.attempts.isNotEmpty()) {
                val last = task.attempts.last()
                require(last.runId == task.runId && last.status == task.status &&
                    task.attempts.distinctBy { it.runId }.size == task.attempts.size &&
                    task.attempts.all { it.runId.isNotBlank() && it.tokens >= 0 && it.toolCalls >= 0 }
                ) { "Invalid execution history in snapshot" }
            }
            if (task.status == AgentTaskStatus.QUEUED) {
                val last = task.messages.lastOrNull()
                require(last?.role == Role.USER || !last?.metadata.isNullOrEmpty()) { "Missing queued task prompt or remote checkpoint" }
            }
        }
    }
}

private val snapshotLocks = Array(64) { Any() }

/** Called on the IO dispatcher by local task stores; guards both in-process and cross-process writes. */
internal fun File.replaceSnapshot(content: String) {
    val canonical = canonicalFile
    val directory = requireNotNull(canonical.parentFile)
    if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) throw IOException("Cannot create task directory")
    val lockFile = directory.resolve(".${canonical.name}.lock")
    val stripe = snapshotLocks[canonical.path.hashCode().and(Int.MAX_VALUE) % snapshotLocks.size]
    synchronized(stripe) {
        RandomAccessFile(lockFile, "rw").use { raf ->
            val fileLock = raf.channel.lock()
            try {
                val pending = File.createTempFile("tasks-", ".tmp", directory)
                try {
                    FileOutputStream(pending).use { stream ->
                        stream.write(content.toByteArray())
                        stream.fd.sync()
                    }
                    if (!pending.renameTo(canonical)) throw IOException("Cannot replace task snapshot")
                } finally {
                    pending.delete()
                }
            } finally {
                fileLock.release()
            }
        }
    }
}
