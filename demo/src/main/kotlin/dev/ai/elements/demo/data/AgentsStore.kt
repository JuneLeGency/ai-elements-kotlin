package dev.ai.elements.demo.data

import android.content.Context
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A sub-agent the chat can delegate to with `delegate_task`: its own
 * instructions on a provider ([providerId], or the chat's provider when null).
 */
@Serializable
data class SubAgentDef(
    val id: String,
    val name: String,
    val description: String,
    val instructions: String,
    val providerId: String? = null,
    val enabled: Boolean = true,
)

/** A remote A2A agent the chat can delegate to (its card supplies name and skills). */
@Serializable
data class RemoteAgentDef(
    val id: String,
    val url: String,
    val enabled: Boolean = true,
    /** Cached from the agent card, for display while offline. */
    val name: String = "",
    val description: String = "",
)

/** Per-profile consent for an extra billed model request, including a revocation generation. */
@Serializable
data class BackgroundReadGrant(val enabled: Boolean, val revision: String)

/** The notebook itself and read-only delegation have separate revocation generations. */
@Serializable
data class NotebookAccess(
    val enabled: Boolean = true,
    val shareMain: Boolean = false,
    val revision: String = "initial",
    val shareRevision: String = "",
)

/** What the chat agent may use besides its provider: skills, MCP servers (see McpServerStore), agents. */
@Serializable
data class CapabilitySettings(
    val builtinTools: Boolean = true,
    /** Run the in-app agent on JetBrains Koog (ai-elements-koog) instead of the built-in loop. */
    val koogRuntime: Boolean = false,
    /** In-app harness: workspace files, a Linux sandbox shell, persistent memory and task planning. */
    val workspaceFiles: Boolean = true,
    val sandboxShell: Boolean = true,
    val memory: Boolean = true,
    val memoryRevision: String = "",
    val notebooks: Map<String, NotebookAccess> = emptyMap(),
    val planning: Boolean = true,
    val webBrowser: Boolean = true,
    val search: SearchSettings = SearchSettings(),
    val research: ResearchSettings = ResearchSettings(),
    val deviceTools: Boolean = true,
    val speech: Boolean = true,
    val scheduledTasks: Boolean = true,
    val skillsEnabled: Boolean = true,
    val disabledSkills: Set<String> = emptySet(),
    val mcpEnabled: Boolean = true,
    val subAgents: List<SubAgentDef> = DefaultSubAgents,
    val remoteAgents: List<RemoteAgentDef> = DefaultRemoteAgents,
    val toolSteps: Boolean = false,
    val toolStepsRevision: String = "",
    val backgroundReads: Map<String, BackgroundReadGrant> = emptyMap(),
    val onlineOwner: String = "",
    val onlineRevision: String = "",
    val limitHistory: Boolean = false,
    val compactToolOutputs: Boolean = false,
    val historySearch: Boolean = false,
    val taskHistorySearch: Boolean = false,
    val historyRevision: String = "",
    val taskHistoryRevision: String = "",
    val fallback: ModelFallback = ModelFallback(),
    val spending: Map<String, TaskSpendSettings> = emptyMap(),
    val workspaceRevision: String = "",
)

val DefaultSubAgents = listOf(
    SubAgentDef(
        id = "researcher",
        name = "researcher",
        description = "Researches a question step by step and reports concise findings.",
        instructions = "You are a careful researcher. Work through the task, use tools when they help, and report concise findings with the key facts first.",
    ),
    SubAgentDef(
        id = "writer",
        name = "writer",
        description = "Turns notes or findings into polished prose, release notes or diagrams.",
        instructions = "You are a precise writer. Load a matching skill before writing when one fits the task.",
    ),
)

/** The bundled server's A2A agent (`server/a2a_agent.py`); `10.0.2.2` is the emulator's host alias. */
val DefaultRemoteAgents = listOf(RemoteAgentDef("research-a2a", "http://10.0.2.2:8788", name = "Research agent"))

/** Persists [CapabilitySettings] as JSON in SharedPreferences. */
class AgentsStore(context: Context) {
    private val prefs = context.getSharedPreferences("ai_elements_capabilities", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _settings = MutableStateFlow(
        prefs.getString(KEY, null)?.let { runCatching { json.decodeFromString(CapabilitySettings.serializer(), it) }.getOrNull() } ?: CapabilitySettings(),
    )
    val settings: StateFlow<CapabilitySettings> = _settings.asStateFlow()

    private fun versioned(previous: CapabilitySettings, proposed: CapabilitySettings) =
        proposed.copy(
            onlineRevision = if (proposed.onlineOwner == previous.onlineOwner) previous.onlineRevision
                else UUID.randomUUID().toString(),
            spending = proposed.spending.mapValues { (profile, value) ->
                if (previous.spending[profile] == value) value else value.copy(revision = UUID.randomUUID().toString())
            },
            fallback = if (previous.fallback == proposed.fallback) previous.fallback
                else proposed.fallback.copy(revision = UUID.randomUUID().toString()),
            backgroundReads = if (proposed.toolSteps) proposed.backgroundReads else emptyMap(),
            notebooks = if (proposed.memory) proposed.notebooks else proposed.notebooks.mapValues { (_, access) ->
                access.copy(shareMain = false, shareRevision = "")
            },
            workspaceRevision = if (proposed.workspaceFiles == previous.workspaceFiles) previous.workspaceRevision
                else UUID.randomUUID().toString(),
            memoryRevision = if (proposed.memory == previous.memory) previous.memoryRevision
                else UUID.randomUUID().toString(),
            toolStepsRevision = if (proposed.toolSteps == previous.toolSteps) previous.toolStepsRevision
                else UUID.randomUUID().toString(),
            historyRevision = if (proposed.historySearch == previous.historySearch) previous.historyRevision
                else UUID.randomUUID().toString(),
            taskHistoryRevision = if (proposed.taskHistorySearch == previous.taskHistorySearch) previous.taskHistoryRevision
                else UUID.randomUUID().toString(),
            search = if (proposed.search == previous.search) previous.search else
                proposed.search.copy(revision = java.util.UUID.randomUUID().toString()),
            research = if (proposed.research == previous.research) previous.research else
                proposed.research.copy(revision = java.util.UUID.randomUUID().toString()),
        )

    @Synchronized
    fun update(transform: (CapabilitySettings) -> CapabilitySettings) {
        val previous = _settings.value
        val next = versioned(previous, transform(previous))
        // A collector can immediately open another store (e.g. for a background run).
        // SharedPreferences.apply updates its in-process snapshot before returning.
        prefs.edit().putString(KEY, json.encodeToString(CapabilitySettings.serializer(), next)).apply()
        _settings.value = next
    }

    /** Publish a complete policy only after the durable write. A stale editor cannot restore revoked access. */
    suspend fun saveResearch(expected: ResearchSettings, next: ResearchSettings): Boolean =
        savePolicy { if (it.research == expected) it.copy(research = next) else null }

    suspend fun saveSearch(expected: SearchSettings, next: SearchSettings): Boolean =
        savePolicy { if (it.search == expected) it.copy(search = next) else null }

    suspend fun saveSpending(profile: String, expected: TaskSpendSettings?, next: TaskSpendSettings?): Boolean =
        savePolicy {
            if (it.spending[profile] != expected) null else it.copy(
                spending = if (next == null) it.spending - profile else it.spending + (profile to next),
            )
        }

    suspend fun saveFallback(expected: ModelFallback, next: ModelFallback): Boolean =
        savePolicy { if (it.fallback == expected) it.copy(fallback = next) else null }

    suspend fun saveOnlineOwner(expected: CapabilitySettings, owner: String): Boolean = savePolicy { current ->
        if (current.onlineRevision != expected.onlineRevision || current.onlineOwner != expected.onlineOwner ||
            (owner.isNotEmpty() && current.spending != expected.spending)) null else current.copy(onlineOwner = owner)
    }

    suspend fun saveBackgroundReads(expected: CapabilitySettings, owner: String, enabled: Boolean): Boolean =
        savePolicy { current ->
            if (!current.toolSteps || current.toolStepsRevision != expected.toolStepsRevision ||
                current.backgroundReads[owner] != expected.backgroundReads[owner]
            ) null else current.copy(
                backgroundReads = current.backgroundReads + (owner to BackgroundReadGrant(enabled, UUID.randomUUID().toString())),
            )
        }

    suspend fun saveWorkspace(expected: CapabilitySettings, enabled: Boolean) = savePolicy {
        if (it.workspaceRevision == expected.workspaceRevision && it.workspaceFiles == expected.workspaceFiles)
            it.copy(workspaceFiles = enabled) else null
    }

    suspend fun saveMemory(expected: CapabilitySettings, enabled: Boolean): Boolean =
        savePolicy { if (it.memoryRevision == expected.memoryRevision) it.copy(memory = enabled) else null }

    suspend fun saveNotebook(
        expected: CapabilitySettings, owner: String, enabled: Boolean, shareMain: Boolean,
    ): Boolean = savePolicy { current ->
        if (!current.memory || current.memoryRevision != expected.memoryRevision ||
            current.notebooks[owner] != expected.notebooks[owner] || owner.isBlank() || shareMain && !enabled
        ) return@savePolicy null
        val old = current.notebooks[owner] ?: NotebookAccess()
        val next = NotebookAccess(
            enabled, shareMain,
            if (enabled == old.enabled) old.revision else UUID.randomUUID().toString(),
            if (shareMain == old.shareMain) old.shareRevision else UUID.randomUUID().toString(),
        )
        current.copy(notebooks = current.notebooks + (owner to next))
    }

    suspend fun saveToolSteps(expected: CapabilitySettings, enabled: Boolean): Boolean =
        savePolicy {
            if (it.toolStepsRevision == expected.toolStepsRevision) it.copy(toolSteps = enabled) else null
        }

    suspend fun saveHistory(expected: CapabilitySettings, tasks: Boolean, enabled: Boolean): Boolean =
        savePolicy { current ->
            if (tasks) {
                if (current.taskHistoryRevision == expected.taskHistoryRevision) current.copy(taskHistorySearch = enabled) else null
            } else {
                if (current.historyRevision == expected.historyRevision) current.copy(historySearch = enabled) else null
            }
        }

    private suspend fun savePolicy(change: (CapabilitySettings) -> CapabilitySettings?): Boolean = withContext(Dispatchers.IO) {
        synchronized(this@AgentsStore) {
            val current = _settings.value
            val proposed = change(current) ?: return@synchronized false
            if (proposed == current) return@synchronized true
            val updated = versioned(current, proposed)
            val saved = prefs.edit().putString(KEY, json.encodeToString(CapabilitySettings.serializer(), updated)).commit()
            if (saved) {
                _settings.value = updated
            } else {
                // commit() updates the process-local preferences even if the disk write fails.
                prefs.edit().putString(KEY, json.encodeToString(CapabilitySettings.serializer(), current)).apply()
            }
            saved
        }
    }

    private companion object {
        const val KEY = "settings"
    }
}
