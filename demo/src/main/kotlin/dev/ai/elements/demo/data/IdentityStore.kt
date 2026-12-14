package dev.ai.elements.demo.data

import android.content.Context
import dev.ai.elements.harness.AgentIdentity
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Local authoring data only. Profiles contain neither destinations nor capability settings. */
@Serializable
internal data class IdentityText(
    val name: String = "",
    val role: String = "",
    val personality: String = "",
    val style: String = "",
    val values: String = "",
    val boundaries: String = "",
) {
    fun snapshot(id: String, version: Int) =
        AgentIdentity(id, version.toLong(), name, role, personality, style, values, boundaries)

    override fun toString() = "IdentityText(redacted)"
}

@Serializable
internal data class IdentityRef(val id: String, val version: Int)

/** Issued task references remain valid until revoked, even after a different version is selected. */
@Serializable
internal data class IdentityBinding(
    val active: String? = null,
    val issued: Map<String, IdentityRef> = emptyMap(),
)

internal class BoundIdentity(val token: String, val identity: AgentIdentity)

@Serializable
internal data class IdentityCatalog(
    val revision: String = "",
    val profiles: Map<String, List<IdentityText>> = emptyMap(),
    val bindings: Map<String, IdentityBinding> = emptyMap(),
) {
    fun validate() {
        profiles.forEach { (id, versions) ->
            require(versions.isNotEmpty())
            versions.forEachIndexed { index, text -> text.snapshot(id, index + 1) }
        }
        val tokens = mutableSetOf<String>()
        bindings.forEach { (key, selection) ->
            require(key.isNotBlank() && (selection.active == null || selection.active in selection.issued))
            selection.issued.forEach { (token, ref) ->
                require(token.isNotBlank() && tokens.add(token) && ref.version in 1..(profiles[ref.id]?.size ?: 0))
            }
        }
    }

    fun resolve(target: String, token: String): BoundIdentity? {
        val ref = bindings[target]?.issued?.get(token) ?: return null
        val text = profiles[ref.id]?.getOrNull(ref.version - 1) ?: return null
        return BoundIdentity(token, text.snapshot(ref.id, ref.version))
    }

    fun current(target: String): BoundIdentity? =
        bindings[target]?.active?.let { resolve(target, it) }

    fun edit(id: String?, text: IdentityText): IdentityCatalog {
        val key = id ?: UUID.randomUUID().toString()
        val versions = if (id == null) emptyList() else requireNotNull(profiles[id])
        text.snapshot(key, versions.size + 1)
        if (text == versions.lastOrNull()) return this
        return copy(profiles = profiles + (key to (versions + text)))
    }

    /** Only an explicit selection publishes a revision to this recipient. */
    fun select(target: String, id: String, retainTasks: Boolean): IdentityCatalog {
        val version = requireNotNull(profiles[id]).size
        val ref = IdentityRef(id, version)
        val previous = bindings[target]?.issued.orEmpty()
        val token = previous.entries.firstOrNull { it.value == ref }?.key ?: UUID.randomUUID().toString()
        val retained = if (retainTasks) previous else emptyMap()
        return copy(bindings = bindings + (target to IdentityBinding(token, retained + (token to ref))))
    }

    fun revoke(target: String) = copy(bindings = bindings - target)

    fun delete(id: String): IdentityCatalog {
        require(id in profiles)
        val remaining = bindings.mapValues { (_, binding) ->
            val pins = binding.issued.filterValues { it.id != id }
            IdentityBinding(binding.active?.takeIf { it in pins }, pins)
        }.filterValues { it.issued.isNotEmpty() }
        return copy(profiles = profiles - id, bindings = remaining)
    }
}

/** One writer per application. A stale editor cannot restore a detached identity or lost version. */
internal class IdentityStore(context: Context) {
    private val prefs = context.getSharedPreferences("assistant_identities", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private fun read(): IdentityCatalog {
        val encoded = prefs.getString(KEY, null) ?: return IdentityCatalog()
        return json.decodeFromString(IdentityCatalog.serializer(), encoded).also { it.validate() }
    }

    private val snapshot = MutableStateFlow(runCatching { read() }.getOrNull())
    val state = snapshot.asStateFlow()

    suspend fun update(expected: IdentityCatalog, change: (IdentityCatalog) -> IdentityCatalog): Boolean =
        withContext(Dispatchers.IO) {
            synchronized(writer) {
                // A corrupt file remains untouched. Identity-free chat can still run.
                val current = runCatching { read() }.getOrNull()
                if (current == null || current != expected) {
                    snapshot.value = current
                    return@synchronized false
                }
                val changed = change(current)
                if (changed == current) return@synchronized true
                val next = changed.copy(revision = UUID.randomUUID().toString())
                next.validate()
                if (!prefs.edit().putString(KEY, json.encodeToString(IdentityCatalog.serializer(), next)).commit()) {
                    prefs.edit().putString(KEY, json.encodeToString(IdentityCatalog.serializer(), current)).apply()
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
