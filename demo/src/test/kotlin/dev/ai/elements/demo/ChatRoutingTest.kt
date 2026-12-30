package dev.ai.elements.demo

import dev.ai.elements.demo.data.ExecutionMode
import org.junit.Assert.*
import org.junit.Test

class ChatRoutingTest {
    @Test fun onlyExplicitBackgroundCommandsBypassAutoClassification() {
        for (text in listOf("请在后台帮我整理费用", "后台：计算合计", "Background: compare")) {
            assertTrue(requestsBackground(text))
        }
        for (text in listOf("你可以做什么啊", "怎么在后台执行？", "请解释“请在后台帮我”", "不要在后台执行", "后台：")) {
            assertFalse(requestsBackground(text))
        }
    }

    @Test fun layoutNeverSelectsTheExecutorAndAttachmentsStayInChat() {
        for (personal in listOf(false, true)) {
            for ((mode, expected) in mapOf(
                ExecutionMode.INLINE to SendTarget.CHAT,
                ExecutionMode.BACKGROUND to SendTarget.TASK,
                ExecutionMode.AUTO to SendTarget.ROUTER,
            )) {
                val route = ChatRouting(personal, mode, canDelegate = true, textOnly = true, waiting = false)
                assertEquals(expected, route.primary)
                assertEquals(if (expected == SendTarget.TASK) SendTarget.CHAT else SendTarget.TASK, route.alternative)
                assertEquals(personal || mode != ExecutionMode.INLINE, route.showTaskControls)
                assertEquals(personal || mode == ExecutionMode.AUTO, route.acceptCommands)
                val file = ChatRouting(personal, mode, canDelegate = true, textOnly = false, waiting = false)
                assertEquals(SendTarget.CHAT, file.primary)
                assertFalse(file.acceptCommands)
                assertNull(file.alternative)
                val unsupported = ChatRouting(personal, mode, canDelegate = false, textOnly = true, waiting = false)
                assertEquals(SendTarget.CHAT, unsupported.primary)
                assertNull(unsupported.alternative)
                val waiting = ChatRouting(personal, mode, canDelegate = true, textOnly = true, waiting = true)
                assertTrue(waiting.showTaskControls)
                assertNull(waiting.alternative)
            }
        }
    }
}
