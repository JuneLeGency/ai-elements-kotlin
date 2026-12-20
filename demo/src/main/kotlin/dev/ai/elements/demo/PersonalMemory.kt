package dev.ai.elements.demo

import android.util.Base64
import dev.ai.elements.core.agent.Capability
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.config.ProviderStore
import dev.ai.elements.demo.data.AgentsStore
import dev.ai.elements.demo.data.CapabilitySettings
import dev.ai.elements.demo.data.NotebookAccess
import dev.ai.elements.harness.HistoryScope
import dev.ai.elements.harness.HistoryTurn
import dev.ai.elements.harness.ModelBinding
import dev.ai.elements.harness.memory.ConsolidationReport
import dev.ai.elements.harness.memory.FileMemoryLedgerStore
import dev.ai.elements.harness.memory.FileMemoryStore
import dev.ai.elements.harness.memory.LayeredMemory
import dev.ai.elements.harness.memory.Memory
import dev.ai.elements.harness.memory.MemoryAuditEntry
import dev.ai.elements.harness.memory.MemoryCandidate
import dev.ai.elements.harness.memory.MemoryConsolidator
import dev.ai.elements.harness.memory.MemoryFile
import dev.ai.elements.harness.memory.MemoryLedger
import dev.ai.elements.harness.memory.MemoryReview
import dev.ai.elements.harness.memory.MemoryStore
import dev.ai.elements.harness.memory.ProposalOutcome
import dev.ai.elements.harness.memory.copyReviewedNote
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.selectedCapabilities
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** Only the host chooses a notebook. Never infer ownership from an unassigned legacy file. */
internal class PersonalMemory(
    private val root: File,
    private val providers: ProviderStore,
    private val agents: AgentsStore,
) {
    private val accounts = root.resolve("notebooks")
    private val tasks = root.resolve("task-data/notebooks")

    // Cosmetic edits and changes to the system prompt do not create a new account.
    fun owner(profile: ProviderProfile): String {
        val scope = profile.copy(name = "", systemPrompt = "", builtIn = false, useTools = true)
        val key = Json.encodeToString(ProviderProfile.serializer(), scope) + ":" + providers.credentialRevision(profile.id)
        val digest = MessageDigest.getInstance("SHA-256").digest(key.encodeToByteArray())
        return Base64.encodeToString(digest, Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING)
    }

    fun binding(profile: ProviderProfile, settings: CapabilitySettings): String? {
        if (!settings.memory || profile.kind.serverSideAgent || !profile.useTools) return null
        val owner = owner(profile)
        val access = settings.notebooks[owner] ?: NotebookAccess()
        if (!access.enabled) return null
        return "$owner:${settings.memoryRevision.ifEmpty { "initial" }}:${access.revision}"
    }

    /** A task always writes locally. Only a newly assigned assistant may read the user main note. */
    fun taskGrant(profile: ProviderProfile, settings: CapabilitySettings, allowMain: Boolean): String {
        val key = binding(profile, settings) ?: return ""
        val access = settings.notebooks[key.substringBefore(':')]
        val shared = if (allowMain && access?.shareMain == true && access.shareRevision.isNotBlank()) {
            ":${access.shareRevision}"
        } else ""
        return "/memory:$key$shared"
    }

    fun valid(profile: ProviderProfile, grant: String): Boolean {
        val settings = agents.settings.value
        val base = binding(profile, settings) ?: return false
        if (providers.profiles.value.none { it == profile }) return false
        if (grant == base) return true
        val access = settings.notebooks[base.substringBefore(':')] ?: return false
        return access.shareMain && access.shareRevision.isNotEmpty() && grant == "$base:${access.shareRevision}"
    }

    suspend fun classic(profile: ProviderProfile, grant: String): List<Capability> {
        val owner = grant.substringBefore(':')
        return selectedCapabilities(setOf("memory"), mapOf("memory" to {
            withContext(Dispatchers.IO) { Memory(FileMemoryStore.scoped(accounts, owner)) }
        })) { providers.selected == profile && valid(profile, grant) }
    }

    private fun taskStore(task: AgentTask, owner: String) =
        FileMemoryStore.scoped(tasks, owner, "workspace", task.conversationId, task.id)

    suspend fun forTask(task: AgentTask, grant: String): Capability = withContext(Dispatchers.IO) {
        val owner = grant.substringBefore(':')
        val local = taskStore(task, owner)
        if (grant.count { it == ':' } == 3) {
            LayeredMemory(user = FileMemoryStore.scoped(accounts, owner), task = local)
        } else Memory(local)
    }

    suspend fun clear(task: AgentTask) = withContext(Dispatchers.IO) {
        val owner = task.agent.substringAfter("/memory:", "").substringBefore(':')
        if (owner.isNotEmpty()) {
            LayeredMemory(taskStore(task, owner)).clearLocal()
            FileMemoryLedgerStore.scoped(tasks, owner, "workspace", task.conversationId, task.id).clear()
        } else {
            // Legacy task data is only touched on explicit conversation deletion.
            LayeredMemory.files(root.resolve("task-data/memory"), "demo", "workspace", task.conversationId, task.id).clearLocal()
        }
    }

    /** The local editor may inspect a paused notebook. Its owner is fixed when the screen opens. */
    private fun current(expectedOwner: String): MemoryStore {
        val profile = providers.selected
        check(!profile.kind.serverSideAgent && owner(profile) == expectedOwner) { "The notebook owner changed." }
        return FileMemoryStore.scoped(accounts, expectedOwner)
    }

    private fun legacy(): MemoryStore = FileMemoryStore(root.resolve("memory"))

    suspend fun list(owner: String, old: Boolean, query: String = ""): List<String> = withContext(Dispatchers.IO) {
        val target = current(owner)
        val store = if (old) legacy() else target
        val filter = query.trim()
        store.list(Int.MAX_VALUE)
            .filter { runCatching { Memory.normalize(it) == it }.getOrDefault(false) }
            .filter { name ->
                filter.isEmpty() || name.contains(filter, ignoreCase = true) ||
                    store.read(name, MAX_CHARS)?.content?.contains(filter, ignoreCase = true) == true
            }
            .sortedBy { it != Memory.MAIN }
    }

    suspend fun read(owner: String, name: String, old: Boolean): MemoryFile = withContext(Dispatchers.IO) {
        val target = current(owner)
        checkNotNull((if (old) legacy() else target).read(Memory.normalize(name), MAX_CHARS))
    }

    suspend fun save(owner: String, name: String, text: String, version: String?) = withContext(Dispatchers.IO) {
        require(text.isNotBlank() && text.length <= MAX_CHARS)
        current(owner).write(Memory.normalize(name), text, version)
    }

    private fun stillOwned(expectedOwner: String): Boolean {
        val profile = providers.selected
        return !profile.kind.serverSideAgent && owner(profile) == expectedOwner
    }

    private fun review(expectedOwner: String): MemoryReview =
        MemoryReview(current(expectedOwner), FileMemoryLedgerStore.scoped(accounts, expectedOwner))

    suspend fun delete(owner: String, note: MemoryFile) = withContext(Dispatchers.IO) {
        require(!note.truncated)
        val normalized = Memory.normalize(note.name)
        current(owner).delete(normalized, note.version)
        val reviewer = review(owner)
        val now = System.currentTimeMillis()
        val entries = buildSet {
            add(note.content.trim())
            note.content.lineSequence().map { it.trim() }.filter { it.isNotBlank() }.forEach(::add)
        }
        entries.filter { it.isNotBlank() }.forEach { passage ->
            reviewer.forget(normalized, passage, now) { stillOwned(owner) }
        }
    }

    suspend fun reviewState(owner: String): MemoryLedger = withContext(Dispatchers.IO) {
        val reviewer = review(owner)
        reviewer.pruneExpired(System.currentTimeMillis())
        reviewer.state().also { check(stillOwned(owner)) { "Notebook owner changed." } }
    }

    suspend fun proposeCandidate(owner: String, candidate: MemoryCandidate, now: Long = System.currentTimeMillis()): ProposalOutcome =
        withContext(Dispatchers.IO) {
            review(owner).propose(candidate, now) { stillOwned(owner) }
        }

    suspend fun confirmCandidate(
        owner: String,
        candidateId: String,
        expectedRevision: String,
        now: Long = System.currentTimeMillis(),
    ): MemoryAuditEntry = withContext(Dispatchers.IO) {
        review(owner).confirm(candidateId, expectedRevision, now) { stillOwned(owner) }
    }

    suspend fun rejectCandidate(
        owner: String,
        candidateId: String,
        expectedRevision: String,
        now: Long = System.currentTimeMillis(),
    ): MemoryAuditEntry = withContext(Dispatchers.IO) {
        review(owner).reject(candidateId, expectedRevision, now) { stillOwned(owner) }
    }

    suspend fun consolidate(
        owner: String,
        scope: HistoryScope,
        turns: List<HistoryTurn>,
        now: Long,
        stillAuthorized: () -> Boolean,
        canAfford: suspend () -> Boolean,
        modelForTurn: (String, () -> Boolean) -> ModelBinding,
        isBudgetStop: (Throwable) -> Boolean,
    ): ConsolidationReport = withContext(Dispatchers.IO) {
        val store = current(owner)
        val reviewer = MemoryReview(store, FileMemoryLedgerStore.scoped(accounts, owner))
        MemoryConsolidator(reviewer, store).consolidate(
            scope = scope,
            turns = turns,
            now = now,
            stillAuthorized = stillAuthorized,
            modelForTurn = modelForTurn,
            canAfford = canAfford,
            isBudgetStop = isBudgetStop,
        )
    }

    suspend fun importReviewed(owner: String, note: MemoryFile, name: String) = withContext(Dispatchers.IO) {
        legacy().copyReviewedNote(note, current(owner), name)
    }

    companion object { const val MAX_CHARS = 65_536 }
}
