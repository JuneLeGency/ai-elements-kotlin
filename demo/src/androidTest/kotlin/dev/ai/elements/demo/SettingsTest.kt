package dev.ai.elements.demo

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextReplacement
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.ui.CapabilityPage
import dev.ai.elements.demo.ui.SettingsPage
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Settings are two levels deep: a grouped home, each entry opening its page; editors are dialogs. */
@RunWith(AndroidJUnit4::class)
class SettingsTest {
    @get:Rule
    val compose = createEmptyComposeRule()
    private var scenario: ActivityScenario<MainActivity>? = null

    @After
    fun tearDown() {
        scenario?.close()
    }

    @Test
    fun home_opensEachPage_andProvidersEditInADialog() {
        resetDemoApp(ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK })
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.onNodeWithTag("capabilities-button").performClick()
        compose.onNodeWithTag("capabilities-manage").performClick()

        // Every first-level entry is on the home list.
        listOf(SettingsPage.PROVIDERS, CapabilityPage.MCP, CapabilityPage.SKILLS, CapabilityPage.AGENTS, SettingsPage.DEVICE, SettingsPage.APPEARANCE, SettingsPage.TEXT, SettingsPage.VOICE, SettingsPage.DIAGRAMS)
            .forEach { compose.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("settings-$it")) }

        // A page, then its editor as a dialog, which closes back onto the page.
        compose.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("settings-${SettingsPage.PROVIDERS}"))
        compose.onNodeWithTag("settings-${SettingsPage.PROVIDERS}").performClick()
        compose.onNodeWithTag("settings-page").performScrollToNode(hasTestTag("settings-provider-openai"))
        compose.onNodeWithTag("settings-provider-openai").performClick()
        compose.onNodeWithTag("provider-close").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("provider-close").assertDoesNotExist()
        compose.onNodeWithTag("settings-page").performScrollToNode(hasTestTag("subscription-sign-in"))

        // Settings that were on the long list now live on their pages. One pane (phones): back to
        // the home; two panes (tablets): the home is beside the page.
        if (compose.onAllNodes(hasTestTag("settings-list")).fetchSemanticsNodes().isEmpty()) compose.activityBack()
        compose.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("settings-${SettingsPage.APPEARANCE}"))
        compose.onNodeWithTag("settings-${SettingsPage.APPEARANCE}").performClick()
        compose.onNodeWithTag("settings-page").performScrollToNode(hasTestTag("contrast-high"))
    }

    @Test fun connectAgUiFromSettings() = connect(ProviderKind.AG_UI)
    @Test fun connectAiSdkFromSettings() = connect(ProviderKind.AGENT_SERVER)
    @Test fun connectA2aFromSettings() = connect(ProviderKind.A2A)
    @Test fun connectAcpFromSettings() = connect(ProviderKind.ACP)

    private fun connect(kind: ProviderKind) {
        val server = InstrumentationRegistry.getArguments().getString("connectionTestServer")
        assumeTrue("Pass connectionTestServer to exercise the settings connection flow", !server.isNullOrBlank())
        val endpoint = requireNotNull(server)
        val app = resetDemoApp(ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK })
        app.agents.update { it.copy(
            search = it.search.copy(enabled = true, tasks = true),
            research = it.research.copy(web = true, guides = true, tasks = true),
        ) }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.connectRemoteAgent(requireNotNull(scenario), kind, endpoint)
        compose.onNodeWithTag("prompt-input").performTextReplacement(if (kind == ProviderKind.ACP) "please plan" else "What is AG-UI?")
        compose.onNodeWithTag("send-button").performClick()
        scenario!!.hideKeyboard()
        compose.awaitTurnEnd(60_000)
        if (kind == ProviderKind.ACP) {
            compose.onNodeWithTag("conversation").performScrollToNode(hasTestTag("data-plan"))
        }
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.activityBack() {
        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitForIdle()
    }
}


/** Configure and activate a remote connection using the same entry point as the user. */
internal fun androidx.compose.ui.test.junit4.ComposeTestRule.connectRemoteAgent(
    scenario: ActivityScenario<MainActivity>,
    kind: ProviderKind,
    endpoint: String,
) {
    onNodeWithTag("capabilities-button").performClick()
    onNodeWithTag("capabilities-manage").performClick()
    onNodeWithTag("settings-list").performScrollToNode(hasTestTag("settings-${SettingsPage.PROVIDERS}"))
    onNodeWithTag("settings-${SettingsPage.PROVIDERS}").performClick()
    onNodeWithTag("add-connection").performClick()
    onNodeWithTag("add-connection-RemoteAgent").performClick()
    onNodeWithTag("add-provider-${kind.name}").performClick()
    val url = if (kind == ProviderKind.ACP) endpoint.replaceFirst("http", "ws") + "/acp" else endpoint
    onNodeWithTag("provider-base-url").performTextReplacement(url)
    scenario.hideKeyboard()
    onNodeWithTag("provider-use").performClick()
    onNodeWithTag("provider-close").performClick()
    repeat(3) {
        if (onAllNodes(hasTestTag("prompt-input")).fetchSemanticsNodes().isEmpty()) scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    }
}
