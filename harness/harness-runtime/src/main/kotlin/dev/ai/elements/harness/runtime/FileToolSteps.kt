package dev.ai.elements.harness.runtime

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.withDeliveryCheck
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.provider.ToolStepPolicy
import dev.ai.elements.core.provider.ToolStepSnapshot
import dev.ai.elements.harness.ModelBinding
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Optional local tool scheduling and step recovery. Use a dedicated app-private directory per
 * account and a single owning [TaskRuntime]. The files can contain sensitive model and tool
 * content. Protect them like transcripts and call [clear] when forgetting a task.
 */
class FileToolSteps(private val directory: File, private val accountId: String) {
    init { require(accountId.isNotBlank()) }

    /**
     * Bind a direct model inside the assigned task. Only tools also in [TaskPolicy.readOnlyTools]
     * may overlap. Choose independent, deterministic text reads and use [selectedCapabilities].
     * [stillAuthorized] must recheck the original account, service and tool permissions.
     * An explicit [TaskRuntime.restart] can continue a matching, fully settled read prefix.
     * A mismatch or storage failure stops the run. Never use for hosted tools or remote agents.
     */
    fun bind(
        task: AgentTask,
        model: ModelBinding,
        readTools: Set<String>,
        parallelism: Int = 2,
        stillAuthorized: () -> Boolean,
    ): ModelBinding = bindInternal(task, model, readTools, parallelism, null, stillAuthorized)

    /**
     * Like [bind], with one optional additional billed inference while a single read is
     * still pending. Only another independent read can start. The model sees both actual
     * results before answering. A restored step cannot initiate another overlap.
     */
    fun bindBackground(
        task: AgentTask,
        model: ModelBinding,
        readTools: Set<String>,
        parallelism: Int = 2,
        afterMillis: Long = 1_000,
        stillAuthorized: () -> Boolean,
    ): ModelBinding {
        require(parallelism >= 2 && afterMillis > 0)
        return bindInternal(task, model, readTools, parallelism, afterMillis, stillAuthorized)
    }

    private fun bindInternal(
        task: AgentTask, model: ModelBinding, readTools: Set<String>, parallelism: Int,
        afterMillis: Long?, stillAuthorized: () -> Boolean,
    ): ModelBinding {
        val names = readTools.toSet()
        require(parallelism > 0 && names.isNotEmpty() && names.none { it.isBlank() })
        fun authorize() {
            val valid = try {
                stillAuthorized()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!valid) throw RunLimit(RunFailure.POLICY, "Tool step authorization changed.")
        }
        return ModelBinding { tools, instructions, approver ->
            val guarded = tools.map { tool ->
                object : AgentTool by tool {
                    override suspend fun execute(arguments: JsonObject): String {
                        authorize()
                        return tool.execute(arguments).also { authorize() }
                    }
                }
            }
            val backend = model.backend(guarded, instructions, approver)
                .withDeliveryCheck { authorize(); true }
            ChatBackend { history -> flow {
                val budget = currentCoroutineContext()[RunBudget]
                if (budget?.taskId != task.id || budget.runId != task.runId || !budget.permitsReads(names)) {
                    throw RunLimit(RunFailure.POLICY, "Invalid tool step assignment.")
                }
                authorize()
                val previous = task.currentAttempt().restartedFrom
                // Local restart deliberately isolates earlier turns. Never copy previous
                // conversation context across that boundary, even on a matching tool call.
                val eligible = history.size == 1 && task.restartable
                val policy = ToolStepPolicy(
                    names, parallelism,
                    beforeBatch = { calls ->
                        authorize()
                        budget.admitBatch(calls)
                    },
                    restore = { key ->
                        authorize()
                        if (!eligible || previous == null) null else storage {
                            budget.verifyGrants()
                            authorize()
                            val saved = read(task, previous) ?: return@storage null
                            check(saved.key == key && saved.calls.values.all { it in names })
                            // Start a new lineage entry so another interrupted restart can
                            // continue without ever going back to the original request.
                            budget.verifyGrants()
                            authorize()
                            write(task, saved.copy(run = task.runId))
                            ToolStepSnapshot(saved.step, saved.calls, saved.items)
                        }.also { authorize() }
                    },
                    save = { key, snapshot ->
                        authorize()
                        if (eligible) {
                            budget.awaitOutputs(snapshot.calls.keys)
                            storage {
                                budget.verifyGrants()
                                authorize()
                                write(task, Saved(accountId, task.id, task.conversationId, task.agent, task.runId,
                                    key, snapshot.step, snapshot.calls, snapshot.items))
                            }
                        }
                        authorize()
                    },
                )
                val active = if (afterMillis == null || previous != null) policy else {
                    policy.withBackgroundReads(afterMillis) {
                        authorize()
                        budget.canStartBackgroundRead() &&
                            currentCoroutineContext()[SpendHeadroom]?.permitsExtraRequest?.invoke() != false
                    }
                }
                emitAll(backend.stream(history).flowOn(active))
            } }
        }
    }

    /** Number of completed reads in this run's resumable prefix, including inherited reads. */
    suspend fun completedCalls(task: AgentTask, runId: String): Int = withContext(Dispatchers.IO) {
        read(task, runId)?.calls?.size ?: 0
    }

    /** Erase this task's checkpoints after stopping execution. */
    suspend fun clear(task: AgentTask) = withContext(Dispatchers.IO) {
        task.attempts.forEach { attempt ->
            val target = file(task.id, attempt.runId)
            if (target.exists()) {
                checkNotNull(read(task, attempt.runId))
                check(target.delete()) { "Could not remove tool checkpoint." }
            }
        }
    }

    @Serializable
    private data class Saved(
        val owner: String, val task: String, val conversation: String, val agent: String,
        val run: String, val key: String, val step: Int, val calls: Map<String, String>, val items: JsonArray,
        val checksum: String = "",
    ) {
        // Detect a damaged but still parseable JSON file. This is not authentication.
        fun digest(): String {
            val payload = Json.encodeToString(serializer(), copy(checksum = ""))
            return MessageDigest.getInstance("SHA-256").digest(payload.encodeToByteArray())
                .joinToString("") { "%02x".format(it) }
        }
    }

    private fun file(taskId: String, runId: String): File {
        val name = UUID.nameUUIDFromBytes("${taskId.length}:$taskId$runId".encodeToByteArray())
        return directory.resolve("$name.json")
    }

    private fun read(task: AgentTask, runId: String): Saved? {
        require(task.attempts.singleOrNull { it.runId == runId } != null)
        val target = file(task.id, runId)
        if (!target.exists()) return null
        val saved = Json.decodeFromString(Saved.serializer(), target.readText())
        check(saved.checksum == saved.digest() && saved.owner == accountId && saved.task == task.id && saved.conversation == task.conversationId &&
            saved.agent == task.agent && saved.run == runId && saved.step > 0 && saved.step - 1 <= saved.calls.size && saved.calls.isNotEmpty() &&
            saved.items.isNotEmpty() && saved.items.all { it is JsonObject }) { "Invalid tool checkpoint." }
        return saved
    }

    private fun write(task: AgentTask, saved: Saved) =
        file(task.id, task.runId).replaceSnapshot(Json.encodeToString(Saved.serializer(), saved.copy(checksum = saved.digest())))

    private suspend fun <T> storage(block: () -> T): T = try {
        withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            block()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        throw RunLimit(RunFailure.POLICY, "Tool checkpoint unavailable or incompatible.")
    }
}
