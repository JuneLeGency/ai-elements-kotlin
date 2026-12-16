package dev.ai.elements.demo

import dev.ai.elements.demo.data.ExecutionMode
import org.junit.Assert.*
import org.junit.Test

class ChatRoutingTest {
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
