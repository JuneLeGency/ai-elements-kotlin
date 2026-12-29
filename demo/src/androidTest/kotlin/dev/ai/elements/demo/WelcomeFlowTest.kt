package dev.ai.elements.demo

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class WelcomeFlowTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun connectFromWelcome() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val app = ApplicationProvider.getApplicationContext<DemoApplication>()
        assumeTrue(app.packageName.startsWith("dev.ai.elements.demo.recovery.start"))
        val args = InstrumentationRegistry.getArguments()
        val port = args.getString("welcomePort")?.toInt()
        val original = ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK }
        check(app.providers.apiKey("openrouter").isBlank())
        resetDemoApp(original)
        app.leanAgent()
        fun node(tag: String): SemanticsNodeInteraction {
            compose.waitUntil(20000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes(false).size == 1 }
            return compose.onNodeWithTag(tag)
        }
        fun shot(name: String) {
            compose.waitForIdle()
            Thread.sleep(450)
            app.filesDir.resolve("welcome-$name.png").outputStream().use {
                check(inst.uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var vm: ChatViewModel
                scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                node("prompt-input")
                compose.onNodeWithText(app.getString(R.string.start_offline)).assertExists()
                shot("home")
                val prompt = "请只回复 ORBIT-438，不要调用工具。"
                node("prompt-input").performTextReplacement(prompt)
                scenario.hideKeyboard()
                fun openSetup() {
                    compose.onNodeWithText(app.getString(R.string.start_connect)).performScrollTo().performClick()
                    node("chat-providers").performScrollToNode(hasTestTag("provider-openrouter"))
                    node("provider-openrouter").performClick()
                    node("provider-use").assertIsNotEnabled()
                    assertEquals(original.id, app.providers.selected.id)
                }
                openSetup()
                node("provider-close").performClick()
                node("prompt-input").assertTextContains(prompt)
                assertTrue(vm.chatState.value.messages.isEmpty())
                openSetup()
                if (port == null) return@use
                require(port in 1024..65535)
                node("provider-base-url").performScrollTo().performTextReplacement("http://127.0.0.1:$port/v1")
                node("provider-model").performScrollTo().performTextReplacement(requireNotNull(args.getString("modelId")))
                scenario.hideKeyboard()
                node("provider-test").performScrollTo().assertIsEnabled().performClick()
                node("provider-test-result").performScrollTo()
                node("provider-base-url").performScrollTo().performTextReplacement("http://127.0.0.1:$port/v1/")
                compose.onNodeWithTag("provider-test-result").assertDoesNotExist()
                scenario.hideKeyboard()
                node("provider-use").performScrollTo().performClick()
                compose.waitUntilDoesNotExist(hasTestTag("provider-close"), 10000)
                assertEquals("openrouter", app.providers.selected.id)
                node("provider-button").assertTextContains("127.0.0.1:$port")
                assertTrue(vm.chatState.value.messages.isEmpty())
                node("prompt-input").assertTextContains(prompt)
                node("send-button").performClick()
                compose.awaitTurnEnd(90000)
                assertEquals("ORBIT-438", vm.chatState.value.messages.last().text.trim())
                shot("connected")
            }
        } finally {
            app.providers.select(original.id)
            app.providers.reset("openrouter")
        }
    }
}
