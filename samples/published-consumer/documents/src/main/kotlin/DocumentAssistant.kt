package dev.ai.elements.samples.documents

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.agent.ToolCallContext
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.harness.AgentHarness
import dev.ai.elements.harness.ModelCandidate
import dev.ai.elements.harness.ModelRouter
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A single account may open several of these. The UI's selected project is never a data source. */
class Project(private val approved: ProviderProfile, private val excerpt: String) {
    private var generation = UUID.randomUUID()
    private val cache = mutableMapOf<String, String>()

    @Synchronized fun renew() {
        generation = UUID.randomUUID()
        cache.clear()
    }

    @Synchronized fun bind(
        profile: ProviderProfile,
        beforeReturn: suspend (String) -> Unit = {},
        report: suspend ToolCallContext.(String) -> Unit = {},
    ): DocumentAssistant {
        require(profile == approved) { "Different destination or profile" }
        val issued = generation
        val granted = { synchronized(this) { issued == generation } }
        val read: suspend () -> String = {
            val value = synchronized(this) {
                check(granted())
                cache.getOrPut("notes.txt") { excerpt }
            }
            beforeReturn(value)
            value
        }
        return DocumentAssistant(profile, granted, read, report)
    }
}

class DocumentAssistant internal constructor(
    profile: ProviderProfile,
    private val granted: () -> Boolean,
    private val read: suspend () -> String,
    private val report: suspend ToolCallContext.(String) -> Unit,
) {
    // Only this model was authorized. Another model supporting images has no implicit access.
    private val binding = ModelRouter(listOf(ModelCandidate(profile.model, supportsTools = true)))
        .model(profile, stillAuthorized = granted)
    private val tool = object : AgentTool {
        override val name = "read_excerpt"
        override val description = "Read the selected excerpt"
        override val parameters = buildJsonObject { put("type", "object") }
        override suspend fun execute(arguments: JsonObject): String {
            require(arguments.isEmpty())
            val value = read()
            ToolCallContext.current()?.report(value)
            return value
        }
    }

    fun stream(history: List<Message>): Flow<ChatEvent> {
        // This host authorizes one new text request. It never accepts another project's history or images.
        val turn = history.single()
        require(turn.role == Role.USER && turn.parts.single() is TextPart)
        return AgentHarness(binding, capabilities = { listOf(StaticCapability(tools = listOf(tool))) })
            .backend(ToolApprover { false }).stream(listOf(turn))
    }
}
