package dev.ai.elements.demo

import dev.ai.elements.a2a.AgentTarget
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.demo.data.CapabilitySettings
import dev.ai.elements.harness.ConversationSearch
import dev.ai.elements.harness.withToolLoopDetection
import dev.ai.elements.harness.runtime.TaskPolicy

internal data class RemoteReference(val endpoint: String, val taskId: String, val contextId: String)

/** The opaque key is bound at submit time. Skill matching is based on the peer's A2A card. */
internal data class TaskDevice(val key: String, val endpoint: String, val label: String, val target: AgentTarget?)

/** Host policy for the sample roles. Other apps choose their own capabilities and leases. */
internal class TaskToolProfile private constructor(
    val groups: Set<String>,
    private val allowed: Set<String>,
    private val leases: Set<String>,
    private val unattended: Boolean,
) {
    fun policy() = TaskPolicy(
        resources = leases,
        timeoutMillis = 30 * 60_000L,
        maxToolCalls = 64,
        maxTokens = 100_000,
        maxTaskMillis = 90 * 60_000L,
        maxTaskToolCalls = 128,
        maxTaskTokens = 200_000,
        allowedTools = allowed,
        allowLocalRestart = !unattended,
        readOnlyTools = setOf("calculate", "read_artifact", "read_file", "list_directory", "search_files", "find_files", "file_info"),
    )

    companion object {
        fun forWorker(
            role: String, settings: CapabilitySettings, scheduled: Boolean,
            searchGrant: String? = null, readingGrant: String? = null, historyGranted: Boolean = false,
        ): TaskToolProfile {
            val groups = mutableSetOf("role")
            val tools = mutableSetOf<String>()
            val resources = mutableSetOf<String>()
            fun include(group: String, vararg names: String) {
                groups.add(group)
                tools.addAll(names)
            }
            if (settings.builtinTools) {
                include("builtin", "get_current_time", "calculate")
                // The unattended approver explicitly denies changes, including clipboard writes.
                if (role == "assistant") tools.add("copy_to_clipboard")
            }
            if (!scheduled) include("questions", "ask_user_question")
            if (!scheduled && searchGrant != null) {
                require(searchGrant == settings.search.taskGrant && role in setOf("assistant", "researcher")) {
                    "Search authorization changed. Submit a new task to use current settings."
                }
                include("search", "web_search")
            }
            if (!scheduled && readingGrant != null) {
                require(readingGrant == settings.research.taskGrant && role in setOf("assistant", "researcher")) {
                    "Reading authorization changed. Submit a new task to use current settings."
                }
                if (settings.research.web) include("reading", "web_fetch")
                if (settings.research.guides) include("reading", "search_knowledge")
            }
            if (!scheduled && historyGranted && settings.taskHistorySearch && role in setOf("assistant", "researcher")) {
                include("history", ConversationSearch.TOOL_NAME)
            }
            if (settings.planning) {
                include("planning", "write_plan", "read_plan", "add_task", "update_task_status", "update_task_statuses", "remove_task")
            }
            if (settings.memory) {
                include("memory", "read_memory", "search_memory")
                if (!scheduled) tools.addAll(listOf("write_memory", "delete_memory"))
            }
            if (!scheduled && settings.workspaceFiles && role == "assistant") include("artifacts", "publish_artifact", "read_artifact")
            if (!scheduled && settings.workspaceFiles && role in setOf("researcher", "writer")) {
                include("files", "read_file", "list_directory", "search_files", "find_files", "file_info")
                resources.add("workspace:demo")
                if (role == "writer") tools.addAll(listOf("write_file", "edit_file", "create_directory"))
            }
            if (!scheduled && role == "researcher" && settings.webBrowser) {
                include("browser", "navigate", "snapshot", "get_text", "screenshot", "scroll", "wait_for")
                resources.add("browser:demo")
            }
            if (!scheduled && role == "assistant" && settings.deviceTools) {
                include("device", "get_device_info")
            }
            return TaskToolProfile(groups, tools, resources, scheduled)
        }
    }
}

// Polls, interactive tools and remote agents keep their own limits. Changing results signal progress.
internal fun ChatBackend.withTaskLoopDetection() = withToolLoopDetection(
    repeatedCallThreshold = null,
    alternatingCallsThreshold = null,
    tools = setOf("calculate", "read_artifact", "read_file", "list_directory", "search_files", "find_files", "file_info", "search_knowledge"),
)
