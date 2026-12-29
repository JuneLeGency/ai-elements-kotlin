package dev.ai.elements.demo

import dev.ai.elements.core.chat.AgentTaskStatus
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class ReportCoverageTest {
    @Test fun persistedCoverageDistinguishesLegacyReceiptsAndReclipping() {
        val old = TaskReport("task", "run", "chat", AgentTaskStatus.COMPLETED, "goal", "text", 1L)
        for ((flag, expected) in listOf(null to "unknown", false to "reported_text", true to "excerpt")) {
            val receipt = Json.decodeFromString<TaskReport>(Json.encodeToString(old.copy(summaryTruncated = flag)))
            assertEquals(expected, receipt.coverage("text"))
            assertEquals("excerpt", receipt.coverage("te"))
        }
    }
}
