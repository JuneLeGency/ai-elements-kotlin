package dev.ai.elements.harness

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.Capability
import dev.ai.elements.core.agent.SubAgent
import dev.ai.elements.core.agent.SubAgents
import dev.ai.elements.core.agent.collectTools
import dev.ai.elements.core.agent.composeInstructions
import dev.ai.elements.core.agent.withDeliveryCheck
import dev.ai.elements.core.auth.TokenSource
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatBackendException
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.chat.deferredBackend
import dev.ai.elements.core.chat.finishStreaming
import dev.ai.elements.core.chat.reduce
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.protocol.agui.AgUiEventLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch

/**
 * How to reach a model: builds the backend of one agent run from its tools
 * and instructions. [ProviderProfile.model] adapts any configured provider.
 */
fun interface ModelBinding {
    fun backend(tools: List<AgentTool>, instructions: String, approver: ToolApprover): ChatBackend
}

/**
 * This provider as a [ModelBinding] (API key, or signed-in [tokens]); [systemPrompt] overrides the
 * profile's; an AG-UI server's events go to [agUiEventLog] for replays.
 */
fun ProviderProfile.model(
    apiKey: String = "",
    tokens: TokenSource? = null,
    systemPrompt: String? = null,
    agUiEventLog: AgUiEventLog? = null,
): ModelBinding {
    val profile = systemPrompt?.let { copy(systemPrompt = it) } ?: this
    return ModelBinding { tools, instructions, approver ->
        if (tokens != null) profile.createOAuthBackend(tokens, tools, approver, instructions)
        else profile.createBackend(apiKey, tools, approver, instructions = instructions, agUiEventLog = agUiEventLog)
    }
}

/** A sub-agent the harness runs itself: its own [instructions] (and optionally its own [model]) with the harness' capabilities. */
data class LocalSubAgent(
    val name: String,
    val description: String,
    val instructions: String,
    /** Null runs it on the harness' model. */
    val model: ModelBinding? = null,
)

/**
 * An in-app agent: a [model] plus [capabilities] (tools, skills, MCP servers…),
 * served as a [ChatBackend] for [dev.ai.elements.core.chat.ChatController] — the
 * Kotlin counterpart of a Pydantic AI agent with Harness capabilities.
 *
 * Every turn re-reads the providers (they are `suspend` so they can reflect
 * the user's current settings and do I/O such as listing MCP tools). Sub-agents
 * are exposed through [SubAgents] (`delegate_task`): [localSubAgents] run on this
 * harness with its capabilities, [remoteSubAgents] are ready-made (e.g. A2A agents
 * from `ai-elements-a2a`). Delegation is limited to [maxDepth] levels, counting
 * the top-level run, like Harness' `max_depth`.
 *
 * ```kotlin
 * val harness = AgentHarness(
 *     model = profile.model(apiKey),
 *     capabilities = { listOf(Skills.from(library), mcpServers.toolset()) },
 *     localSubAgents = { listOf(LocalSubAgent("researcher", "Researches topics", "Be thorough.")) },
 * )
 * val chat = ChatController(backend = harness::backend, scope = viewModelScope)
 * ```
 */
class AgentHarness(
    private val model: ModelBinding,
    private val capabilities: suspend () -> List<Capability> = { emptyList() },
    private val localSubAgents: suspend () -> List<LocalSubAgent> = { emptyList() },
    private val remoteSubAgents: suspend () -> List<SubAgent> = { emptyList() },
    private val maxDepth: Int = 2,
) {
    init {
        require(maxDepth >= 1) { "maxDepth counts the top-level run, so it must be at least 1" }
    }

    /** The backend of the next turn; pass it as `ChatController(backend = harness::backend)`. */
    fun backend(approver: ToolApprover): ChatBackend = deferredBackend { run(model, "", approver, depth = 1) }

    /**
     * Use an explicitly selected identity on the root run. A local child uses its own
     * instructions even when it reuses the same model. Use [LocalSubAgent.withIdentity]
     * to select a child identity separately. Tools, permissions and history are unchanged.
     */
    fun backendWithIdentity(identity: AgentIdentity, approver: ToolApprover): ChatBackend =
        deferredBackend { run(model, identity.instructions, approver, depth = 1) }

    /**
     * Supply a confirmed [profile] to the root only, independently of the assistant [identity].
     * Bind one approved destination. Use a new backend after corrections. [stillAuthorized]
     * checks the original recipient and revision, must be fast and thread-safe, and may only
     * stop delivery. Custom transports and downstream forwarding require host enforcement.
     */
    fun backendWithUserProfile(
        profile: UserProfile,
        approver: ToolApprover,
        identity: AgentIdentity? = null,
        stillAuthorized: () -> Boolean,
    ): ChatBackend {
        fun verify(): Boolean {
            val authorized = try {
                stillAuthorized()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            if (!authorized) throw ProfileRevoked()
            return true
        }
        val recipient = ModelBinding { tools, instructions, decisions ->
            // Capability factories and context reads may suspend after initial admission.
            verify()
            model.backend(tools, instructions, decisions)
        }
        val bound = deferredBackend {
            val guidance = listOfNotNull(identity?.instructions, profile.context).joinToString("\n\n")
            run(recipient, guidance, approver, depth = 1)
        }.withDeliveryCheck(::verify)
        return ChatBackend { history ->
            bound.stream(history).catch {
                if (it is ProfileRevoked) throw ChatBackendException("User profile access changed. Start a new turn.")
                throw it
            }
        }
    }

    private class ProfileRevoked : CancellationException()

    private suspend fun run(model: ModelBinding, ownInstructions: String, approver: ToolApprover, depth: Int): ChatBackend {
        val all = capabilities() + listOfNotNull(if (depth < maxDepth) subAgents(depth) else null)
        val instructions = composeInstructions(ownInstructions, all)
        return model.backend(collectTools(all), instructions, approver)
    }

    private suspend fun subAgents(depth: Int): SubAgents? {
        val local = localSubAgents().map { def ->
            SubAgent(def.name, def.description) { approver -> deferredBackend { run(def.model ?: model, def.instructions, approver, depth + 1) } }
        }
        val all = (local + remoteSubAgents()).distinctBy { it.name }
        return if (all.isEmpty()) null else SubAgents(all)
    }
}

/**
 * Run one prompt on [backend] without a UI (scheduled or background work) and return the
 * final answer. Throws when the run reports an error.
 */
suspend fun runHeadless(backend: ChatBackend, prompt: String, clock: () -> Long = System::currentTimeMillis): Message {
    val user = Message("headless-user-${clock()}", Role.USER, listOf(TextPart("prompt", prompt)), clock())
    var reply = Message("headless-${clock()}", Role.ASSISTANT, createdAt = clock())
    var error: String? = null
    backend.stream(listOf(user)).collect { event ->
        if (event is ChatEvent.Error) error = event.message
        reply = reply.reduce(event, clock())
    }
    error?.let { throw IllegalStateException(it) }
    return reply.finishStreaming(clock())
}

/**
 * [runHeadless] on this harness. Nobody can approve tools here, so calls that need
 * approval are denied unless [approver] says otherwise.
 */
suspend fun AgentHarness.runHeadless(prompt: String, approver: ToolApprover = ToolApprover { false }): Message =
    runHeadless(backend(approver), prompt)
