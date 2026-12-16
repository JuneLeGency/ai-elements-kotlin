package dev.ai.elements.demo.data

import android.content.Context
import dev.ai.elements.harness.UserProfile
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal enum class Detail(val limit: Int) { NAME(80), LANGUAGE(80), HABITS(512), PREFERENCES(512) }

/** Only explicit edits from the local form are accepted. No inference or imports. */
@Serializable
internal data class UserDetail(
    val value: String = "",
    val chat: Boolean = false,
    val tasks: Boolean = false,
    val updatedAt: Long = 0,
) {
    override fun toString() = "UserDetail(redacted)"
}

@Serializable
internal data class ProfileRecord(
    val fields: Map<Detail, UserDetail> = emptyMap(),
    val chatRevision: String? = null,
    val taskRevision: String? = null,
) {
    private fun projection(task: Boolean) = fields.filterValues { if (task) it.tasks else it.chat }.mapValues { it.value.value }

    fun confirmed(task: Boolean): UserProfile? {
        val data = projection(task)
        if (data.isEmpty()) return null
        return UserProfile(data[Detail.NAME].orEmpty(), data[Detail.LANGUAGE].orEmpty(),
            data[Detail.HABITS].orEmpty(), data[Detail.PREFERENCES].orEmpty())
    }

    fun validate() {
        require(fields.all { (key, entry) ->
            entry.value.isNotBlank() && entry.value.length <= key.limit && entry.updatedAt > 0 &&
                entry.value.none { it.isISOControl() || it == '\u2028' || it == '\u2029' }
        })
        require((confirmed(false) != null) == (chatRevision != null))
        require((confirmed(true) != null) == (taskRevision != null))
        listOfNotNull(chatRevision, taskRevision).forEach { UUID.fromString(it) }
    }

    fun edit(input: Map<Detail, UserDetail>, now: Long): ProfileRecord {
        val next = ProfileRecord(input.filterValues { it.value.isNotBlank() }.mapValues { (key, field) ->
            val previous = fields[key]
            val clean = field.copy(value = field.value.trim(), updatedAt = previous?.updatedAt ?: 0)
            if (previous == clean) previous else clean.copy(updatedAt = now)
        })
        fun revision(task: Boolean, current: String?): String? {
            val values = next.projection(task)
            return when {
                values.isEmpty() -> null
                projection(task) == values -> current
                else -> UUID.randomUUID().toString()
            }
        }
        return next.copy(chatRevision = revision(false, chatRevision), taskRevision = revision(true, taskRevision))
            .also { it.validate() }
    }
}

@Serializable
internal class UserCatalog(
    val revision: String = "",
    val records: Map<String, ProfileRecord> = emptyMap(),
)

/** One application writer. The revision check also prevents an old form restoring erased data. */
internal class UserProfileStore(context: Context) {
    private val prefs = context.getSharedPreferences("confirmed_user_details", Context.MODE_PRIVATE)
    private fun read(): UserCatalog {
        val raw = prefs.getString(KEY, null) ?: return UserCatalog()
        return Json.decodeFromString(UserCatalog.serializer(), raw).also { catalog ->
            catalog.records.values.forEach { it.validate() }
        }
    }

    private val snapshot = MutableStateFlow(runCatching { read() }.getOrNull())
    val state = snapshot.asStateFlow()

    suspend fun save(
        expected: UserCatalog, owner: String, fields: Map<Detail, UserDetail>,
        stillSelected: () -> Boolean,
    ): Boolean {
        val input = fields.toMap()
        return change(expected) { current ->
            if (!stillSelected()) return@change null
            val updated = (current.records[owner] ?: ProfileRecord()).edit(input, System.currentTimeMillis())
            if (updated.fields.isEmpty()) current.records - owner else current.records + (owner to updated)
        }
    }

    suspend fun eraseAll(expected: UserCatalog) = change(expected) { emptyMap() }

    private suspend fun change(expected: UserCatalog, edit: (UserCatalog) -> Map<String, ProfileRecord>?) =
        withContext(Dispatchers.IO) {
            synchronized(writer) {
                val current = runCatching { read() }.getOrNull()
                if (current == null || current.revision != expected.revision) {
                    snapshot.value = current
                    return@synchronized false
                }
                val records = edit(current) ?: return@synchronized false
                val next = UserCatalog(UUID.randomUUID().toString(), records)
                if (!prefs.edit().putString(KEY, Json.encodeToString(UserCatalog.serializer(), next)).commit()) {
                    // SharedPreferences also updates its memory cache on a failed disk commit.
                    prefs.edit().putString(KEY, Json.encodeToString(UserCatalog.serializer(), current)).apply()
                    return@synchronized false
                }
                snapshot.value = next
                true
            }
        }

    private companion object {
        const val KEY = "catalog"
        val writer = Any()
    }
}
