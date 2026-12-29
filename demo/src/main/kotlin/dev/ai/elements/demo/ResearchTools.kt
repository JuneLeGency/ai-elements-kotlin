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
    private val documents by lazy {
        listOf("", "zh/").flatMap { language ->
            listOf("harness", "personal-agent").map { page ->
                val path = "${language}guides/$page"
                val lines = assets.open("reference/$path.md").bufferedReader().use { it.readLines() }
                val text = lines.filterNot { it.startsWith("--8<--") || it.startsWith("```") }.joinToString("\n")
                KnowledgeDocument(lines.first().removePrefix("# "), text, "https://junelegency.github.io/ai-elements-kotlin/$path/")
            }
        }
    }
    private val guides by lazy { LocalKnowledge(documents) }

    suspend fun fragmentLookup(snapshot: ResearchSettings): AgentTool {
        require(snapshot.guides && snapshot.taskGrant != null)
        val provider = KnowledgeProvider { query, limit ->
            withContext(Dispatchers.Default) { guideFragments(documents, query, limit) }
        }
        return fragmentTool(guarded(snapshot, KnowledgeSearch(provider, maxUses = 1, requiresApproval = false)))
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

    private inner class GuardedRead(
        private val tool: AgentTool, val snapshot: ResearchSettings, val web: Boolean,
    ) : AgentTool by tool {
        override suspend fun execute(arguments: JsonObject): String {
            check(settings.settings.value.research == snapshot) { "Research permission changed." }
            return tool.execute(arguments)
        }
    }

    fun trustedReader(tools: List<AgentTool>, policy: ResearchSettings): Boolean {
        val reader = tools.singleOrNull { it.name == "web_fetch" } as? GuardedRead ?: return false
        return reader.web && reader.snapshot == policy
    }

    private fun guarded(snapshot: ResearchSettings, capability: Capability) = object : Capability by capability {
        override suspend fun tools() = capability.tools().map { tool ->
            GuardedRead(tool, snapshot, capability is dev.ai.elements.harness.fetch.WebFetch)
        }
    }
}

internal const val GUIDE_FRAGMENTS = "search_guide_fragments"

internal suspend fun fragmentTool(search: Capability): AgentTool {
    val tool = search.tools().single()
    return object : AgentTool by tool {
        override val name = GUIDE_FRAGMENTS
        override val title = "Guide passages"
        override fun titleFor(arguments: JsonObject) = title
        override val description = "Find passages by overlapping text fragments in the same offline guides. " +
            "Keep the full failed phrase intact. No web access."
    }
}

/** A lexical fallback for compound phrases without spaces. The reference text stays verbatim. */
internal fun guideFragments(docs: List<KnowledgeDocument>, query: String, limit: Int): List<KnowledgeDocument> {
    val terms = Regex("""[\p{L}\p{N}]+""").findAll(query.lowercase())
        .flatMap { it.value.windowed(2).asSequence() }.distinct().take(64).toList()
    if (terms.size < 2) return emptyList()
    return docs.flatMap { doc ->
        doc.text.split(Regex("""\n\s*\n""")).mapNotNull { paragraph ->
            val excerpt = paragraph.trim().take(800).dropLastWhile { it.isHighSurrogate() }
            val text = excerpt.lowercase()
            val hits = terms.count { it in text }
            if (hits < 2 || hits * 2 < terms.size) null
            else hits to KnowledgeDocument(doc.title, excerpt, doc.url)
        }
    }.sortedByDescending { it.first }.distinctBy { it.second.text }.take(limit).map { it.second }
}
