package dev.ai.elements.ui

import dev.ai.elements.core.model.ToolCategory
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.ui.chat.approvalTarget
import org.junit.Assert.*
import org.junit.Test

class ApprovalTargetTest {
    @Test fun neverHideOtherParametersOrConflictingDestinations() {
        val url = "https://example.org/source?lang=en"
        val request = ToolPart("id", "read", input = """{"url":"$url"}""", category = ToolCategory.FETCH, location = url)
        assertEquals(url, request.approvalTarget())
        assertNull(request.copy(input = """{"url":"$url","body":"x"}""").approvalTarget())
        assertNull(request.copy(location = "https://elsewhere.org").approvalTarget())
        assertNull(request.copy(category = null).approvalTarget())
        val credentials = "https://somebody@example.org/doc"
        assertNull(request.copy(location = credentials, input = """{"url":"$credentials"}""").approvalTarget())
    }
}
