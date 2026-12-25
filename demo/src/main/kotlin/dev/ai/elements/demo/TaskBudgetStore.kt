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
 * Persists per-task [BudgetLedgerState] so cumulative caps, one-shot warnings, extension decisions,
 * and single-use wrap-up claims survive process restarts.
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
    private val ledgers = MutableStateFlow<Map<String, BudgetLedgerState>>(emptyMap())
    val states: StateFlow<Map<String, BudgetLedgerState>> = ledgers.asStateFlow()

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

    suspend fun forget(taskId: String) = lock.withLock {
        ensureLoaded()
        if (taskId in ledgers.value) save(ledgers.value - taskId)
    }

    fun canExtend(state: BudgetLedgerState): Boolean =
        state.addedToolCalls < watch.maxToolExtension || state.addedTokens < watch.maxTokenExtension

    private suspend fun ensureLoaded() {
        if (loaded) return
        val restored = withContext(Dispatchers.IO) {
            if (!file.exists()) return@withContext emptyMap()
            json.decodeFromString<Map<String, BudgetLedgerState>>(file.readText())
        }
        ledgers.value = restored
        loaded = true
    }

    private suspend fun save(next: Map<String, BudgetLedgerState>) {
        withContext(Dispatchers.IO) {
            val canonical = file.canonicalFile
            val dir = requireNotNull(canonical.parentFile)
            if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("Cannot create budget directory")
            RandomAccessFile(dir.resolve(".${canonical.name}.lock"), "rw").use { raf ->
                val fileLock = raf.channel.lock()
                try {
                    val temp = File.createTempFile("budget-", ".tmp", dir)
                    try {
                        FileOutputStream(temp).use { out ->
                            out.write(json.encodeToString(next).toByteArray())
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
        ledgers.value = next
    }

    companion object {
        const val DEFAULT_ADD_TOOLS = 16
        const val DEFAULT_ADD_TOKENS = 25_000L
        const val MAX_ADD_TOOLS = 64
        const val MAX_ADD_TOKENS = 100_000L
    }
}
