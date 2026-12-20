package dev.ai.elements.harness.runtime

import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.provider.ModelRequestObserver
import dev.ai.elements.harness.ModelAttempt
import dev.ai.elements.harness.ModelAttemptOutcome
import dev.ai.elements.harness.ModelBinding
import dev.ai.elements.harness.ModelRouter
import dev.ai.elements.harness.ToolSearch
import java.io.File
import java.math.BigDecimal
import java.util.UUID
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A hint for optional inference. Every real request still needs an atomic reservation. */
internal class SpendHeadroom(val permitsExtraRequest: suspend () -> Boolean) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<SpendHeadroom>
}

/** Host-supplied USD per million input and output tokens. Only explicit zero rates are free. */
class ModelPrice(val inputPerMillion: BigDecimal, val outputPerMillion: BigDecimal) {
    init {
        require(inputPerMillion.validAmount() && outputPerMillion.validAmount())
    }

    internal fun estimate(input: Long, output: Long): BigDecimal =
        (inputPerMillion * input.toBigDecimal() + outputPerMillion * output.toBigDecimal()).movePointLeft(6)
}

/**
 * Cumulative limits for one account ledger and each task, including follow-ups and restarts.
 * [requestUsd] is a conservative host-provided upper bound for one model request. A client
 * cannot cap a provider's invoice. An underestimate is recorded in full and stops the run.
 */
class SpendLimits(val accountUsd: BigDecimal, val taskUsd: BigDecimal, val requestUsd: BigDecimal) {
    init {
        require(listOf(accountUsd, taskUsd, requestUsd).all { it.validAmount() && it.signum() > 0 })
        require(requestUsd <= taskUsd && taskUsd <= accountUsd)
    }
}

private fun BigDecimal.validAmount() = signum() >= 0 && scale() in -18..18 && precision() + (-scale()).coerceAtLeast(0) <= 36

/** A null estimate means usage is unconfirmed and the reservation still counts in full. */
class TaskSpendEntry internal constructor(
    val taskId: String,
    val runId: String,
    val model: String,
    val inputTokens: Long?,
    val outputTokens: Long?,
    val estimatedUsd: BigDecimal?,
    val reservedUsd: BigDecimal,
)

/**
 * App-private, single-process model spend for a modest task queue. Use one dedicated file
 * per opaque account ID. Retain it across process restarts and task deletion. Use the same
 * account ceiling for all concurrent callers. All file operations run on the IO dispatcher.
 * Prompts, credentials, responses and endpoint URLs are never part of this ledger.
 */
class FileTaskSpend(private val file: File, private val accountId: String) {
    init { require(accountId.isNotBlank()) }

    /** Stable local charge IDs for joining an account statement without relying on list positions. */
    suspend fun usageRecords(): List<UsageRecord> = read { rows ->
        rows.map { UsageRecord(it.id, UsageKind.MODEL, it.amount(), it.estimate != null) }
    }

    /** Read this account in reservation order, optionally for one task. Reject foreign or damaged data. */
    suspend fun entries(taskId: String? = null): List<TaskSpendEntry> = read { rows ->
        rows.filter { taskId == null || it.task == taskId }.map { it.entry() }
    }

    /** Return whether the account and [scopeId] limits currently cover one reservation of [SpendLimits.requestUsd]. */
    suspend fun canAfford(scopeId: String, limits: SpendLimits): Boolean {
        require(scopeId.isNotBlank())
        return read { rows -> available(scopeId, limits, rows) >= limits.requestUsd }
    }

    /**
     * Build inside [TaskRuntime]'s backend factory for this exact [task]. Only direct routed
     * model requests are metered. Price by exact candidate ID within the approved profile.
     * [stillAuthorized] must also check the account, credential and price revision.
     * Missing prices, uncertain usage and exhausted budgets stop the run with a policy failure.
     */
    fun model(
        task: AgentTask,
        router: ModelRouter,
        profile: ProviderProfile,
        limits: SpendLimits,
        prices: Map<String, ModelPrice>,
        stillAuthorized: () -> Boolean,
        apiKey: suspend () -> String = { "" },
        onAttempt: (ModelAttempt) -> Unit = {},
        toolSearch: ToolSearch? = null,
    ): ModelBinding = metered(
        scopeId = task.id,
        runId = task.runId,
        router = router,
        profile = profile,
        limits = limits,
        prices = prices,
        stillAuthorized = stillAuthorized,
        apiKey = apiKey,
        onAttempt = onAttempt,
        toolSearch = toolSearch,
        singleShot = false,
        requireRunBudget = true,
        preserveContinuation = task.needsAttention,
    )

    /**
     * Meter a single auxiliary model request (such as memory consolidation) against the same
     * account ledger and limits, without requiring a [TaskRuntime] run. Permits at most one
     * model request per stream collection (no tool continuation or fallback retry) and keeps
     * the reservation on unconfirmed usage.
     */
    fun singleRequest(
        scopeId: String,
        runId: String,
        router: ModelRouter,
        profile: ProviderProfile,
        limits: SpendLimits,
        prices: Map<String, ModelPrice>,
        stillAuthorized: () -> Boolean,
        apiKey: suspend () -> String = { "" },
        onAttempt: (ModelAttempt) -> Unit = {},
    ): ModelBinding {
        require(scopeId.isNotBlank() && runId.isNotBlank())
        return metered(
            scopeId = scopeId,
            runId = runId,
            router = router,
            profile = profile,
            limits = limits,
            prices = prices,
            stillAuthorized = stillAuthorized,
            apiKey = apiKey,
            onAttempt = onAttempt,
            toolSearch = null,
            singleShot = true,
            requireRunBudget = false,
            preserveContinuation = false,
        )
    }

    private fun metered(
        scopeId: String,
        runId: String,
        router: ModelRouter,
        profile: ProviderProfile,
        limits: SpendLimits,
        prices: Map<String, ModelPrice>,
        stillAuthorized: () -> Boolean,
        apiKey: suspend () -> String,
        onAttempt: (ModelAttempt) -> Unit,
        toolSearch: ToolSearch?,
        singleShot: Boolean,
        requireRunBudget: Boolean,
        preserveContinuation: Boolean,
    ): ModelBinding {
        val rates = prices.toMap()
        return ModelBinding { tools, instructions, approver ->
            ChatBackend { history -> flow {
                if (requireRunBudget) {
                    val run = currentCoroutineContext()[RunBudget]
                    if (run?.taskId != scopeId || run.runId != runId) stop("Model budget belongs to another run.")
                }

                // An HTTP status alone proves nothing about billing. Transfer the first hold
                // only if the router actually starts its authorized alternate after rejection.
                var first: Charge? = null
                var rejected: Charge? = null
                val routed = router.model(profile, stillAuthorized, apiKey, onAttempt = { attempt ->
                    if (attempt.outcome == ModelAttemptOutcome.REJECTED) rejected = first
                    onAttempt(attempt)
                }, toolSearch = toolSearch)
                val brief = currentCoroutineContext()[BriefRequest]
                val oneShot = if (singleShot) BriefRequest() else null
                val observer = ModelRequestObserver { name ->
                    if (oneShot != null && !oneShot.claim()) stop("A single-request call allows one model request.")
                    if (brief != null && !brief.claim()) stop("A task update allows one model request.")
                    val previous = rejected
                    rejected = null
                    val price = rates[name] ?: run {
                        if (previous != null) transaction { rows ->
                            check(previous in rows && previous.model != name)
                            save(rows - previous)
                        }
                        stop("No price for the selected model.")
                    }
                    val row = reserve(scopeId, runId, name, limits, previous, brief != null && preserveContinuation)
                    if (first == null) first = row
                    val complete: suspend (Long, Long) -> Unit = { input, output ->
                        settle(row, price, input, output)
                    }
                    complete
                }
                val backend = routed.backend(tools, instructions, approver)
                val headroom = SpendHeadroom {
                    transaction { rows -> available(scopeId, limits, rows) >= limits.requestUsd + limits.requestUsd }
                }
                emitAll(backend.stream(history).flowOn(observer + headroom))
            } }
        }
    }

    private suspend fun reserve(
        taskId: String, runId: String, model: String, limits: SpendLimits, rejected: Charge?, preserveContinuation: Boolean,
    ): Charge = transaction { rows ->
        if (rejected != null) {
            check(rejected in rows && rejected.model != model && rejected.estimate == null)
        }
        val remaining = if (rejected == null) rows else rows - rejected
        // Never use the last affordable request to describe a task still awaiting its user.
        val required = if (preserveContinuation) limits.requestUsd + limits.requestUsd else limits.requestUsd
        if (available(taskId, limits, remaining) < required) {
            if (rejected != null) save(remaining)
            stop("Model spend limit reached.")
        }
        val row = Charge(UUID.randomUUID().toString(), taskId, runId, model, limits.requestUsd.toPlainString())
        save(remaining + row)
        row
    }

    private fun available(taskId: String, limits: SpendLimits, rows: List<Charge>): BigDecimal {
        var account = limits.accountUsd
        var balance = limits.taskUsd
        for (item in rows) {
            account -= item.amount()
            if (item.task == taskId) balance -= item.amount()
        }
        return minOf(account, balance)
    }

    private suspend fun settle(row: Charge, price: ModelPrice, input: Long, output: Long) {
        if (input <= 0 || output <= 0) stop("Incomplete model usage. Reservation retained.")
        val estimate = price.estimate(input, output)
        transaction { rows ->
            check(row in rows)
            save(rows.map {
                if (it == row) row.copy(input = input, output = output, estimate = estimate.toPlainString()) else it
            })
        }
        if (estimate > row.amount()) stop("Model cost exceeded its reservation.")
    }

    @Serializable
    private data class Snapshot(val owner: String, val rows: List<Charge>)

    @Serializable
    private data class Charge(
        val id: String, val task: String, val run: String, val model: String, val hold: String,
        val input: Long? = null, val output: Long? = null, val estimate: String? = null,
    ) {
        init {
            require(id.isNotBlank() && task.isNotBlank() && run.isNotBlank() && model.isNotBlank())
            require(hold.length <= 80 && hold.toBigDecimal().let { it.validAmount() && it.signum() > 0 })
            if (estimate == null) {
                require(input == null && output == null)
            } else {
                require(input != null && input > 0 && output != null && output > 0)
                require(estimate.length <= 100 && estimate.toBigDecimal().let { it.scale() in 0..24 && it.signum() >= 0 })
            }
        }

        fun amount() = (estimate ?: hold).toBigDecimal()
        fun entry() = TaskSpendEntry(task, run, model, input, output, estimate?.toBigDecimal(),
            if (estimate == null) amount() else BigDecimal.ZERO)
    }

    private fun save(rows: List<Charge>) {
        file.replaceSnapshot(Json.encodeToString(Snapshot.serializer(), Snapshot(accountId, rows)))
    }

    private suspend fun <T> transaction(block: (List<Charge>) -> T): T = try {
        read(block)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        stop("Model spend ledger unavailable.")
    }

    private suspend fun <T> read(block: (List<Charge>) -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            currentCoroutineContext().ensureActive()
            val rows = if (!file.exists()) emptyList() else {
                val snapshot = Json.decodeFromString(Snapshot.serializer(), file.readText())
                check(snapshot.owner == accountId && snapshot.rows.distinctBy { it.id }.size == snapshot.rows.size)
                snapshot.rows
            }
            block(rows)
        }
    }

    companion object {
        private val lock = Mutex()
        private fun stop(message: String): Nothing = throw RunLimit(RunFailure.POLICY, message)

        /** Return whether [error] was raised by a spend-limit, missing-price, or ledger policy stop. */
        fun isLimit(error: Throwable): Boolean = error is RunLimit
    }
}
