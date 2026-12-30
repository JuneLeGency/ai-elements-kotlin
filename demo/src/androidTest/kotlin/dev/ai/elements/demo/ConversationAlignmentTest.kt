package dev.ai.elements.demo

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.test.assertIsDisplayed
import dev.ai.elements.ui.chat.ConversationReportNavigator
import dev.ai.elements.ui.chat.LocalConversationReportNavigator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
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

    @Test fun explicitReportNavigationTracksCheckpointsAndDoesNotFightReading() {
        val navigator = ConversationReportNavigator()
        val messages = (1..80).map { i ->
            Message("m$i", if (i % 2 == 0) Role.ASSISTANT else Role.USER,
                listOf(TextPart("p$i", "Message $i")), createdAt = i * 10L)
        }
        val reports = mutableStateOf(listOf(
            ConversationReport("target", 795) { Text("Replaced") },
            ConversationReport("other", 0) { Text("First") },
            ConversationReport("target", 245) { Text("Target") },
        ))
        val attached = mutableStateOf(true)
        lateinit var scope: CoroutineScope
        lateinit var list: LazyListState
        compose.setContent {
            scope = rememberCoroutineScope()
            list = rememberLazyListState()
            if (attached.value) CompositionLocalProvider(
                LocalConversationReportNavigator provides navigator,
                LocalConversationReports provides reports.value,
            ) {
                Conversation(ChatState(messages = messages), listState = list, onRestoreCheckpoint = {})
            }
        }
        fun reveal(id: String, expected: Boolean) {
            var result: Boolean? = null
            compose.runOnIdle { scope.launch { result = navigator.reveal(id) } }
            compose.waitForIdle()
            compose.runOnIdle { assertEquals(expected, result) }
        }
        compose.waitForIdle()
        compose.runOnIdle { assertTrue(!list.canScrollForward) }
        reveal("target", true)
        compose.onNodeWithText("Target").assertIsDisplayed()
        val before = compose.runOnIdle { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }
        compose.runOnIdle {
            reports.value = reports.value + ConversationReport("tail", 900) { Text("Latest") }
        }
        reveal("unknown", false)
        compose.runOnIdle { assertEquals(before, list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset) }
        compose.onNodeWithText("Target").assertIsDisplayed()
        reveal("tail", true)
        compose.onNodeWithText("Latest").assertIsDisplayed()
        reveal("other", true)
        compose.onNodeWithText("First").assertIsDisplayed()
        val gap = compose.onNodeWithText("Message 1", true).getBoundsInRoot().top -
            compose.onNodeWithText("First").getBoundsInRoot().bottom
        assertTrue("A leading report needs turn spacing before the first message", gap >= 12.dp)
        compose.runOnIdle { attached.value = false }
        reveal("target", false)
    }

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
