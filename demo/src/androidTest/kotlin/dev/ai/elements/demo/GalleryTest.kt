package dev.ai.elements.demo

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.ai.elements.demo.ui.GalleryScreen
import dev.ai.elements.ui.theme.AiElementsTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Components screen: filter by category, and interactive samples work. */
@RunWith(AndroidJUnit4::class)
class GalleryTest {
    @get:Rule val compose = createComposeRule()

    /** The registry the docs catalog is generated from: every title has a sample, ids are unique, every group is used. */
    @Test fun catalog_everySampleHasContent_uniqueIds_everyGroupUsed() {
        val catalog = dev.ai.elements.demo.ui.GalleryCatalog // looking up a missing sample throws
        org.junit.Assert.assertEquals(catalog.size, catalog.map { it.id }.toSet().size)
        org.junit.Assert.assertEquals(dev.ai.elements.demo.ui.GalleryCategory.entries.toList(), catalog.map { it.category }.distinct())
        org.junit.Assert.assertTrue(catalog.all { it.summary.isNotBlank() && it.api.isNotBlank() })
    }

    @Test fun conversationPreviewIsVisibleDirectly() {
        compose.setContent { AiElementsTheme(dynamicColor = false) { GalleryScreen() } }
        compose.onNodeWithTag("gallery").performScrollToKey("conversation")
        compose.onNodeWithTag("conversation").assertIsDisplayed()
    }

    @Test fun narrowPaneKeepsDirectPreviewAndKeyboardFilterTraversal() {
        lateinit var inputMode: InputModeManager
        compose.setContent {
            inputMode = LocalInputModeManager.current
            AiElementsTheme(dynamicColor = false) {
                Box(Modifier.widthIn(max = 420.dp)) { GalleryScreen() }
            }
        }
        compose.onNodeWithTag("conversation").assertIsDisplayed()
        val allFilter = compose.onNodeWithTag("gallery-filter-all")
        compose.runOnIdle { check(inputMode.requestInputMode(InputMode.Keyboard)) }
        allFilter.performSemanticsAction(SemanticsActions.RequestFocus)
        allFilter.assertIsFocused()
        allFilter.performKeyInput { pressKey(Key.Tab) }
        val conversationFilter = compose.onNodeWithTag("gallery-filter-conversation")
        conversationFilter.assertIsFocused()
        conversationFilter.performKeyInput { pressKey(Key.Enter) }
        conversationFilter.assertIsSelected()
        compose.onNodeWithTag("gallery-section-content").assertDoesNotExist()
    }

    @Test fun filterShowsOneCategory_jsxFormSendsItsAction() {
        compose.setContent { AiElementsTheme(dynamicColor = false) { GalleryScreen() } }
        compose.onNodeWithTag("gallery-section-conversation").assertIsDisplayed()
        compose.onNodeWithTag("gallery-filters").performScrollToKey("generative-ui")
        compose.onNodeWithTag("gallery-filter-generative-ui").performClick()
        compose.onNodeWithTag("gallery-section-generative-ui").assertIsDisplayed()
        compose.onNodeWithTag("gallery-section-conversation").assertDoesNotExist()
        // A JSX sample: the button's onClick={subscribe} reaches the host with the data model.
        compose.onNodeWithTag("gallery").performScrollToKey("jsx-form")
        compose.onNodeWithText("Subscribe").performClick()
        compose.waitUntil(3_000) { compose.onAllNodes(hasText("Action → subscribe", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        // On a phone the chip row has scrolled "All" out of view.
        compose.onNodeWithTag("gallery-filters").performScrollToKey("all")
        compose.onNodeWithTag("gallery-filter-all").performClick()
        compose.onNodeWithTag("gallery-section-conversation").assertIsDisplayed()
    }
}
