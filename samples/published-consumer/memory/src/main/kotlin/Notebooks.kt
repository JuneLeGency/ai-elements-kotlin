package dev.ai.elements.samples.memory

import dev.ai.elements.harness.memory.FileMemoryStore
import dev.ai.elements.harness.memory.Memory
import dev.ai.elements.harness.memory.MemoryFile
import dev.ai.elements.harness.memory.copyReviewedNote
import java.io.File

/** Create off the main thread. Supply the app's trusted owner ID and private directory. */
class Notebooks(root: File, owner: String) {
    private val store = FileMemoryStore.scoped(root.resolve("notes"), owner)
    private val legacy = FileMemoryStore(root.resolve("legacy"))
    val capability = Memory(store)

    suspend fun preview(name: String) = legacy.read(Memory.normalize(name), 65_536)

    /** Only after the host has shown the destination and obtained confirmation. */
    suspend fun importReviewed(note: MemoryFile) = legacy.copyReviewedNote(note, store)
}
