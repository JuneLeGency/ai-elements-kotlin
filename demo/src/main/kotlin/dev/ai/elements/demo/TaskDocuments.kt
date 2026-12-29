package dev.ai.elements.demo

import android.net.Uri
import dev.ai.elements.harness.ArtifactHandle
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.runSnapshot
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Bound once to a delivered turn. A different task, provider or message cannot reuse this view. */
internal class TaskDocuments(
    private val root: File,
    task: AgentTask,
    val run: String,
    private val current: () -> AgentTask?,
    private val permitted: (AgentTask) -> Boolean,
    private val script: () -> String,
) {
    private val owner = task.conversationId
    private val id = task.id
    private val agent = task.agent
    private val reply = task.runSnapshot(run)?.messages?.singleOrNull()?.id

    fun allowed(): Boolean {
        val live = current() ?: return false
        return reply != null && live.conversationId == owner && live.id == id && live.agent == agent &&
            live.runSnapshot(run)?.messages?.singleOrNull()?.id == reply && permitted(live)
    }

    private val store by lazy { artifactStore(root, id, run) }

    suspend fun list() = withContext(Dispatchers.IO) { store.list(::allowed) }

    data class Base(val run: String, val file: ArtifactHandle)

    suspend fun previous(): Base? = withContext(Dispatchers.IO) {
        check(allowed())
        val live = requireNotNull(current())
        val prompt = live.runSnapshot(run)?.goal ?: return@withContext null
        if (!prompt.isRevisionRequest() || live.attempts.firstOrNull()?.runId == run) return@withContext null
        revisionSource(root, live, prompt, run, ::allowed).let { Base(it.run, it.file) }
    }

    suspend fun saveSource() = withContext(Dispatchers.IO) {
        check(allowed())
        val text = current()?.runSnapshot(run)?.messages?.singleOrNull()?.text
        val page = requireNotNull(savedPageCandidate(text.orEmpty()))
        PublishArtifact(store, authorized = ::allowed).execute(buildJsonObject {
            put("filename", "index.html")
            put("content", page)
        })
        store.list(::allowed)
    }

    private suspend fun verified(file: ArtifactHandle): String {
        check(store.list(::allowed).singleOrNull { it.id == file.id } == file)
        return requireNotNull(store.read(file.id, ::allowed)).decodeToString()
    }

    /** The selected source, not the offline viewer's injected runtime or licence. */
    suspend fun sourceText(file: ArtifactHandle) = withContext(Dispatchers.IO) {
        verified(file).also { check(allowed()) }
    }

    suspend fun title(file: ArtifactHandle) = withContext(Dispatchers.IO) {
        pageTitle(verified(file)).also { check(allowed()) }
    }

    suspend fun content(file: ArtifactHandle) = withContext(Dispatchers.IO) {
        val body = verified(file)
        val result = if (file.mediaType == "text/html") bundlePage(body, script) else body
        check(allowed())
        result
    }

    /** Never open a destination until the entire source has been verified and prepared. */
    suspend fun export(file: ArtifactHandle, destination: () -> OutputStream) = withContext(Dispatchers.IO) {
        val bytes = content(file).toByteArray()
        check(allowed())
        destination().use {
            check(allowed())
            it.write(bytes)
        }
    }
}

internal fun DemoApplication.documentsFor(task: AgentTask, run: String): TaskDocuments {
    val id = task.id
    return TaskDocuments(filesDir, task, run,
        current = { tasks.tasks.value.singleOrNull { it.id == id } },
        permitted = { agents.settings.value.workspaceFiles && runtime.hasParentGrant(it) },
        script = {
            val license = assets.open("licenses/Three-r128.txt").bufferedReader().use { it.readText() }
            val js = assets.open("three-r128.min.js").bufferedReader().use { it.readText() }
            "/*\n$license\n*/\n$js"
        })
}

internal suspend fun DemoApplication.exportCopy(documents: TaskDocuments, file: ArtifactHandle, uri: Uri) {
    require(uri.scheme == "content")
    documents.export(file) { requireNotNull(contentResolver.openOutputStream(uri, "wt")) }
}
