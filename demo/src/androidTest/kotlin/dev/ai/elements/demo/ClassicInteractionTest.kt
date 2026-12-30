package dev.ai.elements.demo

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatController
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.InputRequest
import dev.ai.elements.core.chat.InputResponse
import dev.ai.elements.ui.chat.Chat
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ClassicInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun switchingChatsRejectsTheOldApprovalButTheNewCardStillWorks() {
        val decisions = mutableListOf<Boolean>()
        lateinit var chat: ChatController
        compose.setContent {
            val scope = rememberCoroutineScope()
            chat = remember {
                ChatController({ human -> ChatBackend { flow {
                    emit(ChatEvent.ToolInputAvailable("same", "lookup", "{}"))
                    emit(ChatEvent.ToolApprovalRequest("same"))
                    val granted = human.approve("same")
                    decisions += granted
                    emit(if (granted) ChatEvent.ToolApproved("same") else ChatEvent.ToolDenied("same"))
                    emit(ChatEvent.TextDelta("t", if (granted) "Unexpected" else "Declined"))
                } } }, scope)
            }
            Chat(chat, voiceMode = false)
        }
        compose.runOnIdle { chat.send("First") }
        compose.onNodeWithTag("approve").assertIsDisplayed()
        val first = compose.runOnIdle { chat.state.value }
        compose.runOnIdle {
            chat.load(emptyList())
            chat.send("Second")
        }
        compose.onNodeWithText("Second").assertIsDisplayed()
        compose.runOnIdle {
            assertFalse(chat.decideFromSnapshot(first, "same", dev.ai.elements.core.chat.ToolDecision(true)))
        }
        compose.onNodeWithTag("deny").assertIsEnabled().performClick()
        compose.onNodeWithText("Declined").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf(false), decisions) }
    }

    @Test fun replacingAFormWithTheSameIdDoesNotCarryAnswersOrSubmissionState() {
        val schema = Json.parseToJsonElement(
            """{"type":"object","properties":{"city":{"type":"string"}},"required":["city"]}""",
        ).jsonObject
        val results = mutableListOf<String>()
        lateinit var chat: ChatController
        compose.setContent {
            val scope = rememberCoroutineScope()
            chat = remember {
                ChatController({ human ->
                    ChatBackend { flow {
                        for (label in listOf("Origin", "Destination")) {
                            val reply = human.input(InputRequest("city", label, schema)) as InputResponse.Accept
                            results += requireNotNull(reply.content).getValue("city").jsonPrimitive.content
                        }
                        emit(ChatEvent.TextDelta("answer", "Trip ready"))
                    } }
                }, scope)
            }
            Chat(chat, voiceMode = false)
        }
        compose.runOnIdle { chat.send("Plan") }
        compose.onNodeWithText("Origin").assertIsDisplayed()
        val first = compose.runOnIdle { chat.state.value }
        compose.onNodeWithTag("input-field-city").performTextReplacement("Osaka")
        compose.onNodeWithTag("input-submit").performClick()
        compose.onNodeWithText("Destination").assertIsDisplayed()
        compose.runOnIdle { assertFalse(chat.answerFromSnapshot(first, "city", InputResponse.Decline)) }
        compose.onAllNodes(hasText("Osaka")).assertCountEquals(0)
        compose.onNodeWithTag("input-field-city").performTextReplacement("Tokyo")
        compose.onNodeWithTag("input-submit").assertIsEnabled().performClick()
        compose.onNodeWithText("Trip ready").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf("Osaka", "Tokyo"), results) }
    }
}
