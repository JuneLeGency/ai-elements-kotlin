package dev.ai.elements.demo

import dev.ai.elements.core.model.ToolCategory
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.demo.data.ResearchSettings
import org.junit.Assert.*
import org.junit.Test

class WebReadConsentTest {
    private val research = ResearchSettings(web = true, tasks = true, hosts = setOf("docs.example"), revision = "r1")
    private fun read(url: String) = ToolPart("id", "web_fetch", input = """{"url":"$url"}""",
        location = url, category = ToolCategory.FETCH)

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
