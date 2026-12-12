package dev.ai.elements.demo

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import org.junit.Assert.assertEquals

/** Set the whole draft without opening and dismissing the IME as a task dialog closes. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeTestRule.submitTaskText(
    text: String,
    action: String = "send-button",
    field: String = "prompt-input",
) {
    val input = onNodeWithTag(field)
    input.performTextReplacement(text)
    assertEquals(text, input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    waitUntilAtLeastOneExists(hasTestTag(action) and isEnabled(), 10_000)
    onNodeWithTag(action).performClick()
}
