package dev.ai.elements.demo

import dev.ai.elements.core.model.ToolCategory
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.demo.data.ResearchSettings
import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.runTool
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class WebReadConsentTest {
    private val research = ResearchSettings(web = true, tasks = true, hosts = setOf("docs.example"), revision = "r1")
    private fun read(url: String) = ToolPart("id", "web_fetch", input = """{"url":"$url"}""",
        location = url, category = ToolCategory.FETCH)

    @Test fun directChatRequiresItsOwnOptInAndTheExactLocalPage() {
        val page = read("https://docs.example/start")
        val background = research.copy(automaticPages = setOf(requireNotNull(page.location)))
        assertFalse(background.permitsChatRead(page))
        val direct = background.copy(automaticInChat = true, tasks = false)
        assertTrue(direct.permitsChatRead(page))
        assertNull(webReadHost(page, direct))
        assertFalse(direct.permitsChatRead(read("https://docs.example/other")))
        assertFalse(direct.permitsChatRead(page.copy(source = "remote")))
        assertFalse(direct.permitsChatRead(page.copy(category = ToolCategory.EDIT)))
        assertFalse(direct.copy(revision = "").permitsChatRead(page))
        assertFalse(direct.copy(web = false).permitsChatRead(page))
        assertFalse(direct.copy(hosts = emptySet()).permitsChatRead(page))
    }

    @Test fun foregroundReviewChecksEachCallAndHonorsRevocation() = runBlocking {
        val url = "https://docs.example/start"
        val policy = research.copy(automaticPages = setOf(url), automaticInChat = true, tasks = false)
        val prompts = mutableListOf<String>()
        val visits = mutableListOf<String>()
        var valid = true
        val review = chatReadApprover(ToolApprover { prompts += it; false }, policy) { valid }
        val reader = object : AgentTool {
            override val name = "web_fetch"
            override val description = name
            override val parameters = JsonObject(emptyMap())
            override val requiresApproval = true
            override fun categoryFor(arguments: JsonObject) = ToolCategory.FETCH
            override fun locationFor(arguments: JsonObject) = arguments.getValue("url").jsonPrimitive.content
            override suspend fun execute(arguments: JsonObject): String {
                visits += locationFor(arguments)
                return "ok"
            }
        }
        flow<ChatEvent> {
            runTool(listOf(reader), review, "exact", reader.name, read(url).input)
            runTool(listOf(reader), review, "sibling", reader.name, read("$url/other").input)
            valid = false
            runTool(listOf(reader), review, "expired", reader.name, read(url).input)
        }.toList()
        assertFalse(review.decide("remote").approved)
        assertEquals(listOf("sibling", "remote"), prompts)
        assertEquals(listOf(url), visits)
    }

    @Test fun onlyAnonymousCanonicalReadsOfTheExactHostAreEligible() {
        val original = read("https://docs.example/start")
        assertEquals("docs.example", webReadHost(original, research))
        for (url in listOf("http://docs.example/start", "https://sub.docs.example/path", "https://docs.example.evil/path",
            "https://user@docs.example/start", "https://docs.example:8443/a", "https://docs.example/start?token=x",
            "https://docs.example/start#section", "https://docs.example/a/../b")) {
            assertNull(webReadHost(read(url), research))
        }
        for (other in listOf(original.copy(name = "other"), original.copy(category = ToolCategory.EDIT),
            original.copy(source = "mcp"), original.copy(location = "https://docs.example/other"),
            original.copy(input = """{"url":"https://docs.example/start","body":"private"}"""))) {
            assertNull(webReadHost(other, research))
        }
        assertNull(webReadHost(original, research.copy(tasks = false)))
        assertNull(webReadHost(original, research.copy(web = false)))
    }
}
