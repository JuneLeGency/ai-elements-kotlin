package dev.ai.elements.harness.memory

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LayeredMemoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private suspend fun LayeredMemory.write(text: String) {
        tools().single { it.name == "write_memory" }.execute(buildJsonObject { put("content", text) })
    }

    @Test
    fun scopedToolsOnlyChangeLocalNotebookAndAncestryIsStable() = runBlocking<Unit> {
        val user = LayeredMemory.files(tmp.root, "alice")
        val project = LayeredMemory.files(tmp.root, "alice", "../project")
        val conversation = LayeredMemory.files(tmp.root, "alice", "../project", "chat")
        val task = LayeredMemory.files(tmp.root, "alice", "../project", "chat", "1")
        user.write("prefers tea")
        project.write("kotlin app")
        conversation.write("order blue")
        task.write("private note")
        val reopened = LayeredMemory.files(tmp.root, "alice", "../project", "chat", "1")
        val prompt = reopened.context()!!
        for (phrase in listOf("prefers tea", "kotlin app", "order blue", "private note")) {
            assertTrue(prompt.contains(phrase))
        }
        assertEquals(task.context(), prompt)
        assertFalse(conversation.context()!!.contains("private note"))
        assertFalse(project.context()!!.contains("order blue"))
        assertFalse(user.context()!!.contains("kotlin app"))
        assertNull(LayeredMemory.files(tmp.root, "bob", "../project", "chat", "1").context())
        assertFalse(LayeredMemory.files(tmp.root, "alice", "p2", "chat", "1").context()!!.contains("private note"))
        assertTrue(tmp.root.walk().none { it.name == "alice" || it.name == "project" })
        reopened.clearLocal()
        assertEquals(conversation.context(), task.context())
    }

    @Test
    fun boundedContextKeepsContributionsFromAllNotebooksAndWholeMarkers() = runBlocking<Unit> {
        val stores = List(4) { FileMemoryStore(tmp.newFolder()) }
        for ((i, store) in stores.withIndex()) {
            store.write(Memory.MAIN, "item-$i " + "x".repeat(999), null)
        }
        val memory = LayeredMemory(stores[0], stores[1], stores[2], stores[3], maxChars = 160)
        val prompt = memory.context()!!
        assertTrue(prompt.length <= 160)
        assertTrue(prompt.startsWith("<memory>") && prompt.endsWith("</memory>"))
        for (i in stores.indices) assertTrue(prompt.contains("item-$i"))
    }

    @Test
    fun failedCleanupIsVisibleToTheHost() = runBlocking<Unit> {
        val store = FileMemoryStore(tmp.newFile())
        val memory = LayeredMemory(store)
        assertTrue(runCatching { memory.clearLocal() }.isFailure)
    }

    @Test
    fun independentHandlesShareCompareAndSwap() = runBlocking<Unit> {
        val first = FileMemoryStore(tmp.root)
        val second = FileMemoryStore(tmp.root.resolve("."))
        val version = first.write(Memory.MAIN, "initial", null)
        val results = listOf(first, second).mapIndexed { i, store ->
            async(Dispatchers.Default) {
                runCatching { store.write(Memory.MAIN, "next-$i", version) }
            }
        }.map { it.await() }
        assertEquals(1, results.count { it.isSuccess })
        assertEquals(1, results.count { it.exceptionOrNull() is MemoryConflictException })
    }
}
