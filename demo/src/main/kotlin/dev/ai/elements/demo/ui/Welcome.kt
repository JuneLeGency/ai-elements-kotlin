package dev.ai.elements.demo.ui

import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.R
import dev.ai.elements.demo.data.CapabilitySettings
import dev.ai.elements.demo.data.DemoPresets
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Only stock cloud endpoints require a key here. An OpenAI-compatible local server can be keyless. */
internal fun ProviderProfile.stockKeyRequired(): Boolean = oauth == null && builtIn &&
    ProviderProfile.Presets.any {
        it.id == id && it.kind == kind && kind.needsKey && it.baseUrl.trimEnd('/') == baseUrl.trimEnd('/')
    }

private fun ProviderProfile.endpoint() = baseUrl.replaceFirst(Regex("^ws(s?)://"), "http$1://").toHttpUrlOrNull()

internal fun ProviderProfile.emulatorAddress() = endpoint()?.host == "10.0.2.2"

/** A changed stock endpoint with an unchanged brand name must identify the actual host. */
internal fun ProviderProfile.chatTitle(): String {
    val original = DemoPresets.firstOrNull { it.id == id && it.name == name && it.kind == kind } ?: return name
    val url = endpoint() ?: return name
    val old = original.endpoint()
    if (old != null && url.host == old.host && url.scheme == old.scheme && url.port == old.port) return name
    val host = if (':' in url.host) "[${url.host}]" else url.host
    return if (url.port == okhttp3.HttpUrl.defaultPort(url.scheme)) host else "$host:${url.port}"
}

internal enum class Starter(val label: Int, val prompt: Int? = null) {
    CONNECT(R.string.start_connect),
    CALCULATE(R.string.start_calculate, R.string.start_calculate_prompt),
    DIAGRAM(R.string.sugg_agent_loop, R.string.sugg_agent_loop_prompt),
    FORM(R.string.sugg_jsx, R.string.sugg_jsx_prompt),
    PLAN(R.string.start_plan, R.string.start_plan_prompt),
    WRITE(R.string.start_write, R.string.start_write_prompt),
    FILE(R.string.start_file, R.string.start_file_prompt),
    BROWSE(R.string.sugg_browse, R.string.sugg_browse_prompt),
    OUTLINE(R.string.start_outline, R.string.start_outline_prompt),
}

/** Keep sample suggestions aligned with the selected execution route. No capability is enabled here. */
internal fun welcomeChoices(
    profile: ProviderProfile,
    settings: CapabilitySettings,
    background: Boolean,
    remoteDevice: Boolean,
): List<Starter> {
    if (profile.kind == ProviderKind.MOCK && !remoteDevice) return listOf(
        Starter.CONNECT, Starter.CALCULATE, Starter.DIAGRAM, Starter.FORM,
    )
    val localTools = !remoteDevice && !profile.kind.serverSideAgent && profile.useTools && !settings.koogRuntime
    return listOf(
        Starter.PLAN, Starter.WRITE,
        if (localTools && settings.builtinTools) Starter.CALCULATE else Starter.OUTLINE,
        when {
            localTools && background && settings.workspaceFiles -> Starter.FILE
            localTools && !background && settings.webBrowser -> Starter.BROWSE
            else -> Starter.DIAGRAM
        },
    )
}
