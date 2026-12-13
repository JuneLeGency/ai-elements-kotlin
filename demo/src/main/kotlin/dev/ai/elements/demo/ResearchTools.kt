package dev.ai.elements.demo

import android.content.res.AssetManager
import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.Capability
import dev.ai.elements.demo.data.AgentsStore
import dev.ai.elements.demo.data.ResearchSettings
import dev.ai.elements.harness.knowledge.KnowledgeDocument
import dev.ai.elements.harness.knowledge.KnowledgeProvider
import dev.ai.elements.harness.knowledge.KnowledgeSearch
import dev.ai.elements.harness.knowledge.LocalKnowledge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/** The app selects only its bundled, public guides. No access to chat data or workspace files. */
internal class ResearchTools(private val assets: AssetManager, private val settings: AgentsStore) {
    private val guides by lazy {
        val docs = listOf("", "zh/").flatMap { language ->
            listOf("harness", "personal-agent").map { page ->
                val path = "${language}guides/$page"
                val lines = assets.open("reference/$path.md").bufferedReader().use { it.readLines() }
                val text = lines.filterNot { it.startsWith("--8<--") || it.startsWith("```") }.joinToString("\n")
                KnowledgeDocument(lines.first().removePrefix("# "), text, "https://junelegency.github.io/ai-elements-kotlin/$path/")
            }
        }
        LocalKnowledge(docs)
    }

    fun capabilities(snapshot: ResearchSettings): List<Capability> = buildList {
        if (snapshot.web) add(guarded(snapshot, snapshot.webReader()))
        if (snapshot.guides) {
            val provider = KnowledgeProvider { query, limit ->
                val index = withContext(Dispatchers.IO) { guides }
                index.search(query, limit)
            }
            add(guarded(snapshot, KnowledgeSearch(provider, requiresApproval = false)))
        }
    }

    private fun guarded(snapshot: ResearchSettings, capability: Capability) = object : Capability by capability {
        override suspend fun tools() = capability.tools().map { tool ->
            object : AgentTool by tool {
                override suspend fun execute(arguments: JsonObject): String {
                    check(settings.settings.value.research == snapshot) { "Research permission changed." }
                    return tool.execute(arguments)
                }
            }
        }
    }
}
