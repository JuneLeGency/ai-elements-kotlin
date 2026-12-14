package dev.ai.elements.demo

import android.content.Context
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatBackendException
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.config.ProviderStore
import dev.ai.elements.core.provider.ModelRequestObserver
import dev.ai.elements.demo.data.BoundIdentity
import dev.ai.elements.demo.data.IdentityStore
import dev.ai.elements.harness.AgentHarness
import java.security.MessageDigest
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/** Local destinations are selected by the host, outside the model and the personality text. */
internal enum class IdentityUse { CHAT, TASK, CHILD, WORKER }

internal data class IdentityTarget(val use: IdentityUse, val roleId: String = "", val roleName: String = "") {
    val task: Boolean get() = use == IdentityUse.TASK || use == IdentityUse.WORKER
}

internal class IdentitySelection(
    val target: IdentityTarget,
    val key: String,
    val bound: BoundIdentity,
)

internal class IdentityBindings(context: Context, private val providers: ProviderStore) {
    val store = IdentityStore(context)
    val chat = IdentityTarget(IdentityUse.CHAT)
    val assistant = IdentityTarget(IdentityUse.TASK)

    fun supported(profile: ProviderProfile) = !profile.kind.serverSideAgent && profile.kind != ProviderKind.MOCK

    /** Renaming a connection, changing its prompt or toggling tools does not change its identity. */
    fun key(profile: ProviderProfile, target: IdentityTarget): String {
        require(supported(profile))
        val parts = listOf(profile.id, profile.kind.name, profile.baseUrl, profile.model,
            profile.oauth?.name.orEmpty(), providers.credentialRevision(profile.id),
            target.use.name, target.roleId, target.roleName)
        val fingerprint = JsonArray(parts.map { JsonPrimitive(it) }).toString().encodeToByteArray()
        return MessageDigest.getInstance("SHA-256").digest(fingerprint).joinToString("") { "%02x".format(it) }
    }

    fun selected(profile: ProviderProfile, target: IdentityTarget): IdentitySelection? {
        if (!supported(profile)) return null
        val key = key(profile, target)
        return store.state.value?.current(key)?.let { IdentitySelection(target, key, it) }
    }

    fun pinned(profile: ProviderProfile, target: IdentityTarget, token: String): IdentitySelection {
        require(supported(profile) && target.task && token.isNotBlank())
        val key = key(profile, target)
        val bound = requireNotNull(store.state.value?.resolve(key, token)) {
            "The assigned identity is no longer available. Submit a new task."
        }
        return IdentitySelection(target, key, bound)
    }

    fun valid(profile: ProviderProfile, selection: IdentitySelection): Boolean =
        providers.profiles.value.any { it == profile } &&
            key(profile, selection.target) == selection.key &&
            store.state.value?.resolve(selection.key, selection.bound.token) != null
}

internal fun AgentHarness.forRecipient(selection: IdentitySelection?, approver: ToolApprover): ChatBackend =
    if (selection == null) backend(approver) else backendWithIdentity(selection.bound.identity, approver)

/** Check the original recipient between direct requests, including after a tool or human wait. */
internal fun ChatBackend.guardModelRequests(valid: () -> Boolean): ChatBackend {
    fun verify() {
        if (!valid()) throw ChatBackendException("Access to the assigned context changed. Start a new turn.")
    }
    return ChatBackend { history -> flow {
        verify()
        val observer = ModelRequestObserver {
            verify()
            val completed: suspend (Long, Long) -> Unit = { _, _ -> verify() }
            completed
        }
        emitAll(stream(history).flowOn(observer))
    } }
}
