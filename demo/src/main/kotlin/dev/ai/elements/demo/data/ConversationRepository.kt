package dev.ai.elements.demo.data

import android.content.Context
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

@Serializable
data class Conversation(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val providerId: String = "",
    val messages: List<Message> = emptyList(),
    /** Rendered from the app's delivery ledger, never serialized or sent to a model. */
    @kotlinx.serialization.Transient val taskPreview: String? = null,
    /** Local provenance for successful replies only. Never put this into Message.metadata. */
    val historyOwners: Map<String, String> = emptyMap(),
)

/** All conversations in one JSON file; small enough for a demo, atomic via temp-file rename. */
class ConversationRepository internal constructor(private val file: File) {
    constructor(context: Context) : this(File(context.filesDir, "conversations.json"))
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val serializer = ListSerializer(Conversation.serializer())

    private val _conversations = MutableStateFlow<List<Conversation>>(emptyList())
    val conversations: StateFlow<List<Conversation>> = _conversations.asStateFlow()

    private fun read(): List<Conversation> {
        if (!file.exists()) return emptyList()
        val rows = json.decodeFromString(serializer, file.readText())
        check(rows.all { it.id.isNotBlank() } && rows.distinctBy { it.id }.size == rows.size)
        return rows.sortedByDescending { it.updatedAt }
    }

    suspend fun load() = withContext(Dispatchers.IO) {
        writeLock.withLock { _conversations.value = read() }
    }

    fun get(id: String): Conversation? = _conversations.value.firstOrNull { it.id == id }

    suspend fun save(conversation: Conversation) {
        require(conversation.id.isNotBlank())
        change { rows ->
            (listOf(conversation) + rows.filterNot { it.id == conversation.id }).sortedByDescending { it.updatedAt }
        }
    }

    suspend fun delete(id: String) = change { rows -> rows.filterNot { it.id == id } }

    // Re-read under the same lock so a failed load cannot turn into an empty replacement.
    // Publish to observers only after a successful disk commit.
    private suspend fun change(transform: (List<Conversation>) -> List<Conversation>) = withContext(Dispatchers.IO) {
        writeLock.withLock {
            val next = transform(read())
            val tmp = File.createTempFile("chat-", ".tmp", file.absoluteFile.parentFile)
            try {
                FileOutputStream(tmp).use {
                    it.write(json.encodeToString(serializer, next).toByteArray())
                    it.fd.sync()
                }
                if (!tmp.renameTo(file)) throw IOException("Cannot commit conversation history")
                _conversations.value = next
            } finally {
                tmp.delete()
            }
        }
    }

    companion object {
        private val writeLock = Mutex()

        fun titleFor(messages: List<Message>): String =
            messages.firstOrNull { it.role == Role.USER }?.text?.lineSequence()?.firstOrNull()?.take(60)?.trim()
                .orEmpty() // blank until the first message; the UI shows "New chat"
    }
}
