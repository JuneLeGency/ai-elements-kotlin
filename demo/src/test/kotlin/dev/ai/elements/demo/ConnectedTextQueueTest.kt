package dev.ai.elements.demo

import dev.ai.elements.harness.runtime.AgentTask
import org.junit.Assert.*
import org.junit.Test

class ConnectedTextQueueTest {
    @Test fun validityIsBoundToOriginalCreationAndFailsClosedOnRollback() {
        assertEquals(86_400_000L, connectedTextRemaining(10, 10))
        assertEquals(1L, connectedTextRemaining(10, 86_400_009))
        assertEquals(0L, connectedTextRemaining(10, 86_400_010))
        assertEquals(0L, connectedTextRemaining(10, 9))
        assertEquals(0L, connectedTextRemaining(Long.MIN_VALUE, Long.MAX_VALUE))
    }

    @Test fun onlyExplicitRoutesMatchAndPromptCannotOpenTheGate() {
        val task = AgentTask("t", "chat", "run", "assistant", "/connected:fake", 1)
        assertFalse(task.isConnectedText)
        assertFalse(task.copy(agent = "scheduled:assistant").isConnectedText)
        assertTrue(task.copy(agent = "assistant/parent:p/connected:v/spend:budget").isConnectedText)
    }
}
