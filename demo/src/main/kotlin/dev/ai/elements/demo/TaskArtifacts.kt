package dev.ai.elements.demo

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.harness.ArtifactStore
import dev.ai.elements.harness.FileArtifactStore
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

internal fun artifactRoot(root: File, task: String): File {
    require(task.isNotBlank())
    val key = MessageDigest.getInstance("SHA-256").digest(task.toByteArray()).joinToString("") { "%02x".format(it) }
    return root.resolve("artifacts").resolve(key)
}

internal fun artifactStore(root: File, task: String, run: String) =
    FileArtifactStore(artifactRoot(root, task), run, maxArtifactBytes = 524288, maxTotalBytes = 2097152, maxArtifacts = 8)

/** Titles are display hints only. Never load the document or follow references for metadata. */
internal fun pageTitle(html: String): String? {
    val title = Regex("""(?is)<title\s*>([^<]{1,160})</title\s*>""")
        .find(html.take(16384))?.groupValues?.get(1)?.trim()?.replace(Regex("""\s+"""), " ") ?: return null
    return title.takeIf { it.isNotBlank() && maskText(it) == it && !Regex("""[\p{Cc}\p{Cf}]""").containsMatchIn(it) }
}

internal fun bundlePage(html: String, localScript: () -> String): String {
    val dependency = Regex("""(?i)<script\s+src=["']https://cdnjs\.cloudflare\.com/ajax/libs/three\.js/r128/three\.min\.js["']\s*>\s*</script>""")
    val match = dependency.find(html) ?: return html
    return html.replaceRange(match.range, "<script>\n${localScript()}\n</script>")
}

internal fun savedPageCandidate(text: String): String? {
    if (text.length > 524288) return null
    val match = Regex("""(?ims)^```html[ \t]*\r?\n(.*?)^\s*```[ \t]*\r?$""")
        .findAll(text).singleOrNull() ?: return null
    val code = match.groupValues[1].trim()
    return code.takeIf { completePage(it) && maskText(it) == it }
}

private fun completePage(text: String) =
    Regex("""(?is)\s*(?:<!doctype html>\s*)?<html\b[^>]*>.*</html>\s*""").matches(text)

internal const val ARTIFACT_GUIDE =
    "For requests to create a file, web page, or playable game, deliver via publish_artifact, then briefly describe the controls. " +
    "Do not paste source into chat. For games create one touch-friendly HTML file with a viewport meta tag and inline CSS and JS. " +
    "Preview is offline. Only Three.js r128 is bundled: use <script src=\"https://cdnjs.cloudflare.com/ajax/libs/three.js/r128/three.min.js\"></script> for THREE. No imports or other dependencies."

/** Create-only. The host selects the store. Model-supplied names are labels, never paths. */
internal class PublishArtifact(private val store: ArtifactStore, private val authorized: () -> Boolean) : AgentTool {
    override val name = "publish_artifact"
    override val description = "Create a new file in this run's private sandbox. Supports html, txt, md, csv and json. Never overwrites files."
    override val parameters = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            for (field in listOf("filename", "content")) putJsonObject(field) { put("type", "string") }
        }
        putJsonArray("required") { add("filename"); add("content") }
        put("additionalProperties", false)
    }

    override suspend fun execute(arguments: JsonObject): String = gate.withLock {
        val label = arguments.getValue("filename").jsonPrimitive.content
        require(Regex("""[\p{L}\p{N}_ -]{1,80}\.[A-Za-z]{2,4}""").matches(label)) { "Use a simple filename with an extension" }
        val content = arguments.getValue("content").jsonPrimitive.let { require(it.isString); it.content }
        require(content.isNotBlank() && content.length <= 524288)
        val type = when (label.substringAfterLast('.').lowercase()) {
            "html" -> {
                require(completePage(content)) { "Complete HTML required" }
                "text/html"
            }
            "md" -> "text/markdown"
            "csv" -> "text/csv"
            "txt" -> "text/plain"
            "json" -> { Json.parseToJsonElement(content).let { "application/json" } }
            else -> error("Unsupported file type")
        }
        val bytes = content.toByteArray()
        val prior = store.list(authorized).singleOrNull { it.label == label }
        val handle = prior ?: store.put(bytes, type, label, authorized)
        check(store.read(handle.id, authorized).contentEquals(bytes)) { "Cannot verify file or name already used" }
        "Saved and verified $label (${handle.sizeBytes} bytes)"
    }

    private companion object { val gate = Mutex() }
}
