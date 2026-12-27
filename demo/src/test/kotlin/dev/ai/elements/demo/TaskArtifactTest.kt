package dev.ai.elements.demo

import dev.ai.elements.demo.data.CapabilitySettings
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

    @Test fun noShellOrGeneralWrites() {
        fun tools(enabled: Boolean, scheduled: Boolean) = TaskToolProfile.forWorker("assistant",
            CapabilitySettings(workspaceFiles = enabled), scheduled).policy().allowedTools.orEmpty()
        assertTrue("publish_artifact" in tools(true, false))
        assertFalse("write_file" in tools(true, false))
        assertFalse("publish_artifact" in tools(false, false))
        assertFalse("publish_artifact" in tools(true, true))
    }
}
