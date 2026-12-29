package dev.ai.elements.demo

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.DataPart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.demo.data.CapabilitySettings
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.runSnapshot
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

// Local metadata on the same persisted user turn as its approved excerpts. Never a provider field.
private const val LOCAL = "_demoWorkspace"
private const val BOUND = "workspace-v1:"

@Serializable
internal data class WorkspaceSource(
    val position: Int, val task: String, val run: String, val message: String, val file: String, val digest: String,
)

@Serializable
internal data class WorkspaceBinding(val revision: String, val files: List<WorkspaceSource>)

internal fun DataPart.bindWorkspace(items: List<DraftReference>, revision: String): DataPart {
    val files = items.mapIndexedNotNull { index, item ->
        if (item.key.kind != ReferenceKind.FILE) return@mapIndexedNotNull null
        val key = item.key
        val file = requireNotNull(key.file)
        WorkspaceSource(index, requireNotNull(key.task), requireNotNull(key.run), key.message, file.id, file.sha256)
    }
    require(files.isNotEmpty())
    val binding = Json.encodeToJsonElement(WorkspaceBinding.serializer(), WorkspaceBinding(revision, files))
    return copy(id = id.substringBeforeLast(':') + ":" + BOUND + id.substringAfterLast(':'),
        data = JsonObject(data.jsonObject + (LOCAL to binding)))
}

internal fun DataPart.withoutWorkspaceBinding(): DataPart {
    val obj = data as? JsonObject ?: return this
    return if (LOCAL in obj) copy(data = JsonObject(obj - LOCAL)) else this
}

internal fun DataPart.workspaceBinding(settings: CapabilitySettings): WorkspaceBinding? {
    val local = (data as? JsonObject)?.get(LOCAL)
    if (local == null && !id.contains(":$BOUND")) return null
    val binding = Json.decodeFromJsonElement(WorkspaceBinding.serializer(), requireNotNull(local))
    check(settings.workspaceFiles && settings.workspaceRevision == binding.revision) { "Workspace authorization changed" }
    check(binding.files.size in 1..MAX_REFERENCES && binding.files.distinctBy { it.position }.size == binding.files.size)
    return binding
}

private fun Message.selectedSources() = parts.filterIsInstance<DataPart>().filter {
    it.name == DataPart.MODEL_CONTEXT && it.id.startsWith(CONTEXT_PREFIX)
}

internal fun AgentTask.workspaceGrantValid(settings: CapabilitySettings): Boolean {
    val user = messages.lastOrNull { it.role == Role.USER } ?: return true
    // This gate runs on streaming events. Decode the complete binding only at dispatch.
    return user.parts.all { part ->
        if (part !is DataPart || part.name != DataPart.MODEL_CONTEXT || !part.id.startsWith(CONTEXT_PREFIX)) true
        else {
            val local = (part.data as? JsonObject)?.get(LOCAL)
            if (local == null) !part.id.contains(":$BOUND")
            else settings.workspaceFiles &&
                ((local as? JsonObject)?.get("revision") as? JsonPrimitive)?.contentOrNull == settings.workspaceRevision
        }
    }
}

/** Re-read immutable files at dispatch. Never silently substitute a newer attempt or re-run its producer. */
internal suspend fun android.content.Context.checkWorkspaceSources(task: AgentTask, request: Message?, recipient: String) {
    val parts = request?.selectedSources().orEmpty()
    if (parts.isEmpty()) return
    val app = applicationContext as DemoApplication
    for (part in parts) app.verifySelection(task, part, recipient)
}

private suspend fun DemoApplication.verifySelection(task: AgentTask, part: DataPart, recipient: String) {
    val binding = part.workspaceBinding(agents.settings.value) ?: return
    check(part.id.startsWith("$CONTEXT_PREFIX$recipient:$BOUND"))
    val entries = Json.parseToJsonElement(part.data.jsonObject.getValue("value").jsonPrimitive.content).jsonArray
    check(entries.indices.filter { entries[it].jsonObject["type"]?.jsonPrimitive?.content == "FILE" } ==
        binding.files.map { it.position })
    personalAutomation.awaitReportHistory()
    for (pin in binding.files) {
        check(pin.task != task.id)
        val source = tasks.tasks.value.single { it.id == pin.task && it.conversationId == task.conversationId }
        check(runtime.sharesWithRecipient(source, recipient) && runtime.hasParentGrant(source))
        val reply = checkNotNull(source.runSnapshot(pin.run)).messages.single()
        check(reply.id == pin.message)
        val report = personalAutomation.reports.value.single {
            it.conversationId == task.conversationId && it.taskId == pin.task && it.runId == pin.run
        }
        val docs = documentsFor(source, pin.run)
        val file = docs.list().single { it.id == pin.file && it.sha256 == pin.digest }
        check(report.status == AgentTaskStatus.COMPLETED || report.status == AgentTaskStatus.INTERRUPTED &&
            (source.hasSavedReceipt(pin.run, file) || report.recoveredPublication == publicationKey(source, pin.run, file)))
        val excerpt = entries[pin.position].jsonObject.getValue("excerpt").jsonPrimitive.content
        check(referenceText(docs.sourceText(file)) == excerpt) { "Workspace excerpt changed" }
        check(runtime.sharesWithRecipient(source, recipient) && part.workspaceBinding(agents.settings.value) != null)
    }
}
