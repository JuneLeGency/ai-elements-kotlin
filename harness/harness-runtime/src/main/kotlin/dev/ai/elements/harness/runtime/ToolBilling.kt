package dev.ai.elements.harness.runtime

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.ToolCallContext
import java.io.File
import java.math.BigDecimal
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Lifecycle of one metered tool charge. */
@Serializable
enum class ToolSpendStatus { RESERVED, SETTLED, UNCONFIRMED, RECONCILED }

/** Host-supplied USD flat fee per invocation of a tool. Only explicit zero is free. */
class ToolPrice(val perCallUsd: BigDecimal) {
    init {
        require(perCallUsd.validToolAmount()) { "Invalid per-call tool price." }
    }
}

/**
 * Cumulative tool-fee ceilings for one account ledger and each task (including follow-ups
 * and restarts). Keeps tool fees cleanly separate from token-based [SpendLimits].
 */
class ToolSpendLimits(val accountUsd: BigDecimal, val taskUsd: BigDecimal) {
    init {
        require(accountUsd.validToolAmount() && accountUsd.signum() > 0) { "accountUsd must be positive." }
        require(taskUsd.validToolAmount() && taskUsd.signum() > 0) { "taskUsd must be positive." }
        require(taskUsd <= accountUsd) { "taskUsd must not exceed accountUsd." }
    }
}

private fun BigDecimal.validToolAmount() =
    signum() >= 0 && scale() in -18..18 && precision() + (-scale()).coerceAtLeast(0) <= 36

/** Payload-free snapshot of one metered tool invocation. */
class ToolSpendEntry internal constructor(
    val id: String,
    val taskId: String,
    val runId: String,
    val toolName: String,
    val callId: String,
    val status: ToolSpendStatus,
    val reservedUsd: BigDecimal,
    val estimatedUsd: BigDecimal?,
    val billedUsd: BigDecimal?,
    val vendorRef: String?,
    val recordedAt: Long,
    val reconciledAt: Long?,
) {
    /** Committed decimal USD: vendor-billed amount if reconciled, else estimate or active hold. */
    val effectiveUsd: BigDecimal get() = billedUsd ?: estimatedUsd ?: reservedUsd
}

/** Minimal charge kind for cross-ledger reconciliation. */
enum class UsageKind { MODEL, TOOL }

/** Neutral local usage record for vendor statement reconciliation (contains no payloads). */
data class UsageRecord(
    val matchKey: String,
    val kind: UsageKind,
    val expectedUsd: BigDecimal,
    val confirmed: Boolean,
) {
    init {
        require(matchKey.isNotBlank()) { "matchKey must not be blank." }
        require(expectedUsd.validToolAmount()) { "Invalid expectedUsd." }
    }
}

/** One line from a vendor invoice or usage export, identified by [ref]. */
data class VendorCharge(
    val ref: String,
    val matchKey: String,
    val kind: UsageKind,
    val billedUsd: BigDecimal,
) {
    init {
        require(ref.isNotBlank() && matchKey.isNotBlank()) { "Vendor reference and matchKey must not be blank." }
        require(billedUsd.validToolAmount()) { "Invalid billedUsd." }
    }
}

enum class DiscrepancyReason { OVERCHARGED, UNDERCHARGED, MISSING_LOCAL, MISSING_VENDOR, DUPLICATE_VENDOR_REF, CONFLICT }

data class ReconciliationDiscrepancy(
    val key: String,
    val reason: DiscrepancyReason,
    val localUsd: BigDecimal?,
    val vendorUsd: BigDecimal?,
)

/** Payload-free variance summary between local usage records and a vendor statement. */
data class ReconciliationReport(
    val matchedCount: Int,
    val unconfirmedLocalCount: Int,
    val estimatedTotalUsd: BigDecimal,
    val billedTotalUsd: BigDecimal,
    val deltaUsd: BigDecimal,
    val discrepancies: List<ReconciliationDiscrepancy>,
)

/**
 * Reconcile local model and/or tool usage records against vendor statement lines using exact
 * decimal USD arithmetic. Preserves discrepancies without altering input records or ledgers.
 */
fun reconcileUsage(
    localRecords: List<UsageRecord>,
    vendorCharges: List<VendorCharge>,
): ReconciliationReport {
    val duplicates = vendorCharges.groupBy { it.ref }.filterValues { it.size > 1 }.keys
    val discrepancies = mutableListOf<ReconciliationDiscrepancy>()
    duplicates.forEach { ref ->
        discrepancies += ReconciliationDiscrepancy(ref, DiscrepancyReason.DUPLICATE_VENDOR_REF, null, null)
    }

    val uniqueVendor = vendorCharges.filter { it.ref !in duplicates }
    val vendorByKey = uniqueVendor.groupBy { it.kind to it.matchKey }
    val matchedVendorRefs = mutableSetOf<String>()
    var matchedCount = 0
    var unconfirmedLocalCount = 0
    var estimatedTotal = BigDecimal.ZERO
    var billedTotal = BigDecimal.ZERO

    for (local in localRecords) {
        estimatedTotal += local.expectedUsd
        val matches = vendorByKey[local.kind to local.matchKey].orEmpty()
        when {
            matches.isEmpty() -> {
                if (!local.confirmed) unconfirmedLocalCount++
                discrepancies += ReconciliationDiscrepancy(
                    local.matchKey, DiscrepancyReason.MISSING_VENDOR, local.expectedUsd, null,
                )
            }
            matches.size > 1 -> {
                matches.forEach { matchedVendorRefs += it.ref }
                val sum = matches.fold(BigDecimal.ZERO) { acc, item -> acc + item.billedUsd }
                billedTotal += sum
                discrepancies += ReconciliationDiscrepancy(
                    local.matchKey, DiscrepancyReason.CONFLICT, local.expectedUsd, sum,
                )
            }
            else -> {
                val vendor = matches.single()
                matchedVendorRefs += vendor.ref
                billedTotal += vendor.billedUsd
                matchedCount++
                val cmp = vendor.billedUsd.compareTo(local.expectedUsd)
                if (cmp > 0) {
                    discrepancies += ReconciliationDiscrepancy(
                        local.matchKey, DiscrepancyReason.OVERCHARGED, local.expectedUsd, vendor.billedUsd,
                    )
                } else if (cmp < 0) {
                    discrepancies += ReconciliationDiscrepancy(
                        local.matchKey, DiscrepancyReason.UNDERCHARGED, local.expectedUsd, vendor.billedUsd,
                    )
                }
            }
        }
    }

    for (vendor in uniqueVendor) {
        if (vendor.ref !in matchedVendorRefs) {
            billedTotal += vendor.billedUsd
            discrepancies += ReconciliationDiscrepancy(
                vendor.matchKey, DiscrepancyReason.MISSING_LOCAL, null, vendor.billedUsd,
            )
        }
    }

    return ReconciliationReport(
        matchedCount = matchedCount,
        unconfirmedLocalCount = unconfirmedLocalCount,
        estimatedTotalUsd = estimatedTotal,
        billedTotalUsd = billedTotal,
        deltaUsd = billedTotal - estimatedTotal,
        discrepancies = discrepancies,
    )
}

/**
 * App-private, single-process ledger for flat-rate tool call fees (for example, paid web search
 * or OCR APIs), kept cleanly separate from token-based [FileTaskSpend].
 *
 * - Reserves `perCallUsd` atomically **before** invoking `tool.execute(...)`.
 * - Retains the reservation as [ToolSpendStatus.UNCONFIRMED] on failures, timeouts, or
 *   cancellations because remote paid tools may still have billed.
 * - Rejects replaying an existing `(taskId, runId, callId)` so retries never double-bill.
 * - Supports idempotent reconciliation against vendor statements via [reconcile].
 * - Never stores tool arguments, outputs, URLs, or credentials.
 */
class FileToolSpend(private val file: File, private val accountId: String) {
    init {
        require(accountId.isNotBlank())
    }

    private val lock = locks[file.canonicalPath.hashCode().and(Int.MAX_VALUE) % locks.size]

    /** Read entries in reservation order, optionally filtered by [taskId]. Rejects foreign or corrupt data. */
    suspend fun entries(taskId: String? = null): List<ToolSpendEntry> = read { rows ->
        rows.filter { taskId == null || it.task == taskId }.map { it.toEntry() }
    }

    /** Return total effective USD (billed if reconciled, else estimate or active hold). */
    suspend fun totalUsd(taskId: String? = null): BigDecimal =
        entries(taskId).fold(BigDecimal.ZERO) { acc, entry -> acc + entry.effectiveUsd }

    /** Convert entries into neutral [UsageRecord] items keyed by `callId` for [reconcileUsage]. */
    suspend fun usageRecords(taskId: String? = null): List<UsageRecord> =
        entries(taskId).map { entry ->
            UsageRecord(
                matchKey = entry.callId,
                kind = UsageKind.TOOL,
                expectedUsd = entry.effectiveUsd,
                confirmed = entry.status == ToolSpendStatus.SETTLED || entry.status == ToolSpendStatus.RECONCILED,
            )
        }

    /**
     * Wrap [tool] so every execution reserves its configured [ToolPrice.perCallUsd] against
     * [limits] before calling [AgentTool.execute]. Missing prices, exhausted limits, revoked
     * [stillAuthorized] checks, and duplicate `callId` replays fail closed with [RunLimit].
     */
    fun wrap(
        task: AgentTask,
        tool: AgentTool,
        limits: ToolSpendLimits,
        prices: Map<String, ToolPrice>,
        stillAuthorized: () -> Boolean,
        now: () -> Long = { System.currentTimeMillis() },
        callIdFor: (JsonObject) -> String? = { null },
    ): AgentTool {
        val rates = prices.toMap()
        return object : AgentTool by tool {
            override suspend fun execute(arguments: JsonObject): String {
                if (!safeAuthorized(stillAuthorized)) stop("Tool billing authorization revoked.")
                val price = rates[tool.name] ?: stop("No price for tool '${tool.name}'.")
                val callId = callIdFor(arguments)?.takeIf { it.isNotBlank() }
                    ?: ToolCallContext.current()?.toolCallId?.takeIf { it.isNotBlank() }
                    ?: UUID.randomUUID().toString()
                val charge = reserve(task.id, task.runId, tool.name, callId, price, limits, now(), stillAuthorized)
                val output = try {
                    tool.execute(arguments)
                } catch (e: Throwable) {
                    markUnconfirmed(charge.id)
                    throw e
                }
                settle(charge.id, price.perCallUsd)
                return output
            }
        }
    }

    /**
     * Apply vendor statement items matching [ToolSpendEntry.callId] onto the local ledger.
     * Re-importing an identical reconciled charge is idempotent; conflicting refs or amounts
     * are returned as discrepancies without overwriting existing reconciled records.
     */
    suspend fun reconcile(
        vendorCharges: List<VendorCharge>,
        now: Long,
    ): ReconciliationReport {
        require(now > 0) { "now must be positive." }
        val toolCharges = vendorCharges.filter { it.kind == UsageKind.TOOL }
        val dupRefs = toolCharges.groupBy { it.ref }.filterValues { it.size > 1 }.keys
        require(dupRefs.isEmpty()) { "Duplicate vendor charge references: $dupRefs" }

        return lock.withLock {
            withContext(Dispatchers.IO + NonCancellable) {
                val rows = readUnlocked().toMutableList()
                val localRecords = rows.map { row ->
                    UsageRecord(
                        matchKey = row.callId,
                        kind = UsageKind.TOOL,
                        expectedUsd = row.toEntry().effectiveUsd,
                        confirmed = row.status == ToolSpendStatus.SETTLED || row.status == ToolSpendStatus.RECONCILED,
                    )
                }
                val baseReport = reconcileUsage(localRecords, toolCharges)
                val extraDiscrepancies = mutableListOf<ReconciliationDiscrepancy>()
                var changed = false

                val byCallId = rows.withIndex().groupBy { it.value.callId }
                for (charge in toolCharges) {
                    val matches = byCallId[charge.matchKey].orEmpty()
                    if (matches.size > 1) {
                        extraDiscrepancies += ReconciliationDiscrepancy(
                            key = charge.matchKey,
                            reason = DiscrepancyReason.CONFLICT,
                            localUsd = matches.fold(BigDecimal.ZERO) { acc, item -> acc + item.value.toEntry().effectiveUsd },
                            vendorUsd = charge.billedUsd,
                        )
                        continue
                    }
                    val indexed = matches.singleOrNull() ?: continue
                    val row = indexed.value
                    if (row.status == ToolSpendStatus.RECONCILED) {
                        val sameRef = row.vendorRef == charge.ref
                        val sameAmount = row.billed?.toBigDecimal()?.compareTo(charge.billedUsd) == 0
                        if (!sameRef || !sameAmount) {
                            extraDiscrepancies += ReconciliationDiscrepancy(
                                key = charge.matchKey,
                                reason = DiscrepancyReason.CONFLICT,
                                localUsd = row.billed?.toBigDecimal(),
                                vendorUsd = charge.billedUsd,
                            )
                        }
                        continue
                    }
                    if (rows.any { it.vendorRef == charge.ref && it.id != row.id }) {
                        extraDiscrepancies += ReconciliationDiscrepancy(
                            key = charge.ref,
                            reason = DiscrepancyReason.DUPLICATE_VENDOR_REF,
                            localUsd = row.toEntry().effectiveUsd,
                            vendorUsd = charge.billedUsd,
                        )
                        continue
                    }
                    rows[indexed.index] = row.copy(
                        status = ToolSpendStatus.RECONCILED,
                        billed = charge.billedUsd.toPlainString(),
                        vendorRef = charge.ref,
                        reconciledAt = now,
                    )
                    changed = true
                }
                if (changed) writeUnlocked(rows)
                if (extraDiscrepancies.isEmpty()) baseReport
                else baseReport.copy(discrepancies = baseReport.discrepancies + extraDiscrepancies)
            }
        }
    }

    private suspend fun reserve(
        taskId: String,
        runId: String,
        toolName: String,
        callId: String,
        price: ToolPrice,
        limits: ToolSpendLimits,
        at: Long,
        stillAuthorized: () -> Boolean,
    ): Charge = try {
        lock.withLock {
            withContext(Dispatchers.IO) {
                currentCoroutineContext().ensureActive()
                if (!safeAuthorized(stillAuthorized)) stop("Tool billing authorization revoked.")
                val rows = readUnlocked()
                if (rows.any { it.task == taskId && it.run == runId && it.callId == callId }) {
                    stop("Duplicate tool call '$callId' cannot be re-billed.")
                }
                var account = limits.accountUsd
                var taskRemaining = limits.taskUsd
                for (item in rows) {
                    val amount = item.toEntry().effectiveUsd
                    account -= amount
                    if (item.task == taskId) taskRemaining -= amount
                }
                if (minOf(account, taskRemaining) < price.perCallUsd) {
                    stop("Tool spend limit reached.")
                }
                val charge = Charge(
                    id = UUID.randomUUID().toString(),
                    task = taskId,
                    run = runId,
                    tool = toolName,
                    callId = callId,
                    status = ToolSpendStatus.RESERVED,
                    hold = price.perCallUsd.toPlainString(),
                    recordedAt = at,
                )
                writeUnlocked(rows + charge)
                charge
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: RunLimit) {
        throw e
    } catch (_: Exception) {
        stop("Tool spend ledger unavailable.")
    }

    private suspend fun settle(id: String, estimate: BigDecimal) {
        lock.withLock {
            withContext(Dispatchers.IO + NonCancellable) {
                val rows = readUnlocked()
                val updated = rows.map { row ->
                    if (row.id == id && row.status == ToolSpendStatus.RESERVED) {
                        row.copy(status = ToolSpendStatus.SETTLED, estimate = estimate.toPlainString())
                    } else row
                }
                writeUnlocked(updated)
            }
        }
    }

    private suspend fun markUnconfirmed(id: String) {
        lock.withLock {
            withContext(Dispatchers.IO + NonCancellable) {
                val rows = readUnlocked()
                val updated = rows.map { row ->
                    if (row.id == id && row.status == ToolSpendStatus.RESERVED) {
                        row.copy(status = ToolSpendStatus.UNCONFIRMED)
                    } else row
                }
                writeUnlocked(updated)
            }
        }
    }

    @Serializable
    private data class Snapshot(val version: Int = 1, val owner: String, val rows: List<Charge>)

    @Serializable
    private data class Charge(
        val id: String,
        val task: String,
        val run: String,
        val tool: String,
        val callId: String,
        val status: ToolSpendStatus,
        val hold: String,
        val estimate: String? = null,
        val billed: String? = null,
        val vendorRef: String? = null,
        val recordedAt: Long,
        val reconciledAt: Long? = null,
    ) {
        init {
            require(id.isNotBlank() && task.isNotBlank() && run.isNotBlank() && tool.isNotBlank() && callId.isNotBlank())
            require(hold.toBigDecimal().validToolAmount())
            estimate?.let { require(it.toBigDecimal().validToolAmount()) }
            billed?.let { require(it.toBigDecimal().validToolAmount()) }
            require(recordedAt > 0 && (reconciledAt == null || reconciledAt > 0))
            if (status == ToolSpendStatus.RECONCILED) {
                require(billed != null && vendorRef != null && vendorRef.isNotBlank() && reconciledAt != null)
            }
        }

        fun toEntry(): ToolSpendEntry {
            val holdAmount = hold.toBigDecimal()
            val est = estimate?.toBigDecimal()
            val bill = billed?.toBigDecimal()
            val activeHold = if (status == ToolSpendStatus.RESERVED || status == ToolSpendStatus.UNCONFIRMED) holdAmount else BigDecimal.ZERO
            return ToolSpendEntry(
                id = id,
                taskId = task,
                runId = run,
                toolName = tool,
                callId = callId,
                status = status,
                reservedUsd = activeHold,
                estimatedUsd = est,
                billedUsd = bill,
                vendorRef = vendorRef,
                recordedAt = recordedAt,
                reconciledAt = reconciledAt,
            )
        }
    }

    private fun readUnlocked(): List<Charge> {
        if (!file.exists()) return emptyList()
        val text = file.readText()
        if (text.isBlank()) throw IllegalStateException("Tool spend ledger is empty or corrupt.")
        val snapshot = Json.decodeFromString(Snapshot.serializer(), text)
        check(snapshot.version == 1 && snapshot.owner == accountId) { "Tool spend ledger owner mismatch." }
        check(snapshot.rows.distinctBy { it.id }.size == snapshot.rows.size) { "Duplicate tool spend entry." }
        check(snapshot.rows.distinctBy { Triple(it.task, it.run, it.callId) }.size == snapshot.rows.size) {
            "Duplicate tool call entry."
        }
        return snapshot.rows
    }

    private fun writeUnlocked(rows: List<Charge>) {
        file.replaceSnapshot(Json.encodeToString(Snapshot.serializer(), Snapshot(owner = accountId, rows = rows)))
    }

    private suspend fun <T> read(block: (List<Charge>) -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            currentCoroutineContext().ensureActive()
            block(readUnlocked())
        }
    }

    private fun safeAuthorized(stillAuthorized: () -> Boolean): Boolean = try {
        stillAuthorized()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    companion object {
        private val locks = Array(64) { Mutex() }
        private fun stop(message: String): Nothing = throw RunLimit(RunFailure.POLICY, message)
    }
}
