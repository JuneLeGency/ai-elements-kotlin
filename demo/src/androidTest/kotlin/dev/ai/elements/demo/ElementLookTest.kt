package dev.ai.elements.demo

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.demo.data.AppSettings
import dev.ai.elements.demo.data.ElementLook
import dev.ai.elements.demo.data.ThemeMode
import dev.ai.elements.demo.data.restoreElementLook
import dev.ai.elements.demo.ui.ElementLookPicker
import dev.ai.elements.demo.ui.SettingsPage
import dev.ai.elements.demo.ui.label
import dev.ai.elements.ui.theme.AiContrast
import dev.ai.elements.ui.theme.AiElementsTheme
import dev.ai.elements.ui.theme.AiPalette
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ElementLookTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun cleanInstallUpgradeAndUnknownKeysHaveStableDefaults() {
        val app = ApplicationProvider.getApplicationContext<DemoApplication>()
        val file = "look-test-${UUID.randomUUID()}"
        val prefs = app.getSharedPreferences(file, Context.MODE_PRIVATE)
        try {
            assertEquals(ElementLook.BLOOM, prefs.restoreElementLook { true })
            assertEquals("bloom", prefs.getString("element_look", null))
            assertEquals(ElementLook.BLOOM, prefs.restoreElementLook { false })

            prefs.edit().clear().apply()
            assertEquals(ElementLook.PLAIN, prefs.restoreElementLook { false })
            prefs.edit().clear().putString("theme", "DARK").apply()
            assertEquals(ElementLook.PLAIN, prefs.restoreElementLook { true })
            assertEquals("DARK", prefs.getString("theme", null))
            for (look in ElementLook.entries) {
                prefs.edit().putString("element_look", look.id).apply()
                assertEquals(look, prefs.restoreElementLook { false })
            }
            prefs.edit().putString("element_look", "future").apply()
            assertEquals(ElementLook.PLAIN, prefs.restoreElementLook { true })
            prefs.edit().putInt("element_look", 99).apply()
            assertEquals(ElementLook.PLAIN, prefs.restoreElementLook { true })
        } finally {
            app.deleteSharedPreferences(file)
        }
    }

    private fun recordExample(name: String) {
        // Only capture this deterministic offline test activity, never the device screen.
        if (InstrumentationRegistry.getArguments().getString("lookScreens") != "true") return
        check(android.os.Build.HARDWARE in listOf("ranchu", "goldfish"))
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.filesDir.resolve("look-examples")
        check(dir.isDirectory || dir.mkdirs())
        dir.resolve("$name.png").outputStream().use {
            check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    @Test fun allLooksRetainTheSameDraftAndPromptShortcuts() {
        val app = resetDemoApp(ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK })
        val original = app.settings.appearance.value
        val baseline = original.copy(dynamicColor = false, themeMode = ThemeMode.LIGHT, palette = AiPalette.VIOLET)
        try {
            app.settings.update(baseline.copy(elementLook = ElementLook.BLOOM))
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val input = compose.onNodeWithTag("prompt-input")
                compose.onAllNodesWithTag("suggestion").assertCountEquals(4)
                recordExample("welcome")
                input.performTextInput("Read the report")
                scenario.hideKeyboard()
                for (look in ElementLook.entries) {
                    compose.runOnIdle { app.settings.update(baseline.copy(elementLook = look)) }
                    input.assertTextContains("Read the report")
                    compose.onAllNodesWithTag("suggestion").assertCountEquals(4)
                }
            }
        } finally {
            app.settings.update(original)
        }
    }

    @Test fun switchLooksWhileAnApprovalIsPending_thenRestoreTheSameLook() {
        val app = resetDemoApp(ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK })
        val original = app.settings.appearance.value
        val baseline = original.copy(
            elementLook = ElementLook.PLAIN, themeMode = ThemeMode.LIGHT, dynamicColor = false,
            palette = AiPalette.JADE, contrast = AiContrast.MEDIUM,
        )
        app.settings.update(baseline)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var vm: ChatViewModel
                scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                val parent = vm.conversationId.value
                fun pending() = vm.chatState.value.messages.lastOrNull()?.parts?.filterIsInstance<ToolPart>()
                    ?.singleOrNull { it.state == ToolState.APPROVAL_REQUESTED }
                compose.submitTaskText("Copy my plan to the clipboard")
                compose.waitUntil(20_000) { pending() != null }
                val approval = requireNotNull(pending()).id
                compose.onNodeWithTag("capabilities-button").performClick()
                compose.onNodeWithTag("capabilities-manage").performClick()
                val appearanceRow = "settings-${SettingsPage.APPEARANCE}"
                compose.onNodeWithTag("settings-list").performScrollToNode(hasTestTag(appearanceRow))
                compose.onNodeWithTag(appearanceRow).performClick()

                val page = compose.onNodeWithTag("settings-page")
                for (look in listOf(ElementLook.BLOOM, ElementLook.INK, ElementLook.PLAIN, ElementLook.MIST)) {
                    val tag = "element-look-${look.id}"
                    page.performScrollToNode(hasTestTag(tag))
                    compose.onNodeWithTag(tag).performClick().assertIsSelected()
                    assertEquals(baseline.copy(elementLook = look), AppSettings(app).appearance.value)
                    assertEquals(approval, pending()?.id)
                    assertEquals(parent, vm.conversationId.value)
                }
                recordExample("selector")
                page.performScrollToNode(hasTestTag("contrast-high"))
                compose.onNodeWithTag("contrast-high").performClick()
                page.performScrollToNode(hasTestTag("theme-dark"))
                compose.onNodeWithTag("theme-dark").performClick()
                page.performScrollToNode(hasTestTag("element-look-mist"))
                compose.onNodeWithTag("element-look-mist").assertIsSelected()
                scenario.recreate()
                scenario.onActivity {
                    assertSame(vm, ViewModelProvider(it)[ChatViewModel::class.java])
                    assertEquals(approval, pending()?.id)
                    assertEquals(parent, vm.conversationId.value)
                    vm.respondToApproval(approval, false)
                }
                compose.waitUntil(30_000) { !vm.chatState.value.isBusy }
                assertTrue(vm.chatState.value.messages.last().parts.filterIsInstance<ToolPart>().any {
                    it.id == approval && it.state == ToolState.OUTPUT_DENIED
                })
                assertEquals(
                    baseline.copy(elementLook = ElementLook.MIST, themeMode = ThemeMode.DARK, contrast = AiContrast.HIGH),
                    AppSettings(app).appearance.value,
                )
            }
        } finally {
            app.settings.update(original)
        }
    }

    @Test fun galleryShortcutSharesThePreferenceAndKeepsTheFilteredCardInView() {
        val app = resetDemoApp(ProviderProfile.Presets.first { it.kind == ProviderKind.MOCK })
        val original = app.settings.appearance.value
        app.settings.update(original.copy(elementLook = ElementLook.PLAIN))
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                if (compose.onAllNodesWithTag("nav-components").fetchSemanticsNodes().isNotEmpty()) {
                    compose.onNodeWithTag("nav-components").performClick()
                } else {
                    compose.onNodeWithTag("history-open").performClick()
                    compose.onNodeWithTag("drawer-components").performClick()
                }
                compose.onNodeWithTag("gallery-filter-conversation").performClick()
                compose.onNodeWithTag("gallery").performScrollToKey("context")
                compose.onNodeWithTag("gallery-card-context").assertIsDisplayed()
                compose.onNodeWithTag("gallery-element-look").performClick()
                compose.onNodeWithTag("gallery-look-plain").assertIsSelected()
                compose.onNodeWithTag("gallery-look-mist").performScrollTo().performClick()
                compose.onNodeWithTag("gallery-filter-conversation").assertIsSelected()
                compose.onNodeWithTag("gallery-card-context").assertIsDisplayed()
                assertEquals(original.copy(elementLook = ElementLook.MIST), AppSettings(app).appearance.value)
                compose.onNodeWithTag("gallery-element-look").performClick()
                compose.onNodeWithTag("gallery-look-mist").assertIsSelected()
            }
        } finally {
            app.settings.update(original)
        }
    }
}

@RunWith(AndroidJUnit4::class)
class ElementLookLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun allFourRadioTargetsAreReachableOnANarrowPaneWithLargeType() {
        val app = ApplicationProvider.getApplicationContext<DemoApplication>()
        var selected by mutableStateOf(ElementLook.PLAIN)
        compose.setContent {
            AiElementsTheme(dynamicColor = false) {
                val density = LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(density, 1.6f)) {
                    Column(Modifier.width(290.dp).height(340.dp).verticalScroll(rememberScrollState())) {
                        ElementLookPicker(selected) { selected = it }
                    }
                }
            }
        }
        for (look in ElementLook.entries) {
            compose.onNodeWithTag("element-look-${look.id}").performScrollTo().assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assertContentDescriptionContains(app.getString(look.label), substring = true)
                .performClick().assertIsSelected()
        }
    }
}
