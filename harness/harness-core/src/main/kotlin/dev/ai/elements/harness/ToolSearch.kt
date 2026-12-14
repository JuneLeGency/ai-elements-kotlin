package dev.ai.elements.harness

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.Capability
import dev.ai.elements.core.auth.TokenSource
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.deferredBackend
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.ToolCategory
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Local [Pydantic AI tool search](https://pydantic.dev/docs/ai/capabilities/tool-search/).
 * Supply this capability and use its [model] together. For every collection, start with
 * the authorized tools minus [deferred]. A search exposes up to [maxResults] matching
 * definitions to the next model request. Exposed tools stay available for this turn.
 *
 * Defers schema disclosure only. Factories, instructions and context are still evaluated.
 * Apply permissions before discovery and keep the original tool's execution checks.
 * A task must authorize `search_tools` as well as each tool it can discover.
 */
class ToolSearch(deferred: Set<String>, private val maxResults: Int = 5) : Capability {
    private val names = deferred.toSet()

    init {
        require(names.isNotEmpty() && TOOL_NAME !in names && names.none { it.isBlank() })
        require(maxResults > 0)
    }

    override val instructions: String =
        "Use search_tools with queries for names or keywords to discover more tools. Only use the tools made available to you."

    /**
     * Bind a built-in client loop that reads its tools at every model request. Remote agents,
     * offline scripted responses and runtimes with fixed tool registries are outside this API.
     */
    fun model(
        profile: ProviderProfile,
        apiKey: String = "",
        tokens: TokenSource? = null,
        systemPrompt: String? = null,
    ): ModelBinding {
        require(profile.useTools && profile.kind in CLIENTS) { "Tool search requires a tool-enabled client model." }
        return bind(profile.model(apiKey, tokens, systemPrompt))
    }

    internal fun bind(delegate: ModelBinding): ModelBinding =
        ModelBinding { tools, prompt, approver ->
            require(tools.any { it.name == TOOL_NAME }) { "Include and authorize the ToolSearch capability." }
            deferredBackend {
                val (hidden, initial) = tools.partition { it.name in names }
                val catalog = Catalog(this@ToolSearch, initial, hidden)
                val backend = delegate.backend(catalog.visible, prompt, approver)
                ChatBackend { history -> backend.stream(history).flowOn(catalog) }
            }
        }

    override suspend fun tools(): List<AgentTool> = listOf(search)

    private val search = object : AgentTool {
        override val name = TOOL_NAME
        override val description = "Find additional tools by exact name or keywords in their names and descriptions."
        override val parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("queries") {
                    put("type", "array")
                    putJsonObject("items") { put("type", "string") }
                }
            }
            putJsonArray("required") { add("queries") }
            put("additionalProperties", false)
        }

        override fun categoryFor(arguments: JsonObject) = ToolCategory.SEARCH

        override suspend fun execute(arguments: JsonObject): String {
            val catalog = currentCoroutineContext()[Catalog]
            check(catalog != null && catalog.owner === this@ToolSearch) { "No matching tool catalog in this turn." }
            val input = arguments["queries"] as? JsonArray
            require(arguments.size == 1 && input != null && input.size in 1..8) { "Provide one to eight tool queries." }
            val queries = input.map {
                require(it is JsonPrimitive && it.isString && it.content.isNotBlank() && it.content.length <= 128) {
                    "Each tool query must be a non-blank string of at most 128 characters."
                }
                it.content.trim().lowercase()
            }
            val words = queries.flatMapTo(mutableSetOf()) { it.words() }
            val matches = catalog.deferred.mapNotNull { entry ->
                val score = if (entry.name in queries) Int.MAX_VALUE else words.count { it in entry.words }
                if (score == 0) null else entry.tool to score
            }.sortedByDescending { it.second }.take(maxResults).map { it.first }
            if (matches.isEmpty()) return "No matching tools."
            catalog.visible.addAllAbsent(matches)
            return "Available tools: " + matches.joinToString { it.name }
        }
    }

    private class Entry(val tool: AgentTool) {
        val name = tool.name.lowercase()
        val words = (name + " " + tool.description.lowercase()).words()
    }

    private class Catalog(val owner: ToolSearch, initial: List<AgentTool>, hidden: List<AgentTool>) :
        AbstractCoroutineContextElement(Key) {
        // Preserve the actual instances, including task authorization, approval and budget wrappers.
        val visible = CopyOnWriteArrayList(initial)
        val deferred = hidden.map(::Entry)
        companion object Key : CoroutineContext.Key<Catalog>
    }

    companion object {
        /** Include this name in task allow-lists when enabling discovery. */
        const val TOOL_NAME = "search_tools"
        private val CLIENTS = setOf(ProviderKind.OPENAI, ProviderKind.OPENAI_RESPONSES, ProviderKind.ANTHROPIC, ProviderKind.GEMINI, ProviderKind.OLLAMA)
        private val WORD = Regex("""[\p{L}\p{N}]+""")
        private fun String.words() = WORD.findAll(this).map { it.value }.toSet()
    }
}
