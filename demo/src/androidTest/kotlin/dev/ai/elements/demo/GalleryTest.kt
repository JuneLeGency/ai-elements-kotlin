package dev.ai.elements.demo

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextReplacement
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

    @Test fun financeDemoExplainsLiquidityAndRecalculatesWithoutMaturities() {
        compose.setContent { AiElementsTheme(dynamicColor = false) { GalleryScreen() } }
        compose.onNodeWithTag("gallery-finance-demo").performClick()
        compose.onNodeWithText("¥62,440").assertIsDisplayed()
        compose.onNodeWithTag("finance-maturity").performClick()
        compose.onNodeWithText("¥2,440").assertIsDisplayed()
        compose.onNodeWithText("当前测算还差 ¥27,560。可查看到期存款、账单和保费明细。").assertIsDisplayed()
        compose.onNodeWithTag("finance-demo").performScrollToKey("term")
        compose.onNodeWithTag("finance-term").performClick()
        compose.onNodeWithText("存款本金").assertIsDisplayed()
        compose.onNodeWithText("未来 90 天").assertIsDisplayed()
        compose.onNodeWithText("本金 60,000 元。现金流测算只计本金，提前支取的利息以银行规则为准。").assertIsDisplayed()
    }

    @Test fun playgroundStepsCapturesActionsAndReportsUnsupportedComponents() {
        compose.setContent { AiElementsTheme(dynamicColor = false) { GalleryScreen() } }
        compose.onNodeWithTag("gallery-a2ui-playground").performClick()
        repeat(2) { compose.onNodeWithTag("a2ui-playground-step").performScrollTo().performClick() }
        compose.onNodeWithText("Three items to review").assertDoesNotExist()
        compose.onNodeWithTag("a2ui-playground-step").performScrollTo().performClick()
        compose.onNodeWithText("Three items to review").assertExists()
        compose.onNodeWithText("Review checklist").performScrollTo().performClick()
        compose.onNode(hasTestTag("a2ui-playground-action") and hasText("review_checklist", substring = true)).assertExists()

        compose.onNodeWithTag("a2ui-playground-source").performScrollTo().performTextReplacement(
            """{"version":"1.0","createSurface":{"surfaceId":"invalid"}}
               {"version":"1.0","updateComponents":{"surfaceId":"invalid","components":[{"id":"root","component":"UnknownWidget"}]}}""",
        )
        compose.onNodeWithTag("a2ui-playground-preview").performScrollTo().performClick()
        compose.onNodeWithTag("a2ui-playground-error").assertExists()
        compose.onNodeWithText("Unsupported component: UnknownWidget", substring = true).assertExists()
        compose.onNodeWithTag("a2ui-playground-action").assertDoesNotExist()
    }

    @Test fun appointmentFiltersReviewsAndConfirms() {
        val compact = mutableStateOf(true)
        compose.setContent {
            AiElementsTheme(dynamicColor = false) {
                Box(Modifier.widthIn(max = if (compact.value) 360.dp else 800.dp)) { GalleryScreen() }
            }
        }
        compose.onNodeWithTag("gallery-appointment-demo").performClick()
        compose.onNodeWithTag("appointment-panes-stacked").assertExists()
        compose.onNodeWithText("Online").performScrollTo().performClick()
        compose.onNodeWithText("View Central studio").assertDoesNotExist()
        compose.onNodeWithText("View Online consultation").performScrollTo().performClick()
        compose.onNodeWithText("Review appointment").assertDoesNotExist()
        compose.onNodeWithText("Tue 17:00").performScrollTo().performClick()
        if (androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                .targetContext.resources.configuration.screenWidthDp >= 680
        ) {
            compose.runOnIdle { compact.value = false }
            compose.onNodeWithTag("appointment-panes-wide").assertExists()
        }
        compose.onNodeWithText("Review appointment").performScrollTo().performClick()
        compose.onNodeWithText("Change selection").performScrollTo().performClick()
        compose.onNodeWithText("Review appointment").performScrollTo().performClick()
        compose.onNodeWithText("Confirm demo appointment").performScrollTo().performClick()
        compose.onNodeWithText("Demo appointment confirmed").assertExists()
        compose.onNodeWithText("Start over").performScrollTo().performClick()
        compose.onNodeWithText("View Central studio").assertExists()
    }

    @Test fun appointmentPaginatesAndRecoversFromEmptySearch() {
        compose.setContent { AiElementsTheme(dynamicColor = false) { GalleryScreen() } }
        compose.onNodeWithTag("gallery-appointment-demo").performClick()
        fun click(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

        compose.onNodeWithText("Page 1 of 2").assertExists()
        click("View Central studio")
        click("Tue 10:00")
        click("Next page")
        compose.onNodeWithText("View Online consultation").assertExists()
        compose.onNodeWithText("View Central studio").assertDoesNotExist()
        compose.onNodeWithText("Review appointment").assertExists()
        click("Previous page")
        compose.onNodeWithText("Page 1 of 2").assertExists()
        compose.onNodeWithText("Review appointment").assertExists()

        compose.onNodeWithTag("a2ui-query").performScrollTo().performTextReplacement("unmatched venue")
        click("Search")
        compose.onNodeWithText("No matching appointments").assertExists()
        compose.onNodeWithText("Review appointment").assertDoesNotExist()
        click("Clear search")
        compose.onNodeWithText("View Central studio").assertExists()
        compose.onNodeWithText("No matching appointments").assertDoesNotExist()
        compose.onNodeWithText("Demo appointment confirmed").assertDoesNotExist()
    }

    @Test fun financeCatalogRendersAndAppliesAnActionUpdate() {
        compose.setContent { AiElementsTheme(dynamicColor = false) { GalleryScreen() } }
        compose.onNodeWithTag("gallery-finance-demo").performClick()
        compose.onNodeWithTag("finance-demo").performScrollToKey("a2ui-finance-preview")
        compose.onNodeWithText("基金 · 近 7 日模拟净值").assertExists()
        compose.onNodeWithText("存款方案").assertExists()
        compose.onNodeWithText("近 30 日").performScrollTo().performClick()
        compose.onNodeWithText("基金 · 近 30 日模拟净值").assertExists()
        compose.onNodeWithTag("finance-a2ui-action").performScrollTo().performClick()
        compose.onNodeWithText("到期后计入可用资金，测算只含本金。").assertExists()
        compose.onNodeWithText("小计 ¥82,000").assertExists()
        compose.onNodeWithText("核对选择").performScrollTo().performClick()
        compose.onNodeWithText("请先选择一种到期处理方式。").assertExists()
        compose.onNodeWithText("续存本金").performScrollTo().performClick()
        compose.onNodeWithText("核对选择").performScrollTo().performClick()
        compose.onNodeWithText("请核对：¥60,000 本金到期后续存本金。").assertExists()
        compose.onNodeWithText("确认模拟提交").performScrollTo().performClick()
        compose.onNodeWithText("模拟提交成功：续存本金。").assertExists()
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
