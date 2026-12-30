package dev.ai.elements.demo

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import dev.ai.elements.core.chat.ChatState
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.ui.chat.Conversation
import dev.ai.elements.ui.chat.ConversationReport
import dev.ai.elements.ui.chat.LocalConversationAlignment
import dev.ai.elements.ui.chat.LocalConversationReports
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ConversationAlignmentTest {
    @get:Rule val compose = createComposeRule()

    @Test fun shortMessagesAndReportsMoveTogetherWithoutChangingOrder() {
        val alignment = mutableStateOf<Alignment.Vertical?>(null)
        val state = ChatState(messages = listOf(Message("q", Role.USER, listOf(TextPart("p", "Question")))))
        val report = ConversationReport("r", Long.MAX_VALUE) { Text("Receipt") }
        compose.setContent {
            CompositionLocalProvider(
                LocalConversationAlignment provides (alignment.value ?: LocalConversationAlignment.current),
                LocalConversationReports provides listOf(report),
            ) {
                Conversation(state, contentPadding = PaddingValues(12.dp))
            }
        }
        val viewport = compose.onNodeWithTag("conversation").getBoundsInRoot()
        fun y(value: Alignment.Vertical?): Float {
            compose.runOnIdle { alignment.value = value }
            val question = compose.onNodeWithText("Question", useUnmergedTree = true).getBoundsInRoot()
            val receipt = compose.onNodeWithText("Receipt").getBoundsInRoot()
            assertTrue(question.bottom <= receipt.top)
            if (value == null) assertEquals(12f, (viewport.bottom - receipt.bottom).value, 1f)
            return (question.top - viewport.top).value
        }
        val bottom = y(null)
        val top = y(Alignment.Top)
        assertTrue(top in 12f..48f)
        assertTrue(bottom > top)
        assertEquals((top + bottom) / 2, y(Alignment.CenterVertically), 1f)
        assertEquals(bottom, y(Alignment.Bottom), 1f)
    }
}
