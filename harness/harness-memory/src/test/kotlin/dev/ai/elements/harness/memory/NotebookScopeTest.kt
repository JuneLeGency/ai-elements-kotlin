package dev.ai.elements.harness.memory

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NotebookScopeTest {
    @get:Rule val dir = TemporaryFolder()

    @Test fun reviewedCopyPreservesLegacyAndCannotOverwriteOrCrossScopes() = runBlocking<Unit> {
        val source = FileMemoryStore(dir.newFolder("legacy"))
        source.write(Memory.MAIN, "my preference", null)
        val reviewed = requireNotNull(source.read(Memory.MAIN, 200))
        val root = dir.newFolder("scopes")
        val a = FileMemoryStore.scoped(root, "a/../owner")
        val b = FileMemoryStore.scoped(root, "owner")
        assertNull(a.read(Memory.MAIN, 200))
        source.copyReviewedNote(reviewed, a)
        assertEquals(reviewed, a.read(Memory.MAIN, 200))
        assertEquals(reviewed, source.read(Memory.MAIN, 200))
        assertNull(b.read(Memory.MAIN, 200))
        assertTrue(LayeredMemory.files(root, "a/../owner", "work", "chat", "task").context()!!.contains("my preference"))
        assertNull(FileMemoryStore.scoped(root, "a/../owner", "work", "chat", "task").read(Memory.MAIN, 200))
        assertTrue(runCatching { source.copyReviewedNote(reviewed, a) }.exceptionOrNull() is MemoryConflictException)
        source.write(Memory.MAIN, "changed", reviewed.version)
        assertTrue(runCatching { source.copyReviewedNote(reviewed, b) }.exceptionOrNull() is MemoryConflictException)
        assertNull(b.read(Memory.MAIN, 200))
    }

    @Test fun rejectPartialOrEditedPreviewsAndUnsafeDestinations() = runBlocking<Unit> {
        val source = FileMemoryStore(dir.newFolder("old"))
        val target = FileMemoryStore(dir.newFolder("new"))
        source.write("notes.md", "not partial", null)
        val full = requireNotNull(source.read("notes.md", 100))
        assertTrue(runCatching { source.copyReviewedNote(full.copy(content = "changed"), target) }.isFailure)
        assertTrue(runCatching { source.copyReviewedNote(requireNotNull(source.read("notes.md", 3)), target) }.isFailure)
        assertTrue(runCatching { source.copyReviewedNote(full, target, "../escape") }.isFailure)
        assertTrue(target.list(100).isEmpty())
        source.copyReviewedNote(full, target, "copy")
        assertEquals("not partial", target.read("copy.md", 100)?.content)
    }

    @Test fun simultaneousCopiesHaveOneWinnerAndLeaveTheSourcesIntact() = runBlocking<Unit> {
        val root = dir.newFolder("race")
        val source = FileMemoryStore(dir.newFolder("source"))
        val previews = listOf("alpha.md", "beta.md").map { name ->
            source.write(name, name, null)
            requireNotNull(source.read(name, 100))
        }
        val copies = previews.map { preview ->
            async { runCatching { source.copyReviewedNote(preview, FileMemoryStore.scoped(root, "user"), Memory.MAIN) } }
        }.awaitAll()
        assertEquals(1, copies.count { it.isSuccess })
        assertEquals(1, copies.count { it.exceptionOrNull() is MemoryConflictException })
        val winner = previews[copies.indexOfFirst { it.isSuccess }]
        assertEquals(winner.content, FileMemoryStore.scoped(root, "user").read(Memory.MAIN, 100)?.content)
        for (note in previews) assertEquals(note, source.read(note.name, 100))
    }
}
