package dev.ai.elements.demo.data

import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** One explicitly selected alternative. Owner binds the profile and credential generation. */
@Serializable
data class ModelFallback(
    val owner: String = "",
    val model: String = "",
    val tasks: Boolean = false,
    val revision: String = "",
)

internal fun ProviderProfile.canRouteModels(koog: Boolean) = useTools && isDirectModel(koog)

internal fun ProviderProfile.isDirectModel(koog: Boolean): Boolean {
    if (koog || oauth != null || model.isBlank() || kind.serverSideAgent || kind == ProviderKind.MOCK) return false
    val url = baseUrl.toHttpUrlOrNull() ?: return false
    return url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null
}

internal fun ProviderProfile.acceptsAlternative(name: String): Boolean =
    name != model && name.matches(Regex("[a-zA-Z0-9_-][a-zA-Z0-9_.:/-]{0,191}")) &&
        "://" !in name && (kind != ProviderKind.GEMINI || '/' !in name && ':' !in name)
