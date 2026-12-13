package dev.ai.elements.harness.search

import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.provider.openai.ResponsesWebSearch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class SearchModeTest {
    @Test fun selectOnlyBeforeDispatchAndRespectApproval() {
        assertEquals(SearchMode.DISABLED, SearchMode.DISABLED.resolve(true, true))
        assertEquals(SearchMode.EXTERNAL, SearchMode.EXTERNAL.resolve(true, true, false))
        assertEquals(SearchMode.EXTERNAL, SearchMode.AUTO.resolve(true, true))
        assertEquals(SearchMode.EXTERNAL, SearchMode.AUTO.resolve(false, true, false))
        assertEquals(SearchMode.NATIVE, SearchMode.AUTO.resolve(true, true, false))
        assertEquals(SearchMode.NATIVE, SearchMode.NATIVE.resolve(true, false, false))
        assertTrue(runCatching { SearchMode.AUTO.resolve(false, false) }.isFailure)
        assertTrue(runCatching { SearchMode.NATIVE.resolve(true, true) }.isFailure)
        assertTrue(runCatching { SearchMode.NATIVE.resolve(false, true, false) }.isFailure)
        assertTrue(runCatching { SearchMode.EXTERNAL.resolve(true, false, false) }.isFailure)
    }

    @Test fun bindingRejectsDoubleRegistrationAndWrongTransport() = runTest {
        val profile = ProviderProfile("model", "test", ProviderKind.OPENAI_RESPONSES, "https://api.openai.com/v1", "gpt-5.2")
        val binding = profile.responsesSearchModel("test", ResponsesWebSearch())
        val tools = WebSearch(WebSearchProvider { error("must not run") }).tools()
        assertTrue(runCatching { binding.backend(tools, "", ToolApprover.AlwaysApprove) }.isFailure)
        for (wrong in listOf(profile.copy(useTools = false), profile.copy(kind = ProviderKind.AG_UI))) {
            assertTrue(runCatching { wrong.responsesSearchModel("key", ResponsesWebSearch()) }.isFailure)
        }
    }
}
