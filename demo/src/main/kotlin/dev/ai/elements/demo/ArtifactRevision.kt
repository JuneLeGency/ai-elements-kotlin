package dev.ai.elements.demo

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.harness.ArtifactHandle
import dev.ai.elements.harness.FileArtifactStore
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.runSnapshot
import java.io.File
import kotlinx.serialization.json.*

internal fun applyArtifactEdits(original: String, edits: JsonArray): String {
    require(edits.size in 1..32)
    val changes = edits.map { entry ->
        fun field(key: String) = entry.jsonObject.getValue(key).jsonPrimitive.let { require(it.isString); it.content }
        val old = field("old")
        val replacement = field("new")
        val index = original.indexOf(old)
        require(old.isNotEmpty() && index >= 0 && original.indexOf(old, index + 1) < 0) {
            "Each old text must occur exactly once in the original. Use a longer exact anchor."
        }
        Triple(index, index + old.length, replacement)
    }.sortedBy { it.first }
    return buildString {
        var cursor = 0
        for ((start, end, replacement) in changes) {
            require(start >= cursor) { "Overlapping edits" }
            require(length + replacement.length <= 524288)
            append(original, cursor, start)
            append(replacement)
            cursor = end
        }
        append(original, cursor, original.length)
    }.also { require(it != original) { "No change" } }
}

internal class ReviseArtifact(
    private val original: String,
    private val label: String,
    private val publish: AgentTool,
) : AgentTool by publish {
    override val description = "Publish a new version of the selected file. Supply exact, non-overlapping replacements against the original. Include surrounding text to make each old string unique."
    override val parameters = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("edits") {
                put("type", "array")
                putJsonObject("items") {
                    put("type", "object")
                    putJsonObject("properties") {
                        for (key in listOf("old", "new")) putJsonObject(key) { put("type", "string") }
                    }
                    putJsonArray("required") { add("old"); add("new") }
                }
            }
        }
        putJsonArray("required") { add("edits") }
    }
    override suspend fun execute(arguments: JsonObject): String {
        val next = applyArtifactEdits(original, arguments.getValue("edits").jsonArray)
        return publish.execute(buildJsonObject { put("filename", label); put("content", next) })
    }
}

private const val REVISION_PREFIX = "✎ "
internal fun String.isRevisionRequest() = startsWith(REVISION_PREFIX) && '\n' in this &&
    substringBefore('\n').substringAfterLast(" · v", "").toIntOrNull()?.let { it > 0 } == true

// A prompt by itself never grants file access. Only a selection made on a file card has a binding.
private fun links(root: File, task: AgentTask, parent: String, prompt: String) =
    FileArtifactStore(artifactRoot(root, task.id).resolve("links"),
        JsonArray(listOf(task.conversationId, task.agent, parent, prompt).map { JsonPrimitive(it) }).toString(),
        maxArtifactBytes = 4096, maxTotalBytes = 4096, maxArtifacts = 1)

internal suspend fun DemoApplication.requestRevision(
    task: AgentTask, sourceRun: String, file: ArtifactHandle, instruction: String,
): Boolean {
    val index = task.attempts.indexOfFirst { it.runId == sourceRun }
    require(index >= 0 && instruction.isNotBlank() && instruction.length <= 2000)
    val prompt = "$REVISION_PREFIX${file.label} · v${index + 1}\n${instruction.trim()}"
    val allowed = {
        agents.settings.value.workspaceFiles && runtime.coordinates(task) && runtime.hasParentGrant(task) &&
            tasks.tasks.value.any { it.id == task.id && it.runId == task.runId && it.agent == task.agent &&
                it.conversationId == task.conversationId && it.status == dev.ai.elements.core.chat.AgentTaskStatus.COMPLETED }
    }
    bindRevision(filesDir, task, sourceRun, file, prompt, allowed)
    return allowed() && runtime.router.followUp(task.conversationId, task.id, task.runId, prompt)
}

internal suspend fun bindRevision(
    filesDir: File, task: AgentTask, sourceRun: String, file: ArtifactHandle, prompt: String, allowed: () -> Boolean,
) {
    require(task.runSnapshot(sourceRun) != null && file.sizeBytes <= 65536)
    val source = artifactStore(filesDir, task.id, sourceRun)
    check(source.list(allowed).singleOrNull { it.id == file.id } == file && source.read(file.id, allowed) != null)
    val binding = links(filesDir, task, task.runId, prompt)
    val record = listOf(sourceRun, file.id, file.sha256).joinToString("\n").toByteArray()
    val handle = binding.list(allowed).singleOrNull() ?: binding.put(record, "text/plain", stillAuthorized = allowed)
    check(binding.read(handle.id, allowed).contentEquals(record))
}

internal data class RevisionSource(val run: String, val file: ArtifactHandle, val body: String)

internal suspend fun revisionSource(
    root: File, task: AgentTask, prompt: String, target: String = task.runId, allowed: () -> Boolean,
): RevisionSource {
    val index = task.attempts.indexOfFirst { it.runId == target }
    require(index > 0)
    val parent = task.attempts[index - 1]
    val binding = links(root, task, parent.runId, prompt)
    val handle = binding.list(allowed).single()
    val (run, id, hash) = requireNotNull(binding.read(handle.id, allowed)).decodeToString().split('\n')
    require(task.runSnapshot(run) != null)
    val source = artifactStore(root, task.id, run)
    val file = source.list(allowed).single { it.id == id && it.sha256 == hash && it.sizeBytes <= 65536 }
    return RevisionSource(run, file, requireNotNull(source.read(file.id, allowed)).decodeToString())
}
