package dev.ai.elements.demo

import dev.ai.elements.demo.data.Conversation
import dev.ai.elements.demo.data.ConversationRepository
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ConversationPersistenceTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun concurrentOwnersAndReopenPreserveHistory() = runBlocking {
        val file = temp.root.resolve("history.json")
        val stores = List(2) { ConversationRepository(file) }
        List(12) { i -> async { stores[i % 2].save(Conversation("c$i", "chat", i.toLong())) } }.awaitAll()
        val reopened = ConversationRepository(file)
        reopened.load()
        assertEquals((11 downTo 0).map { "c$it" }, reopened.conversations.value.map { it.id })
        reopened.delete("c2")
        stores.first().load()
        assertNull(stores.first().get("c2"))
        assertEquals(11, stores.first().conversations.value.size)
    }

    @Test fun unreadableHistoryIsNeverSilentlyReplaced() = runBlocking {
        val file = temp.root.resolve("history.json")
        val repo = ConversationRepository(file)
        repo.save(Conversation("one", "ok", 1))
        file.writeText("[broken")
        assertTrue(runCatching { repo.load() }.isFailure)
        assertTrue(runCatching { repo.save(Conversation("two", "no", 2)) }.isFailure)
        assertTrue(runCatching { repo.delete("one") }.isFailure)
        assertEquals("ok", repo.get("one")?.title)
        assertNull(repo.get("two"))
        assertEquals("[broken", file.readText())
    }
}
