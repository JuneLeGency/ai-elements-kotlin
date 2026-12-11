package dev.ai.elements.harness.planning

import java.io.File
import java.io.FileOutputStream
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
 * inside one process share the read-modify-write lock. Use a separate directory per account.
 */
class TaskPlanStore(directory: File, taskId: String, private val runId: String) : PlanStore {
    init {
        require(taskId.isNotBlank() && runId.isNotBlank())
    }

    private val key = MessageDigest.getInstance("SHA-256").digest(taskId.toByteArray()).joinToString("") { "%02x".format(it) }
    private val file = directory.resolve("$key.json")
    private val lock = locks[key.hashCode().and(Int.MAX_VALUE) % locks.size]

    override suspend fun get(): List<PlanItem> = withContext(Dispatchers.IO) { read().map { it.item } }

    override suspend fun set(items: List<PlanItem>) {
        change { items to "" }
    }

    /** Last run that changed this step, or null when the step is absent. */
    suspend fun executionFor(stepId: String): String? = withContext(Dispatchers.IO) {
        read().firstOrNull { it.item.id == stepId }?.runId
    }

    /** Remove a finished task's plan as part of the host's history retention policy. */
    suspend fun clear() = lock.withLock {
        withContext(Dispatchers.IO) {
            check(!file.exists() || file.delete()) { "Cannot delete task plan" }
        }
    }

    internal suspend fun change(
        block: (List<PlanItem>) -> Pair<List<PlanItem>?, String>,
    ): Pair<List<PlanItem>?, String> = lock.withLock {
        withContext(Dispatchers.IO) {
            val previous = read()
            val items = previous.map { it.item }
            val result = block(items)
            val next = result.first
            if (next != null && next != items) {
                require(next.distinctBy { it.id }.size == next.size && next.none { it.id.isBlank() }) { "Invalid plan step IDs" }
                val byId = previous.associateBy { it.item.id }
                write(next.map { item -> byId[item.id]?.takeIf { it.item == item } ?: Step(item, runId) })
            }
            result
        }
    }

    private data class Step(val item: PlanItem, val runId: String)

    private fun read(): List<Step> {
        if (!file.exists()) return emptyList()
        return Json.parseToJsonElement(file.readText()).jsonArray.map { entry ->
            val record = entry.jsonObject
            fun text(name: String) = record.getValue(name).jsonPrimitive.content
            Step(PlanItem(text("id"), text("content"), TaskStatus.parse(text("status")), text("activeForm")), text("runId"))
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
