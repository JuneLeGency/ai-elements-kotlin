package dev.ai.elements.harness.planning

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * A private, task-scoped plan. Reopen the same task on each follow-up with its new run ID.
 * [executionFor] traces each step to the last run that changed it. Multiple [Planning] instances
 * share the read-modify-write lock (in-process mutex plus advisory `.lock` file lock across
 * processes on the same filesystem). Use a separate directory per account.
 */
class TaskPlanStore(private val directory: File, private val taskId: String, private val runId: String) : PlanStore {
    internal fun forExecution(owner: String) = TaskPlanStore(directory, taskId, owner)

    init {
        require(taskId.isNotBlank() && runId.isNotBlank())
    }

    private val key = MessageDigest.getInstance("SHA-256").digest(taskId.toByteArray()).joinToString("") { "%02x".format(it) }
    private val file = directory.resolve("$key.json")
    private val lockFile = directory.resolve(".$key.lock")
    private val lock = locks[key.hashCode().and(Int.MAX_VALUE) % locks.size]

    private inline fun <T> withFileLock(block: () -> T): T {
        val dir = requireNotNull(lockFile.absoluteFile.parentFile)
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw java.io.IOException("Cannot create plan directory")
        return RandomAccessFile(lockFile, "rw").use { raf ->
            val fileLock = raf.channel.lock()
            try {
                block()
            } finally {
                fileLock.release()
            }
        }
    }

    override suspend fun get(): List<PlanItem> = withContext(Dispatchers.IO) { read().map { it.item } }

    override suspend fun set(items: List<PlanItem>) {
        change { items to "" }
    }

    /** Last run that changed this step, or null when the step is absent. */
    suspend fun executionFor(stepId: String): String? = withContext(Dispatchers.IO) {
        read().firstOrNull { it.item.id == stepId }?.runId
    }

    /**
     * Change only [expected] if its complete contents and last writer still match.
     * Repeating the same result from the same run succeeds without writing. Returns
     * false on a stale callback, missing step or invalid no-op. The caller owns allowed
     * transitions and must use a distinct run ID for each execution.
     * Serialized across handles in one process, without locking unrelated task steps
     * during model or tool work.
     */
    suspend fun commitStatus(
        expected: PlanItem,
        expectedRunId: String,
        status: TaskStatus,
    ): Boolean = lock.withLock {
        require(expectedRunId.isNotBlank() && expected.id.isNotBlank())
        withContext(Dispatchers.IO) {
            withFileLock {
                val steps = read()
                val current = steps.singleOrNull { it.item.id == expected.id } ?: return@withFileLock false
                if (expected.status == status) return@withFileLock false
                val target = Step(expected.copy(status = status), runId)
                if (current == target) return@withFileLock true
                if (current.parents != null) return@withFileLock false
                if (current.item != expected || current.runId != expectedRunId) return@withFileLock false
                write(steps.map { if (it === current) target else it })
                true
            }
        }
    }

    /** Remove a finished task's plan as part of the host's history retention policy. */
    suspend fun clear() = lock.withLock {
        withContext(Dispatchers.IO) {
            withFileLock {
                check(!file.exists() || file.delete()) { "Cannot delete task plan" }
            }
        }
    }

    internal suspend fun change(
        block: (List<PlanItem>) -> Pair<List<PlanItem>?, String>,
    ): Pair<List<PlanItem>?, String> = lock.withLock {
        withContext(Dispatchers.IO) {
            withFileLock {
                val previous = read()
                val items = previous.map { it.item }
                val result = block(items)
                val next = result.first
                if (next != null && next != items) {
                    check(previous.none { it.parents != null }) { "Use the approved workflow to change this plan" }
                    require(next.distinctBy { it.id }.size == next.size && next.none { it.id.isBlank() }) { "Invalid plan step IDs" }
                    val byId = previous.associateBy { it.item.id }
                    write(next.map { item -> byId[item.id]?.takeIf { it.item == item } ?: Step(item, runId) })
                }
                result
            }
        }
    }

    internal data class Step(
        val item: PlanItem, val runId: String,
        val inputs: Map<String, String>? = null,
        val evidence: String? = null,
        val stamp: String? = null,
        val priorOwners: List<String> = emptyList(),
        val transferId: String? = null,
        val parents: Set<String>? = null,
    ) {
        init {
            require(priorOwners.none { it.isBlank() || it == runId } && priorOwners.distinct().size == priorOwners.size)
            require(priorOwners.isEmpty() || inputs != null || item.status == TaskStatus.PENDING)
            require(transferId == null || (transferId.isNotBlank() && priorOwners.isNotEmpty()))
            require((evidence == null) == (stamp == null))
            if (inputs != null) {
                require(inputs.all { it.key.isNotBlank() && it.value.isNotBlank() })
                require(item.status == if (stamp == null) TaskStatus.IN_PROGRESS else TaskStatus.COMPLETED)
            }
            if (stamp != null) require(inputs != null && stamp.isNotBlank() && !evidence.isNullOrBlank())
        }
    }

    /** Read and optionally replace a single step under the same lock as ordinary plan edits. */
    internal suspend fun <T> evaluate(block: (List<Step>, String) -> Pair<Step?, T>): T = lock.withLock {
        withContext(Dispatchers.IO) {
            withFileLock {
                val original = read()
                val (replacement, result) = block(original, runId)
                if (replacement != null) write(original.map { if (it.item.id == replacement.item.id) replacement else it })
                result
            }
        }
    }

    /** Atomically inspect and optionally replace the entire step list under the same plan lock. */
    internal suspend fun <T> replaceAll(block: (List<Step>, String) -> Pair<List<Step>?, T>): T = lock.withLock {
        withContext(Dispatchers.IO) {
            withFileLock {
                val original = read()
                val (replacement, result) = block(original, runId)
                if (replacement != null) write(replacement)
                result
            }
        }
    }

    private fun read(): List<Step> {
        if (Files.notExists(file.toPath())) return emptyList()
        return Json.parseToJsonElement(file.readText()).jsonArray.map { entry ->
            val record = entry.jsonObject
            fun text(name: String) = record.getValue(name).jsonPrimitive.also { require(it.isString) }.content
            val inputs = record["inputs"]?.jsonObject?.mapValues { (_, value) ->
                value.jsonPrimitive.also { require(it.isString) }.content
            }
            Step(PlanItem(text("id"), text("content"), TaskStatus.parse(text("status")), text("activeForm")),
                text("runId"), inputs, record["evidence"]?.let { text("evidence") }, record["stamp"]?.let { text("stamp") },
                record["priorOwners"]?.jsonArray?.map { it.jsonPrimitive.also { value -> require(value.isString) }.content }
                    .orEmpty(),
                record["transferId"]?.let { text("transferId") },
                record["parents"]?.jsonArray?.map { it.jsonPrimitive.also { p -> require(p.isString) }.content }?.toSet(),
            )
        }.also { steps ->
            require(steps.all { it.item.id.isNotBlank() && it.runId.isNotBlank() } &&
                steps.distinctBy { it.item.id }.size == steps.size) { "Invalid stored plan steps" }
        }
    }

    private fun write(steps: List<Step>) {
        val data = JsonArray(steps.map { step ->
            buildJsonObject {
                put("id", step.item.id)
                put("content", step.item.content)
                put("status", step.item.status.wire)
                put("activeForm", step.item.activeForm)
                put("runId", step.runId)
                if (step.priorOwners.isNotEmpty()) {
                    put("priorOwners", JsonArray(step.priorOwners.map { kotlinx.serialization.json.JsonPrimitive(it) }))
                }
                step.parents?.let { ids ->
                    put("parents", JsonArray(ids.map { kotlinx.serialization.json.JsonPrimitive(it) }))
                }
                step.transferId?.let { put("transferId", it) }
                step.inputs?.let { inputs ->
                    put("inputs", buildJsonObject { inputs.forEach { (id, stamp) -> put(id, stamp) } })
                }
                step.evidence?.let { put("evidence", it) }
                step.stamp?.let { put("stamp", it) }
            }
        })
        val directory = requireNotNull(file.parentFile)
        directory.mkdirs()
        val temp = File.createTempFile("plan-", ".tmp", directory)
        try {
            FileOutputStream(temp).use { output ->
                output.write(data.toString().toByteArray())
                output.fd.sync()
            }
            check(temp.renameTo(file)) { "Cannot replace task plan" }
        } finally {
            temp.delete()
        }
    }

    private companion object {
        val locks = Array(64) { Mutex() }
    }
}
