package dev.ai.elements.harness.memory

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.Capability
import java.io.File
import java.security.MessageDigest

/**
 * Layered context with exactly one writable notebook. The most specific store receives every
 * memory tool call. Broader notebooks contribute read-only MEMORY.md excerpts to the prompt.
 * Supply distinct stores per scope, or use [files] for stable app-private namespaces.
 */
class LayeredMemory(
    user: MemoryStore,
    project: MemoryStore? = null,
    conversation: MemoryStore? = null,
    task: MemoryStore? = null,
    private val maxChars: Int = 8_000,
) : Capability {
    init {
        require(maxChars > 0)
    }

    private val layers = listOfNotNull(
        task?.let { "Task" to it },
        conversation?.let { "Conversation" to it },
        project?.let { "Project" to it },
        "User" to user,
    )
    private val local = layers.first().second
    private val memory = Memory(local)

    override val instructions: String =
        memory.instructions + " Tools operate only on the ${layers.first().first} notebook. Other layers are read-only context."

    override suspend fun tools(): List<AgentTool> = memory.tools()

    override suspend fun context(): String? {
        val excerpts = layers.mapNotNull { (name, store) ->
            val main = store.read(Memory.MAIN, maxChars)?.content?.trimEnd().orEmpty()
            val topics = if (store === local) store.list(100).filterNot { it == Memory.MAIN } else emptyList()
            val text = listOf(main, topics.joinToString(", ")).filter { it.isNotBlank() }.joinToString("\n")
            text.takeIf { it.isNotBlank() }?.let { name to it }
        }
        if (excerpts.isEmpty()) return null
        val buffer = StringBuilder("<memory>")
        val end = "\n</memory>"
        for ((index, entry) in excerpts.withIndex()) {
            val heading = "\n### ${entry.first}\n"
            val available = (maxChars - buffer.length - end.length) / (excerpts.size - index) - heading.length
            if (available < 1) continue
            val body = entry.second.take(available).dropLastWhile { it.isHighSurrogate() }
            if (body.isNotEmpty()) buffer.append(heading).append(body)
        }
        return if (buffer.length == "<memory>".length) null else buffer.append(end).toString()
    }

    /** Delete this scope's files after stopping its writers. Ancestors and children are unaffected. */
    suspend fun clearLocal() {
        for (name in local.list(Int.MAX_VALUE)) {
            val version = local.read(name, 0)?.version ?: continue
            local.delete(name, version)
        }
    }

    companion object {
        /**
         * IDs are opaque values, never interpreted as paths. Keep [root] in private application
         * storage. Supply the same ancestry to reopen a conversation or task on a later turn.
         */
        fun files(
            root: File,
            userId: String,
            projectId: String? = null,
            conversationId: String? = null,
            taskId: String? = null,
            maxChars: Int = 8_000,
        ): LayeredMemory {
            var directory = root
            fun notebook(level: String, id: String): FileMemoryStore {
                require(id.isNotBlank()) { "Blank $level identifier" }
                val key = MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
                directory = directory.resolve("$level-$key")
                return FileMemoryStore(directory)
            }
            return LayeredMemory(
                user = notebook("user", userId),
                project = projectId?.let { notebook("project", it) },
                conversation = conversationId?.let { notebook("conversation", it) },
                task = taskId?.let { notebook("task", it) },
                maxChars = maxChars,
            )
        }
    }
}
