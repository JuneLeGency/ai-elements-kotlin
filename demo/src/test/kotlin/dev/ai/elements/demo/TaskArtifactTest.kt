package dev.ai.elements.demo

import dev.ai.elements.demo.data.CapabilitySettings
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.harness.ArtifactHandle
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.TaskAttempt
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TaskArtifactTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun scopedAndVerified() = runBlocking {
        val root = folder.root
        var granted = true
        val store = artifactStore(root, "task", "run")
        val tool = PublishArtifact(store) { granted }
        fun args(name: String, value: String) = buildJsonObject { put("filename", name); put("content", value) }
        val html = "<html><body>demo</body></html>"
        for (name in listOf("../x.html", "x.exe", "/x.html"))
            assertTrue(runCatching { tool.execute(args(name, html)) }.isFailure)
        assertTrue(runCatching { tool.execute(args("x.html", "<html>")) }.isFailure)
        repeat(2) { tool.execute(args("x.html", html)) }
        val saved = artifactStore(root, "task", "run").list().single()
        assertEquals(html, store.read(saved.id)!!.decodeToString())
        assertNull(artifactStore(root, "task", "next").read(saved.id))
        assertNull(artifactStore(root, "other", "run").read(saved.id))
        granted = false
        assertTrue(runCatching { tool.execute(args("a.txt", "hello")) }.isFailure)
        root.walk().single { it.extension == "bin" }.writeText("changed")
        assertNull(runCatching { store.read(saved.id) }.getOrNull())
    }

    @Test fun readBackRequiresExactRunAndLiveGrant() = runBlocking {
        val store = artifactStore(folder.root, "task", "first")
        val publish = PublishArtifact(store) { true }
        val key = buildJsonObject { put("filename", "trip.csv") }
        publish.execute(JsonObject(key + ("content" to JsonPrimitive("fare,42"))))
        var granted = true
        val read = ReadArtifact(store) { granted }
        val result = Json.parseToJsonElement(read.execute(key)).jsonObject
        assertEquals("fare,42", result.getValue("content").jsonPrimitive.content)
        assertEquals(store.list().single().sha256, result.getValue("sha256").jsonPrimitive.content)
        val other = ReadArtifact(artifactStore(folder.root, "task", "second")) { true }
        assertTrue(runCatching { other.execute(key) }.isFailure)
        assertTrue(runCatching { read.execute(JsonObject(key + ("path" to JsonPrimitive("other")))) }.isFailure)
        granted = false
        assertTrue(runCatching { read.execute(key) }.isFailure)
    }

    @Test fun interruptedWorkspaceSharesOnlyTheExactCommittedReceipt() {
        val file = ArtifactHandle("file", "text/csv", 8, "abc", 1, "trip.csv")
        val tool = ToolPart("call", "publish_artifact", ToolState.OUTPUT_AVAILABLE, "{}", file.publicationReceipt())
        fun job(call: ToolPart) = AgentTask("task", "chat", "run", "local", "goal", 1, AgentTaskStatus.INTERRUPTED,
            messages = listOf(Message("receipt", Role.ASSISTANT, listOf(call))),
            attempts = listOf(TaskAttempt("run", AgentTaskStatus.INTERRUPTED, 1, reportMessageId = "receipt")))
        assertTrue(job(tool).hasSavedReceipt("run", file))
        assertFalse(job(tool).hasSavedReceipt("another", file))
        for (changed in listOf(file.copy(id = "other"), file.copy(label = "other.csv"),
            file.copy(sha256 = "def"), file.copy(sizeBytes = 9))) {
            assertFalse(job(tool).hasSavedReceipt("run", changed))
        }
        for (invalid in listOf(tool.copy(name = "read_artifact"), tool.copy(preliminary = true),
            tool.copy(state = ToolState.OUTPUT_ERROR), tool.copy(errorText = "lost receipt"))) {
            assertFalse(job(invalid).hasSavedReceipt("run", file))
        }
        assertEquals(R.string.step_read_file, job(tool.copy(name = "read_artifact")).messages.single().stepSummaries().single().label)
    }

    @Test fun reconcileLostReceiptRequiresUniqueBoundIntentAndVerifiedBytes() = runBlocking {
        val body = "fare,42"
        val input = """{"filename":"trip.csv","content":"fare,42"}"""
        val call = ToolPart("call", "publish_artifact", ToolState.OUTPUT_ERROR, input, errorText = "Interrupted")
        fun job(vararg tools: ToolPart) = AgentTask("job", "chat", "run", "local/composed", "goal", 1,
            AgentTaskStatus.INTERRUPTED, messages = listOf(Message("reply", Role.ASSISTANT, tools.toList())),
            attempts = listOf(TaskAttempt("run", AgentTaskStatus.INTERRUPTED, 1, reportMessageId = "reply")))
        val root = folder.root
        val task = job(call)
        val intent = PublicationIntent(root, task)
        val bytes = body.toByteArray()
        val store = artifactStore(root, task.id, task.runId)
        val handle = store.putOnce(bytes, "text/csv", "trip.csv")
        assertNull(intent.reconcile { true }) // A matching filename and bytes alone cannot authorize reuse.
        intent.record("call", "trip.csv", "text/csv", bytes) { true }
        val result = publicationKey(task, task.runId, handle)
        repeat(2) { assertEquals(result, intent.reconcile { true }) }
        assertNull(intent.reconcile { false })
        assertNotEquals(result, publicationKey(task, task.runId, handle.copy(id = "different")))
        for (wrong in listOf(task.copy(conversationId = "another"), task.copy(agent = "other"),
            task.copy(restartable = true), job(call, call.copy(id = "second")),
            job(call.copy(id = "unknown")), job(call.copy(input = input.replace("42", "43"))),
            job(call.copy(state = ToolState.OUTPUT_DENIED)), job(call.copy(errorText = "failed")))) {
            assertNull(PublicationIntent(root, wrong).reconcile { true })
        }
        assertEquals(listOf(handle), store.list())
        root.walk().single { it.name == "${handle.id}.bin" }.writeText("fare,43")
        assertTrue(runCatching { intent.reconcile { true } }.isFailure)
    }

    @Test fun legacyHtmlRequiresOneCompleteUnmaskedBlock() {
        val html = "<!DOCTYPE html>\n<html lang='zh'><body>hello</body></html>"
        val fenced = "```html\n$html\n```"
        assertEquals(html, savedPageCandidate("intro\n```mermaid\na-->b\n```\n$fenced\nend"))
        assertNull(savedPageCandidate("$fenced\n$fenced"))
        assertNull(savedPageCandidate(fenced.dropLast(10)))
        assertNull(savedPageCandidate(fenced.replace("hello", "password=hidden")))
    }

    @Test fun documentsRemainImmutable() = runBlocking {
        val store = artifactStore(folder.root, "task", "one")
        val tool = PublishArtifact(store) { true }
        fun args(name: String, value: String) = buildJsonObject { put("filename", name); put("content", value) }
        for (name in listOf("hello.txt", "中文.md", "table.csv", "data.json")) tool.execute(args(name, "123"))
        assertEquals(4, store.list().size)
        assertTrue(runCatching { tool.execute(args("hello.txt", "different")) }.isFailure)
        assertTrue(runCatching { tool.execute(args("broken.json", "{")) }.isFailure)
        assertEquals("123", store.read(store.list().first { it.label == "hello.txt" }.id)!!.decodeToString())
    }

    @Test fun editIsAllOrNothingAndRequiresUniqueOriginals() {
        fun edit(old: String, new: String) = buildJsonObject { put("old", old); put("new", new) }
        fun patch(vararg edits: JsonObject) = applyArtifactEdits("aa bb cc aa", JsonArray(edits.toList()))
        assertEquals("aa cc dd aa", patch(edit("bb", "cc"), edit("cc", "dd")))
        assertTrue(runCatching { patch(edit("aa", "d")) }.isFailure)
        assertTrue(runCatching { patch(edit("bb", "d"), edit("missing", "")) }.isFailure)
        assertTrue(runCatching { patch(edit("bb", "x"), edit("b c", "y")) }.isFailure)
        assertTrue(runCatching { patch(edit("bb", "bb")) }.isFailure)
    }

    @Test fun revisionsRequireExactOwnerSelectionAndPredecessor() = runBlocking {
        val root = folder.root
        val prior = AgentTask("task", "chat", "first", "agent", "goal", 1,
            messages = listOf(Message("reply", Role.ASSISTANT, listOf(TextPart("text", "saved")))),
            attempts = listOf(TaskAttempt("first", AgentTaskStatus.COMPLETED, 1, reportMessageId = "reply")))
        val files = artifactStore(root, prior.id, prior.runId)
        val selected = files.put("first file".toByteArray(), "text/plain", "a.txt")
        val other = files.put("another".toByteArray(), "text/plain", "b.txt")
        val prompt = "✎ a.txt · v1\nrevise"
        val next = prior.copy(runId = "next", attempts = prior.attempts + TaskAttempt("next", AgentTaskStatus.RUNNING, 2))
        assertTrue(runCatching { revisionSource(root, next, prompt) { true } }.isFailure)
        bindRevision(root, prior, "first", selected, prompt) { true }
        assertTrue(runCatching { bindRevision(root, prior, "first", other, prompt) { true } }.isFailure)
        assertEquals("first file", revisionSource(root, next, prompt) { true }.body)
        for (task in listOf(next.copy(conversationId = "elsewhere"), next.copy(id = "wrong"),
            next.copy(agent = "other"), next.copy(attempts = next.attempts.drop(1)))) {
            assertTrue(runCatching { revisionSource(root, task, prompt) { true } }.isFailure)
        }
        assertTrue(runCatching { revisionSource(root, next, prompt) { false } }.isFailure)
        assertTrue(runCatching { revisionSource(root, next, "$prompt!") { true } }.isFailure)
        files.delete(selected.id)
        assertTrue(runCatching { revisionSource(root, next, prompt) { true } }.isFailure)
    }

    @Test fun pageMetadataIsBoundedAndBundlingIsExplicit() {
        val src = """<html><head><title> 魔方   游戏 </title><script src="https://cdnjs.cloudflare.com/ajax/libs/three.js/r128/three.min.js"></script></head></html>"""
        assertEquals("魔方 游戏", pageTitle(src))
        assertNull(pageTitle("<title>secret=private</title>"))
        assertNull(pageTitle("<title>title\u202Etxt</title>"))
        assertNull(pageTitle("<title>broken"))
        assertTrue(bundlePage(src) { "local" }.contains("<script>\nlocal\n</script>"))
        val other = src.replace("r128", "r129")
        assertEquals(other, bundlePage(other) { error("unexpected dependency") })
    }

    @Test fun selectedOwnerAndVerifiedMetadataGuardPreviewAndExport() = runBlocking {
        val root = folder.root
        val original = AgentTask("task", "chat", "run", "local", "goal", 1, AgentTaskStatus.COMPLETED,
            messages = listOf(Message("result", Role.ASSISTANT, listOf(TextPart("text", "saved")))),
            attempts = listOf(TaskAttempt("run", AgentTaskStatus.COMPLETED, 1, reportMessageId = "result")))
        var live: AgentTask? = original
        var granted = true
        val store = artifactStore(root, original.id, original.runId)
        val handle = store.put("hello".toByteArray(), "text/plain", "doc.txt")
        val docs = TaskDocuments(root, original, "run", { live }, { granted }, { error("not HTML") })
        assertEquals("hello", docs.content(handle))
        val output = java.io.ByteArrayOutputStream()
        docs.export(handle) { output }
        assertEquals("hello", output.toString("UTF-8"))
        suspend fun blocked(candidate: dev.ai.elements.harness.ArtifactHandle = handle) {
            var opened = false
            assertTrue(runCatching { docs.content(candidate) }.isFailure)
            assertTrue(runCatching { docs.export(candidate) { opened = true; output } }.isFailure)
            assertFalse(opened)
        }
        blocked(handle.copy(mediaType = "text/html"))
        blocked(handle.copy(label = "wrong.txt"))
        for (stale in listOf(null, original.copy(id = "other"), original.copy(agent = "other"),
            original.copy(conversationId = "other"), original.copy(attempts = emptyList()),
            original.copy(messages = listOf(original.messages.single().copy(id = "different"))))) {
            live = stale
            blocked()
        }
        live = original
        granted = false
        blocked()
        granted = true
        root.walk().single { it.extension == "bin" }.writeText("wrong")
        blocked()
    }

    @Test fun revocationDuringBundlingPreventsOpeningDestination() = runBlocking {
        val task = AgentTask("task", "chat", "r", "agent", "goal", 1, AgentTaskStatus.COMPLETED,
            messages = listOf(Message("result", Role.ASSISTANT, listOf(TextPart("text", "saved")))),
            attempts = listOf(TaskAttempt("r", AgentTaskStatus.COMPLETED, 1, reportMessageId = "result")))
        val body = """<html><script src="https://cdnjs.cloudflare.com/ajax/libs/three.js/r128/three.min.js"></script></html>"""
        val file = artifactStore(folder.root, task.id, task.runId).put(body.toByteArray(), "text/html", "index.html")
        var granted = true
        val docs = TaskDocuments(folder.root, task, task.runId, { task }, { granted }, { granted = false; "local" })
        var opened = false
        assertTrue(runCatching { docs.export(file) { opened = true; java.io.ByteArrayOutputStream() } }.isFailure)
        assertFalse(granted)
        assertFalse(opened)
    }

    @Test fun noShellOrGeneralWrites() {
        fun tools(enabled: Boolean, scheduled: Boolean) = TaskToolProfile.forWorker("assistant",
            CapabilitySettings(workspaceFiles = enabled), scheduled).policy().allowedTools.orEmpty()
        assertTrue("publish_artifact" in tools(true, false))
        assertTrue("read_artifact" in tools(true, false))
        assertFalse("read_artifact" in tools(false, false))
        assertFalse("read_artifact" in tools(true, true))
        assertFalse("write_file" in tools(true, false))
        assertFalse("publish_artifact" in tools(false, false))
        assertFalse("publish_artifact" in tools(true, true))
    }
}
