package dev.ai.elements.samples.inspection

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.AskUser
import dev.ai.elements.core.agent.StaticCapability
import dev.ai.elements.core.agent.ToolCallContext
import dev.ai.elements.core.agent.ToolResult
import dev.ai.elements.core.agent.collectTools
import dev.ai.elements.core.agent.runToolWithContent
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.InputRequest
import dev.ai.elements.core.chat.InputResponse
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.skills.SkillLibrary
import dev.ai.elements.core.skills.Skills
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.FileTaskStore
import dev.ai.elements.harness.runtime.TaskPolicy
import dev.ai.elements.harness.runtime.TaskRuntime
import dev.ai.elements.harness.runtime.selectedCapabilities
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal const val SKILL = "inspect-photos"
private const val SCAN = "read_inspection"
private const val OPEN = "open_evidence"
private const val SAVE = "save_inspection"
private const val READING = "/reading"
private val reads = setOf(Skills.LOAD_CAPABILITY, SCAN, OPEN, AskUser.TOOL_NAME)

// Only explicit UI actions enqueue these commands. Never read permissions from Skill or image text.
internal fun toolsFor(command: String): Set<String> = when (command) {
    "scan" -> setOf(Skills.LOAD_CAPABILITY, SCAN)
    "review" -> setOf(Skills.LOAD_CAPABILITY, OPEN, AskUser.TOOL_NAME)
    "confirm" -> setOf(Skills.LOAD_CAPABILITY, AskUser.TOOL_NAME)
    "save" -> setOf(Skills.LOAD_CAPABILITY, SAVE)
    else -> emptySet()
}

internal class ReviewRequest(val image: FilePart, val field: String, val skill: String)
internal fun interface Reader { suspend fun candidate(request: ReviewRequest): Candidate }
internal class Limits(val requests: Int = 1, val micros: Long = 500, val timeoutMs: Long = 5_000)
internal class Refused(val code: Code) : IllegalStateException(code.name)
private fun verify(code: Code) { if (code != Code.OK) throw Refused(code) }

/** Fixed host tools. Never build the list from a model response, Skill or image text. */
private fun tool(name: String, operation: suspend (JsonObject) -> String) = object : AgentTool {
    override val name = name
    override val description = name
    override val parameters = buildJsonObject { put("type", "object") }
    override val requiresApproval = name == SAVE
    override suspend fun execute(arguments: JsonObject) = operation(arguments)
}

/** Keep the typed branch before AskUser maps both decline and cancellation to a single tool result. */
internal class QuestionAdapter(
    private val delegate: ToolApprover, private val groups: List<Group>,
) : ToolApprover by delegate {
    var response: InputResponse? = null
        private set

    override suspend fun input(request: InputRequest): InputResponse {
        require(request.schema == schema(groups))
        return delegate.input(request).also {
            require(checkedChoices(groups, it) != null)
            response = it
        }
    }
}

/**
 * One host-owned batch and one runtime task. Construct on an IO dispatcher. The script is a
 * deterministic substitute for a provider, with no network permission or hidden retry.
 */
internal class ReviewSession(
    root: File,
    scope: CoroutineScope,
    private val access: Access,
    private val library: SkillLibrary,
    private val reader: Reader,
    private val validate: Validator = equipmentValidator,
    private val limits: Limits = Limits(),
    private val commit: suspend (Inspection) -> Unit = {},
) {
    private val journal = Journal(root.resolve("review.json"), access)
    val inspection = journal.flow
    private val batch get() = inspection.value
    private val runtime = TaskRuntime(scope, FileTaskStore(root.resolve("tasks.json")), policy = { task ->
        require(owns(task))
        val allowed = toolsFor(task.messages.last { it.role == Role.USER }.text)
        require(allowed.isNotEmpty())
        TaskPolicy(
            allowLocalRestart = SAVE !in allowed, readOnlyTools = reads.intersect(allowed), allowedTools = allowed,
            maxToolCalls = 4, maxTaskToolCalls = 28, maxTaskTokens = 4_000,
            timeoutMillis = 10 * 60_000L, maxTaskMillis = 30 * 60_000L,
        )
    }) { task, approver ->
        ChatBackend { history -> flow {
            val command = history.last { it.role == Role.USER }.text
            try {
                execute(task, approver, command)
            } catch (cancelled: CancellationException) {
                currentCoroutineContext().ensureActive()
                throw Refused(Code.CANCELLED)
            } catch (failure: Refused) {
                throw failure
            } catch (_: Exception) {
                throw Refused(Code.STORAGE)
            }
            emit(ChatEvent.TextDelta("summary", "Inspection $command complete"))
            emit(ChatEvent.Finish)
        } }
    }
    val tasks = runtime.tasks
    val storageError = runtime.storageError

    // Example notification projection. The offline app does not request notification permissions.
    fun statusOnly(task: AgentTask): String {
        require(current(task))
        return "${task.id.take(8)} · ${task.status.name} · ${batch.unresolved.size}"
    }

    private fun owns(task: AgentTask) =
        task.agent == batch.batch && task.conversationId == batch.conversation &&
            access.signedIn == batch.owner && access.activeConversation == batch.conversation

    private fun current(task: AgentTask): Boolean = owns(task) &&
        tasks.value.singleOrNull() == task

    fun check(purpose: Purpose): Code {
        val selected = if (purpose == Purpose.REVIEW) listOf(batch.evidence(Photo.B)) else batch.refs
        return selected.map { access.verify(batch, it, purpose) }.firstOrNull { it != Code.OK } ?: Code.OK
    }

    suspend fun open() {
        runtime.restore()
        if (tasks.value.isEmpty()) {
            check(batch.scanRun == null)
            runtime.submitOnce(batch.conversation, batch.batch, "scan", batch.batch)
        }
    }

    // Every public action carries the rendered run, never a lookup of the newest run by task alone.
    suspend fun review(task: AgentTask, evidenceId: String): Boolean =
        current(task) && task.status == AgentTaskStatus.COMPLETED && batch.requests == 0 &&
            evidenceId == batch.evidence(Photo.B).id && batch.issues.any { it.evidence == evidenceId && it.reviewable } &&
            check(Purpose.REVIEW) == Code.OK && runtime.followUp(task.id, task.runId, "review")

    suspend fun askAgain(task: AgentTask): Boolean =
        current(task) && task.status == AgentTaskStatus.COMPLETED && batch.reviewed && batch.unresolved.isNotEmpty() &&
            check(Purpose.CONFIRM) == Code.OK && runtime.followUp(task.id, task.runId, "confirm")

    suspend fun answer(task: AgentTask, response: InputResponse): Boolean {
        val input = task.input ?: return false
        val groups = batch.unresolved
        if (!current(task) || check(Purpose.CONFIRM) != Code.OK || groups.isEmpty() ||
            checkedChoices(groups, response) == null
        ) return false
        return runtime.answer(task.id, task.runId, input.id, response)
    }

    suspend fun requestSave(task: AgentTask): Boolean =
        current(task) && task.status == AgentTaskStatus.COMPLETED && batch.ready &&
            check(Purpose.SUBMIT) == Code.OK && runtime.followUp(task.id, task.runId, "save")

    suspend fun approve(task: AgentTask, yes: Boolean): Boolean {
        val id = task.approvalId ?: return false
        if (!current(task) || yes && check(Purpose.SUBMIT) != Code.OK) return false
        return runtime.decide(task.id, task.runId, id, ToolDecision(approved = yes))
    }

    suspend fun cancel(task: AgentTask) = current(task) && runtime.cancel(task.id, task.runId)

    suspend fun resume(task: AgentTask): Boolean =
        current(task) && task.restartable && batch.reviewed && batch.unresolved.isNotEmpty() &&
            batch.submission == Submission.NONE && check(Purpose.CONFIRM) == Code.OK &&
            runtime.restart(task.id, task.runId)

    private suspend fun FlowCollector<ChatEvent>.execute(task: AgentTask, approver: ToolApprover, command: String) {
        require(current(task))
        val run = task.runId
        val skills = Skills.from(library)
        val skill = skills.skills.singleOrNull { it.name == SKILL } ?: throw Refused(Code.SKILL_CHANGED)
        val b = batch.evidence(Photo.B)
        var scan: List<Candidate>? = null
        var effect = false
        var denied = false
        var error: Code? = null
        val local = listOf(
            tool(SCAN) {
                require(command == "scan")
                scan = batch.refs.map(::initialCandidate)
                "Three candidates"
            },
            tool(OPEN) { args ->
                require(command == "review" && args == fields(b) && batch.reviewRun == run && !batch.reviewed)
                verify(check(Purpose.REVIEW))
                val file = access.image(b)
                if (file.id != b.id || !file.isImage || file.base64Data.isNullOrBlank()) throw Refused(Code.INVALID_LINK)
                verify(check(Purpose.REVIEW))
                requireNotNull(ToolCallContext.current()).content(file.mediaType, file.url)
                b.id
            },
            tool(SAVE) {
                require(command == "save" && batch.ready)
                verify(check(Purpose.SUBMIT))
                // A durable fence precedes every external effect. An interrupted write needs reconciliation.
                journal.change { it.copy(submission = Submission.STARTED) }
                currentCoroutineContext().ensureActive()
                verify(check(Purpose.SUBMIT))
                commit(batch)
                effect = true
                journal.change { it.copy(submission = Submission.COMMITTED) }
                "Saved"
            },
        )
        val tools = collectTools(selectedCapabilities(
            setOf("inspection", "skill", "questions"), mapOf(
                "inspection" to { StaticCapability(tools = local) },
                "skill" to { skills },
                "questions" to { AskUser() },
            ),
        ) { owns(task) })
        // content() emits a ChatEvent.File AND returns model content. This collector is the
        // privacy boundary. No raw event, argument, exception or tool response reaches TaskStore.
        val privateSink = FlowCollector<ChatEvent> { event ->
            when (event) {
                is ChatEvent.ToolDenied -> denied = true
                is ChatEvent.ToolError -> error = Code.entries.find { it.name == event.error } ?: Code.REJECTED
                else -> Unit
            }
        }
        suspend fun call(name: String, args: JsonObject, decisions: ToolApprover = approver): ToolResult {
            currentCoroutineContext().ensureActive()
            val result = privateSink.runToolWithContent(tools, decisions, opaque(), name, args.toString())
            error?.let { throw Refused(it) }
            return result
        }
        val loaded = measure(run, Stage.SKILL) {
            val body = call(Skills.LOAD_CAPABILITY, buildJsonObject { put("id", SKILL) }).text
            val hash = digest(body)
            if (body != "# Skill: $SKILL\n\n${skill.instructions}" || batch.skillDigest?.let { it != hash } == true) {
                throw Refused(Code.SKILL_CHANGED)
            }
            journal.change { it.copy(skillDigest = hash) }
            body
        }
        when (command) {
            "scan" -> if (batch.scanRun == null) {
                measure(run, Stage.MODEL, 3) { call(SCAN, JsonObject(emptyMap())) }
                val start = System.nanoTime()
                val checked = requireNotNull(scan).map { raw ->
                    validate.check(batch.refs.single { it.id == raw.evidence }, raw)
                }
                val issues = checked.flatMap { it.issues }
                journal.change { it.copy(scanRun = run, rows = checked.map { value -> value.row }, issues = issues) }
                record(run, Stage.VALIDATE, if (issues.isEmpty()) Code.OK else Code.REJECTED, issues.size, start)
            }
            "review", "confirm" -> {
                if (!batch.reviewed) {
                    if (command != "review" || batch.uncertainRead) throw Refused(Code.INTERRUPTED)
                    val candidate = measure(run, Stage.REVIEW) {
                        verify(check(Purpose.REVIEW))
                        journal.change {
                            if (it.requests >= minOf(limits.requests, 1) || limits.micros - it.reservedMicros < COST) {
                                throw Refused(Code.LIMIT)
                            }
                            it.copy(reviewRun = run, requests = it.requests + 1, reservedMicros = it.reservedMicros + COST)
                        }
                        try {
                            withTimeout(limits.timeoutMs) {
                                val result = call(OPEN, fields(b))
                                val file = result.content.single().copy(id = b.id, filename = null)
                                verify(check(Purpose.REVIEW))
                                currentCoroutineContext().ensureActive()
                                measure(run, Stage.MODEL) { reader.candidate(ReviewRequest(file, READING, loaded)) }
                            }
                        } catch (_: TimeoutCancellationException) {
                            throw Refused(Code.TIMEOUT)
                        }
                    }
                    emit(ChatEvent.Usage(12, 4)) // Synthetic usage for the offline fixture only.
                    measure(run, Stage.VALIDATE) {
                        verify(check(Purpose.REVIEW))
                        if (candidate.evidence != b.id) throw Refused(Code.INVALID_LINK)
                        // Only the requested field is a candidate. Reuse the validated fields
                        // even when the second response omits or contradicts them.
                        val previous = batch.row(b)
                        val checked = validate.check(b, Candidate(b.id, previous.device, candidate.reading, previous.date))
                        if (checked.row.reading == null || checked.issues.any { it.path == READING }) throw Refused(Code.BAD_DECIMAL)
                        journal.change { it.merge(b, checked, run) }
                    }
                }
                if (batch.unresolved.isNotEmpty()) {
                    val groups = batch.unresolved
                    verify(check(Purpose.CONFIRM))
                    journal.change { it.copy(answerState = AnswerState.UNANSWERED) }
                    val adapter = QuestionAdapter(approver, groups)
                    val start = System.nanoTime()
                    call(AskUser.TOOL_NAME, questions(groups), adapter)
                    verify(check(Purpose.CONFIRM))
                    val response = requireNotNull(adapter.response)
                    journal.change { it.applyAnswer(response) }
                    val status = when (response) {
                        InputResponse.Cancel -> Code.CANCELLED
                        InputResponse.Decline -> Code.REJECTED
                        is InputResponse.Accept -> Code.OK
                    }
                    record(run, Stage.CONFIRM, status, groups.size - batch.unresolved.size, start)
                }
            }
            "save" -> {
                require(batch.ready)
                val start = System.nanoTime()
                try {
                    call(SAVE, buildJsonObject { put("batch", batch.batch) })
                    if (denied) journal.change { it.copy(submission = Submission.DENIED) }
                    record(run, Stage.SUBMIT, if (effect) Code.OK else Code.REJECTED, if (effect) 1 else 0, start)
                } catch (e: Exception) {
                    if (batch.submission == Submission.STARTED) {
                        journal.change { it.copy(submission = Submission.UNKNOWN) }
                        record(run, Stage.SUBMIT, Code.SAVE_UNKNOWN, 0, start)
                        throw Refused(Code.SAVE_UNKNOWN)
                    }
                    throw e
                }
            }
            else -> throw Refused(Code.INVALID_LINK)
        }
    }

    private fun fields(ref: Evidence) = buildJsonObject {
        put("evidence", ref.id)
        put("field", READING)
    }

    private inline fun <T> measure(run: String, stage: Stage, count: Int = 1, block: () -> T): T {
        val start = System.nanoTime()
        try {
            return block().also { record(run, stage, Code.OK, count, start) }
        } catch (failure: Exception) {
            val code = when (failure) {
                is Refused -> failure.code
                is TimeoutCancellationException -> Code.TIMEOUT
                is CancellationException -> Code.CANCELLED
                else -> Code.REJECTED
            }
            record(run, stage, code, 0, start)
            if (failure is CancellationException) throw failure
            throw Refused(code)
        }
    }

    private fun record(run: String, stage: Stage, code: Code, count: Int, start: Long) {
        val metric = Metric(run, stage, code, count, (System.nanoTime() - start) / 1_000_000)
        journal.change { it.copy(metrics = it.metrics + metric) }
    }

    private companion object { const val COST = 100L } // Host fixture price in micro-USD.
}
