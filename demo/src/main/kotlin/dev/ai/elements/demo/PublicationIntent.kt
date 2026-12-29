package dev.ai.elements.demo

import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.harness.ArtifactHandle
import dev.ai.elements.harness.FileArtifactStore
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.runSnapshot
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

private fun digest(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

private fun fingerprint(vararg fields: String): String =
    digest(JsonArray(fields.map(::JsonPrimitive)).toString().toByteArray())

/** A task-scoped write-ahead fingerprint. Neither the body nor the credential is copied. */
internal class PublicationIntent(root: File, private val task: AgentTask) {
    private val intents = FileArtifactStore(artifactRoot(root, task.id).resolve("intents"),
        task.runId, maxArtifactBytes = 64, maxTotalBytes = 64 * 64L, maxArtifacts = 64)
    private val files = artifactStore(root, task.id, task.runId)

    private fun expected(call: String, label: String, type: String, bytes: ByteArray) =
        fingerprint(task.conversationId, task.agent, task.id, task.runId, call, label, type, digest(bytes)).toByteArray()

    suspend fun record(call: String, label: String, type: String, bytes: ByteArray, allowed: () -> Boolean) {
        require(call.isNotBlank())
        intents.putOnce(expected(call, label, type, bytes), "text/plain", fingerprint(call), allowed)
    }

    /** Reconcile only a single unfinished create, never edits, denied writes or incomplete arguments. */
    suspend fun reconcile(allowed: () -> Boolean): String? {
        if (task.status != AgentTaskStatus.INTERRUPTED || task.restartable || !allowed()) return null
        val snapshot = task.runSnapshot(task.runId) ?: return null
        if (snapshot.status != task.status || snapshot.goal.isRevisionRequest()) return null
        val reply = snapshot.messages.singleOrNull() ?: return null
        val tools = reply.parts.filterIsInstance<ToolPart>()
        val call = tools.singleOrNull { it.name == "publish_artifact" } ?: return null
        if (call.id.isBlank() || tools.count { it.id == call.id } != 1 || call.preliminary ||
            call.state != ToolState.OUTPUT_ERROR || call.output != null || call.errorText != "Interrupted") return null
        val args = Json.parseToJsonElement(call.input).jsonObject
        if (args.keys != setOf("filename", "content")) return null
        val name = args.getValue("filename").jsonPrimitive.takeIf { it.isString }?.content ?: return null
        val bytes = args.getValue("content").jsonPrimitive.takeIf { it.isString }?.content?.toByteArray() ?: return null
        val proof = intents.list(allowed).singleOrNull { it.label == fingerprint(call.id) } ?: return null
        val file = files.list(allowed).singleOrNull() ?: return null
        if (file.label != name || file.sizeBytes != bytes.size.toLong()) return null
        if (!intents.read(proof.id, allowed).contentEquals(expected(call.id, name, file.mediaType, bytes))) return null
        if (!files.read(file.id, allowed).contentEquals(bytes) || !allowed()) return null
        return publicationKey(task, task.runId, file)
    }
}

internal fun publicationKey(task: AgentTask, run: String, file: ArtifactHandle): String =
    fingerprint(task.conversationId, task.agent, task.id, run, file.id, file.sha256, file.mediaType,
        file.sizeBytes.toString(), file.createdAt.toString(), file.label.orEmpty())

internal fun DemoApplication.publicationAllowed(task: AgentTask): Boolean =
    agents.settings.value.workspaceFiles && runtime.hasParentGrant(task) && personalAutomation.permitsChat(task) &&
        tasks.tasks.value.singleOrNull { it.id == task.id }?.let {
            it.runId == task.runId && it.agent == task.agent && it.conversationId == task.conversationId &&
                it.status == AgentTaskStatus.INTERRUPTED && it.messages == task.messages
        } == true

/** Runs during terminal report delivery, independent of a mounted screen or a model request. */
internal suspend fun DemoApplication.reconcilePublication(task: AgentTask): String? {
    if (task.status != AgentTaskStatus.INTERRUPTED || task.restartable || "/composed" !in task.agent) return null
    return try {
        withContext(Dispatchers.IO) {
            PublicationIntent(filesDir, task).reconcile { publicationAllowed(task) }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // No additional access on invalid evidence. The interrupted task must still be delivered.
        null
    }
}
