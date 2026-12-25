package dev.ai.elements.demo

import dev.ai.elements.harness.runtime.BudgetExtensionDecision
import dev.ai.elements.harness.runtime.BudgetLedgerState
import dev.ai.elements.harness.runtime.BudgetWatch
import dev.ai.elements.harness.runtime.TaskPolicy
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Apply persisted [BudgetLedgerState] extensions to [base] with overflow protection.
 * Raises both cumulative task caps and per-run caps when present so approved extensions take
 * effect immediately on both follow-ups and long-running attempts.
 */
internal fun applyBudgetExtension(base: TaskPolicy, ledger: BudgetLedgerState?): TaskPolicy {
    if (ledger == null) return base
    if (ledger.addedTimeMillis <= 0L && ledger.addedToolCalls <= 0 && ledger.addedTokens <= 0L) return base
    fun addLong(limit: Long?, extra: Long): Long? =
        if (limit == null || extra <= 0L) limit
        else if (limit > Long.MAX_VALUE - extra) Long.MAX_VALUE else limit + extra
    fun addInt(limit: Int?, extra: Int): Int? =
        if (limit == null || extra <= 0) limit
        else if (limit > Int.MAX_VALUE - extra) Int.MAX_VALUE else limit + extra
    return base.copy(
        timeoutMillis = addLong(base.timeoutMillis, ledger.addedTimeMillis),
        maxToolCalls = addInt(base.maxToolCalls, ledger.addedToolCalls),
        maxTokens = addLong(base.maxTokens, ledger.addedTokens),
        maxTaskMillis = addLong(base.maxTaskMillis, ledger.addedTimeMillis),
        maxTaskToolCalls = addInt(base.maxTaskToolCalls, ledger.addedToolCalls),
        maxTaskTokens = addLong(base.maxTaskTokens, ledger.addedTokens),
    )
}

/**
 * Persists per-task [BudgetLedgerState] (and optional zero-tool wrap-up text in a sibling file)
 * so cumulative caps, one-shot warnings, extension decisions, and single-use wrap-up claims
 * survive process restarts.
 */
internal class TaskBudgetStore(
    private val file: File,
    val watch: BudgetWatch = BudgetWatch(
        warningFraction = 0.80,
        maxTimeExtensionMillis = 90 * 60_000L,
        maxToolExtension = MAX_ADD_TOOLS,
        maxTokenExtension = MAX_ADD_TOKENS,
    ),
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private var loaded = false
    private val wrapUpFile: File get() = File(file.parentFile, "${file.nameWithoutExtension}-wrapups.json")
    private val ledgers = MutableStateFlow<Map<String, BudgetLedgerState>>(emptyMap())
    val states: StateFlow<Map<String, BudgetLedgerState>> = ledgers.asStateFlow()
    private val wrapUpTexts = MutableStateFlow<Map<String, String>>(emptyMap())
    val wrapUps: StateFlow<Map<String, String>> = wrapUpTexts.asStateFlow()

    suspend fun load(): Map<String, BudgetLedgerState> = lock.withLock {
        ensureLoaded()
        ledgers.value
    }

    suspend fun decideExtension(
        taskId: String,
        policy: TaskPolicy,
        decision: BudgetExtensionDecision,
        addToolCalls: Int = DEFAULT_ADD_TOOLS,
        addTokens: Long = DEFAULT_ADD_TOKENS,
    ): BudgetLedgerState = lock.withLock {
        ensureLoaded()
        val current = ledgers.value[taskId] ?: BudgetLedgerState.from(taskId, policy)
        val grantedTools = if (decision == BudgetExtensionDecision.APPROVED) {
            minOf(addToolCalls, (watch.maxToolExtension - current.addedToolCalls).coerceAtLeast(0))
        } else {
            0
        }
        val grantedTokens = if (decision == BudgetExtensionDecision.APPROVED) {
            minOf(addTokens, (watch.maxTokenExtension - current.addedTokens).coerceAtLeast(0L))
        } else {
            0L
        }
        val next = watch.applyExtension(
            state = current,
            decision = decision,
            addToolCalls = grantedTools,
            addTokens = grantedTokens,
        )
        save(ledgers.value + (taskId to next))
        next
    }

    suspend fun claimWrapUp(
        taskId: String,
        policy: TaskPolicy,
        authorized: Boolean,
    ): Boolean = lock.withLock {
        ensureLoaded()
        val current = ledgers.value[taskId] ?: BudgetLedgerState.from(taskId, policy)
        val (next, claimed) = watch.claimWrapUp(current) { authorized }
        if (claimed) save(ledgers.value + (taskId to next))
        claimed
    }

    /** Persist the summary produced by a claimed zero-tool wrap-up turn (blank text ignored). */
    suspend fun saveWrapUpResult(taskId: String, summary: String) = lock.withLock {
        val cleaned = summary.trim()
        if (cleaned.isEmpty()) return@withLock
        ensureLoaded()
        val next = wrapUpTexts.value + (taskId to cleaned)
        writeAtomic(wrapUpFile, json.encodeToString(next))
        wrapUpTexts.value = next
    }

    suspend fun forget(taskId: String) = lock.withLock {
        ensureLoaded()
        if (taskId in ledgers.value) save(ledgers.value - taskId)
        if (taskId in wrapUpTexts.value) {
            val next = wrapUpTexts.value - taskId
            writeAtomic(wrapUpFile, json.encodeToString(next))
            wrapUpTexts.value = next
        }
    }

    fun canExtend(state: BudgetLedgerState): Boolean =
        state.addedToolCalls < watch.maxToolExtension || state.addedTokens < watch.maxTokenExtension

    private suspend fun ensureLoaded() {
        if (loaded) return
        val (restoredLedgers, restoredWrapUps) = withContext(Dispatchers.IO) {
            val ledgerMap = if (!file.exists()) emptyMap()
            else json.decodeFromString<Map<String, BudgetLedgerState>>(file.readText())
            val wrapMap = if (!wrapUpFile.exists()) emptyMap()
            else runCatching { json.decodeFromString<Map<String, String>>(wrapUpFile.readText()) }.getOrDefault(emptyMap())
            ledgerMap to wrapMap
        }
        ledgers.value = restoredLedgers
        wrapUpTexts.value = restoredWrapUps
        loaded = true
    }

    private suspend fun save(next: Map<String, BudgetLedgerState>) {
        writeAtomic(file, json.encodeToString(next))
        ledgers.value = next
    }

    private suspend fun writeAtomic(target: File, payload: String) {
        withContext(Dispatchers.IO) {
            val canonical = target.canonicalFile
            val dir = requireNotNull(canonical.parentFile)
            if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("Cannot create budget directory")
            RandomAccessFile(dir.resolve(".${canonical.name}.lock"), "rw").use { raf ->
                val fileLock = raf.channel.lock()
                try {
                    val temp = File.createTempFile("budget-", ".tmp", dir)
                    try {
                        FileOutputStream(temp).use { out ->
                            out.write(payload.toByteArray())
                            out.fd.sync()
                        }
                        if (!temp.renameTo(canonical)) throw IOException("Cannot replace budget ledger")
                    } finally {
                        temp.delete()
                    }
                } finally {
                    fileLock.release()
                }
            }
        }
    }

    companion object {
        const val DEFAULT_ADD_TOOLS = 16
        const val DEFAULT_ADD_TOKENS = 25_000L
        const val MAX_ADD_TOOLS = 64
        const val MAX_ADD_TOKENS = 100_000L
    }
}
