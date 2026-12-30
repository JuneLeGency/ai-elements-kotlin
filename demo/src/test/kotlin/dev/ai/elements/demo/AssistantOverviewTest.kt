package dev.ai.elements.demo

import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.demo.data.CapabilitySettings
import dev.ai.elements.demo.data.ResearchSettings
import dev.ai.elements.demo.data.SearchService
import dev.ai.elements.demo.data.SearchSettings
import org.junit.Assert.*
import org.junit.Test

class AssistantOverviewTest {
    private val model = ProviderProfile("private-profile", "private-name", ProviderKind.OPENAI, "https://private.invalid", "private-model")
    private val settings = CapabilitySettings(
        search = SearchSettings(enabled = true, tasks = true, service = SearchService.WIKIPEDIA, revision = "private-revision"),
        research = ResearchSettings(web = true, guides = true, tasks = true, revision = "private-policy", hosts = setOf("private.invalid")),
    )

    @Test fun onlyTheStockPromptChangesAndTheOriginalIdentityIsUntouched() {
        val presentation = model.forChatPresentation()
        assertEquals(ProviderProfile.DEFAULT_SYSTEM_PROMPT, model.systemPrompt)
        assertNotEquals(model.systemPrompt, presentation.systemPrompt)
        assertEquals(model, presentation.copy(systemPrompt = model.systemPrompt))
        for (other in listOf(model.copy(systemPrompt = "custom"), model.copy(systemPrompt = ""),
            model.copy(kind = ProviderKind.AG_UI))) assertSame(other, other.forChatPresentation())
    }

    @Test fun onlyEnabledPersonalRoutesDescribeBackgroundWorkAndTheSelectedDestination() {
        assertTrue("background" in model.forChatPresentation(personal = true).systemPrompt)
        assertFalse("background" in model.copy(useTools = false).forChatPresentation(personal = true).systemPrompt)
        assertFalse("background" in model.forChatPresentation().systemPrompt)
        val silent = assistantOverview(model, settings, reportInChat = false)
        assertTrue("task center" in silent)
        assertFalse("report back in this chat" in silent)
        assertTrue("report back in this chat" in assistantOverview(model, settings, reportInChat = true))
    }

    @Test fun capabilityExamplesAreBoundToTheIntendedDestination() {
        val task = assistantOverview(model, settings)
        assertTrue("in the background" in task && "check a calculation" in task && "publish a file" in task)
        assertTrue("search the web" in task && "permitted web pages" in task && "local guides" in task)
        assertFalse("private" in task)
        val inline = assistantOverview(model, settings, setOf("calculate", "private-plugin", "web_fetch"))
        assertTrue("check a calculation" in inline && "permitted web pages" in inline)
        assertFalse("publish a file" in inline || "search the web" in inline || "background" in inline || "private" in inline)
    }

    @Test fun foregroundOnlyAndOfflineSettingsNeverPromiseOnlineWork() {
        val restricted = settings.copy(builtinTools = false, workspaceFiles = false, planning = false,
            search = settings.search.copy(tasks = false), research = settings.research.copy(tasks = false))
        val task = assistantOverview(model, restricted)
        assertTrue("background" in task)
        assertFalse("calculation" in task || "file" in task || "web" in task || "guides" in task || "plan" in task)
        for (search in listOf(settings.search.copy(service = SearchService.SAMPLE), settings.search.copy(service = SearchService.BRAVE))) {
            assertFalse("search the web" in assistantOverview(model, settings.copy(search = search)))
        }
        for (profile in listOf(model.copy(useTools = false), model.copy(kind = ProviderKind.AG_UI))) {
            val plain = assistantOverview(profile, settings)
            assertFalse("background" in plain || "calculation" in plain || "web" in plain || "file" in plain)
        }
    }
}
