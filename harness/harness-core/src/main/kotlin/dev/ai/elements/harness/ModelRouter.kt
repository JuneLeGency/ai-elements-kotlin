package dev.ai.elements.harness

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.withDeliveryCheck
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatBackendException
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.config.ProviderKind
import dev.ai.elements.core.config.ProviderProfile
import dev.ai.elements.core.http.DefaultHttpClient
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Message
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonObject
import okhttp3.ConnectionPool
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A host-approved model on one profile. Capabilities must be declared explicitly. */
class ModelCandidate(
    val model: String,
    val supportsTools: Boolean = false,
    val supportsImages: Boolean = false,
) {
    init {
        require(model.isNotBlank() && model == model.trim() && model.none(Char::isISOControl)) {
            "Invalid model identifier."
        }
    }
}

enum class ModelAttemptOutcome { COMPLETED, REJECTED, FAILED, CANCELLED, REVOKED }

/** Payload-free, per-collection diagnostics. [candidateIndex] is zero-based in the original list. */
class ModelAttempt internal constructor(
    val candidateIndex: Int,
    val outcome: ModelAttemptOutcome,
    val httpStatus: Int?,
)

/**
 * Select the first eligible model in an explicit, ordered list. All candidates use the same
 * profile, endpoint, credentials and client-side tool policy. The list replaces the profile's
 * model name. Nothing outside it is eligible. By default only one model runs.
 *
 * Enable [fallbackOn] only for HTTP 429 and/or 503 when the endpoint guarantees rejection
 * before processing. Only a first-request rejection without a positive or unknown Retry-After
 * permits one switch. A timeout, successful HTTP response, tool step, emitted event, or
 * downstream failure never authorizes another model. No hidden retries or redirects.
 */
class ModelRouter(candidates: List<ModelCandidate>, fallbackOn: Set<Int> = emptySet()) {
    private val routes = candidates.toList()
    private val rejections = fallbackOn.toSet()

    init {
        require(routes.isNotEmpty() && routes.distinctBy { it.model }.size == routes.size) {
            "Choose distinct models in order."
        }
        require(rejections.all { it == 429 || it == 503 }) { "Only explicit 429 or 503 rejections are eligible." }
    }

    /**
     * For built-in direct API clients only. [stillAuthorized] must be quick and thread-safe.
     * Recheck the original account, profile and grant, including on subsequent tool steps.
     * [apiKey] is read once per collection after admission. [onAttempt] is best-effort.
     */
    fun model(
        profile: ProviderProfile,
        stillAuthorized: () -> Boolean,
        apiKey: suspend () -> String = { "" },
        onAttempt: (ModelAttempt) -> Unit = {},
        toolSearch: ToolSearch? = null,
    ): ModelBinding {
        require(profile.kind in DIRECT && profile.oauth == null) { "Routing requires a direct, non-OAuth model client." }
        val endpoint = profile.baseUrl.toHttpUrlOrNull()
        require(endpoint != null && endpoint.username.isEmpty() && endpoint.password.isEmpty() &&
            endpoint.query == null && endpoint.fragment == null) { "Expected a model endpoint without credentials or a query." }
        if (profile.kind == ProviderKind.GEMINI) {
            require(routes.all { GEMINI_NAME.matches(it.model) }) { "Expected a single Gemini model identifier." }
        }
        val base = profile.copy(baseUrl = endpoint.toString().trimEnd('/'))
        return ModelBinding { tools, prompt, approver ->
            ChatBackend { history -> flow {
                check(toolSearch == null || tools.any { it.name == ToolSearch.TOOL_NAME }) {
                    "Include and authorize the ToolSearch capability."
                }
                val eligible = select(profile, tools, history)
                val context = currentCoroutineContext()
                context.ensureActive()
                if (!authorized(stillAuthorized)) throw ChatBackendException(REVOKED)
                val key = try {
                    apiKey()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    throw ChatBackendException("Model credentials unavailable.")
                }
                require(key.all { it.code in 32..126 }) { "Invalid model credentials." }
                val guarded = tools.map { tool ->
                    object : AgentTool by tool {
                        override suspend fun execute(arguments: JsonObject): String {
                            currentCoroutineContext().ensureActive()
                            if (!authorized(stillAuthorized)) throw RouteRevoked()
                            return tool.execute(arguments)
                        }
                    }
                }
                for ((position, route) in eligible.withIndex()) {
                    context.ensureActive()
                    if (!authorized(stillAuthorized)) throw ChatBackendException(REVOKED)
                    val transport = AttemptTransport(context[Job], stillAuthorized)
                    val selected = base.copy(model = route.value.model)
                    val binding = ModelBinding { visible, instructions, decisions ->
                        selected.createModelBackend(key, transport.client, visible, decisions, instructions = instructions)
                    }
                    val backend = (toolSearch?.bind(binding) ?: binding).backend(guarded, prompt, approver)
                        .withDeliveryCheck {
                            if (!authorized(stillAuthorized)) throw RouteRevoked()
                            true
                        }
                    val rejection = try {
                        attempt(backend, history, route.index, onAttempt)
                    } finally {
                        transport.client.connectionPool.evictAll()
                    } ?: return@flow
                    if (position != 0 || eligible.size < 2 || !rejection.firstRequest ||
                        rejection.status !in rejections || rejection.waitRequired
                    ) throw rejection.safeFailure()
                }
            } }
        }
    }

    private fun select(profile: ProviderProfile, tools: List<AgentTool>, history: List<Message>): List<IndexedValue<ModelCandidate>> {
        check(profile.useTools || tools.isEmpty()) { "The profile does not allow the supplied tools." }
        var images = false
        for (message in history) for (part in message.parts) {
            if (part !is FilePart) continue
            if (!part.isImage || profile.kind == ProviderKind.OLLAMA && part.base64Data == null) {
                throw ChatBackendException("The model route cannot preserve this attachment.")
            }
            images = true
        }
        val eligible = routes.asSequence().withIndex().filter { (_, candidate) ->
            (tools.isEmpty() || candidate.supportsTools) && (!images || candidate.supportsImages)
        }.take(if (rejections.isEmpty()) 1 else 2).toList()
        if (eligible.isEmpty()) throw ChatBackendException("No authorized model supports this request.")
        return eligible
    }

    private suspend fun FlowCollector<ChatEvent>.attempt(
        backend: ChatBackend,
        history: List<Message>,
        index: Int,
        onAttempt: (ModelAttempt) -> Unit,
    ): HttpRejection? {
        var emitted = false
        var rejected: HttpRejection? = null
        var outcome = ModelAttemptOutcome.FAILED
        var inBandError = false
        try {
            // A producer error racing with a cancelled emit can escape Flow.catch with
            // the cancellation suppressed. Sanitize at the collection boundary instead.
            // Never classify a host collector/storage failure as a provider rejection.
            var downstream: Throwable? = null
            try {
                backend.stream(history).collect { event ->
                    emitted = true
                    if (event is ChatEvent.Error) inBandError = true
                    try {
                        emit(event)
                    } catch (error: Throwable) {
                        downstream = error
                        throw error
                    }
                }
            } catch (failure: Throwable) {
                downstream?.let { error ->
                    if (error !is CancellationException || error === failure) throw error
                }
                currentCoroutineContext().ensureActive()
                val transportError = (failure as? ChatBackendException)?.cause
                when {
                    failure is RouteRevoked || transportError is RevokedRequest -> {
                        outcome = ModelAttemptOutcome.REVOKED
                        throw ChatBackendException(REVOKED)
                    }
                    failure is CancellationException -> throw failure
                    failure is ChatBackendException && (failure.isOutputTruncated || failure.isStreamIncomplete) -> throw failure
                    transportError is HttpRejection -> {
                        outcome = ModelAttemptOutcome.REJECTED
                        rejected = transportError
                        if (emitted) throw transportError.safeFailure()
                    }
                    failure is Exception -> throw ChatBackendException("Model request failed.")
                    else -> throw failure
                }
            }
            if (rejected == null && !inBandError) outcome = ModelAttemptOutcome.COMPLETED
            return rejected
        } catch (cancelled: CancellationException) {
            outcome = ModelAttemptOutcome.CANCELLED
            throw cancelled
        } finally {
            try {
                onAttempt(ModelAttempt(index, outcome, rejected?.status))
            } catch (_: Exception) {
                // Diagnostics cannot trigger a replay or suppress cancellation.
            }
        }
    }

    private companion object {
        private val DIRECT = setOf(ProviderKind.OPENAI, ProviderKind.OPENAI_RESPONSES,
            ProviderKind.ANTHROPIC, ProviderKind.GEMINI, ProviderKind.OLLAMA)
        private val GEMINI_NAME = Regex("[a-zA-Z0-9_-][a-zA-Z0-9_.-]*")
        private const val REVOKED = "Model route authorization changed."
    }
}

private fun authorized(check: () -> Boolean): Boolean = try {
    check()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    false
}

private class RouteRevoked : CancellationException()
private class RevokedRequest : IOException()
private class HttpRejection(
    val status: Int, val firstRequest: Boolean, val waitRequired: Boolean, val waitMs: Long?,
) : IOException() {
    fun safeFailure() = ChatBackendException("Model request rejected (HTTP $status).", status, waitMs)
}

/** A new transport per candidate. Count HTTP exchanges at the producer, ahead of buffered events. */
private class AttemptTransport(job: Job?, stillAuthorized: () -> Boolean) {
    private val requests = AtomicInteger()

    // newBuilder() otherwise shares idle sockets with earlier runs. A delayed brief can
    // race a peer's keep-alive timeout. Reuse within this attempt only, never replay a POST.
    val client = DefaultHttpClient.newBuilder()
        .connectionPool(ConnectionPool())
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .addNetworkInterceptor { chain ->
            if (job?.isActive == false || !authorized(stillAuthorized)) throw RevokedRequest()
            val first = requests.incrementAndGet() == 1
            val response = chain.proceed(chain.request())
            // Stop here, before OkHttp can replay a 503 with Retry-After: 0.
            if (!response.isSuccessful) response.use {
                val hints = it.headers.values("Retry-After")
                val wait = when (hints.size) {
                    0 -> null
                    1 -> ProviderEndpoint.parseRetryAfterMs(hints.single(), System.currentTimeMillis()) ?: Long.MAX_VALUE
                    else -> Long.MAX_VALUE
                }
                throw HttpRejection(it.code, first, hints.any { value -> value.trim() != "0" }, wait)
            }
            response
        }
        .build()
}
