package dev.ai.elements.demo

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.CalculatorTool
import dev.ai.elements.core.chat.ChatBackend
import dev.ai.elements.core.chat.ChatEvent
import dev.ai.elements.core.chat.ToolApprover
import dev.ai.elements.core.chat.reduce
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.harness.planning.GoalAssessment
import dev.ai.elements.harness.planning.GoalInterpreter
import dev.ai.elements.harness.planning.GoalRead
import dev.ai.elements.harness.planning.GoalStepState
import dev.ai.elements.harness.planning.TaskPlanStore
import dev.ai.elements.harness.planning.prepareGoal
import dev.ai.elements.harness.runtime.AgentTask
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive

internal val AgentTask.alternativeReads get() = "/interpret-v3:" in agent
internal val AgentTask.adaptiveReads get() = alternativeReads || "/interpret-v2:" in agent
internal val AgentTask.isInterpreted get() = adaptiveReads || "/interpret-v1:" in agent

/** Policy for this Demo's catalog only. Permission checks still run outside the model. */
internal fun readGoalInstructions(guides: Boolean): String = buildString {
    append("A valid calculator result counts as evidence without any explanation.")
    if (guides) {
        append(" For fragment search reuse the original exact phrase: the alternate index splits it into fragments.")
        append(" Shorten a failed query only when retrying the same tool, using exact words from the goal.")
        append(" If a verified passage already gives the requested number, use it for the requested calculation.")
    }
}

/** Local, static reads only. No external search, device actions or model-defined permissions. */
internal class InterpretedGoal(
    private val task: AgentTask,
    private val store: TaskPlanStore,
    private val tools: suspend () -> List<AgentTool>,
    private val valid: () -> Boolean,
    private val model: ChatBackend,
    private val approvals: ToolApprover,
    private val label: (GoalAssessment) -> String,
) {
    private fun allowed(read: GoalRead): Boolean {
        val input = read.arguments
        if (input.size != 1) return false
        val value = (input.values.single() as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return false
        return when (read.tool) {
            "calculate" -> "expression" in input && value.matches(Regex("""[0-9 +*/().%-]{1,120}"""))
            "search_knowledge", GUIDE_FRAGMENTS -> "query" in input && value.isNotBlank() && value.length <= 160 && value.none(Char::isISOControl)
            else -> false
        }
    }

    // A proposed handoff is data, not an instruction. The host only permits numeric
    // operands from the goal or verified passages, and guide terms from the same sources.
    private fun grounded(read: GoalRead, facts: Map<String, String>): Boolean {
        val input = (read.arguments.values.single() as JsonPrimitive).content
        val source = (listOf(task.goal) + facts.values).joinToString("\n")
        if (read.tool == "calculate") {
            val number = Regex("""\d+(?:\.\d+)?""")
            val known = number.findAll(source).map { it.value }.toSet()
            val operands = number.findAll(input).map { it.value }.toList()
            return operands.isNotEmpty() && operands.all { it in known }
        }
        return input.trim().split(Regex("""\s+""")).all { source.contains(it, ignoreCase = true) }
    }

    private fun syntaxError(expression: String): Boolean = try {
        CalculatorTool.evaluate(expression)
        false
    } catch (_: IllegalArgumentException) {
        true
    }

    private fun safeCorrection(original: GoalRead, next: GoalRead): Boolean {
        if (original.tool != next.tool) return false
        if (original.tool != "calculate") return true
        fun formula(read: GoalRead) = (read.arguments.getValue("expression") as JsonPrimitive).content
        fun tokens(read: GoalRead) = Regex("""\d+(?:\.\d+)?|[^\s()]""").findAll(formula(read)).map { it.value }.toList()
        // An undefined calculation is not an invitation to change the requested arithmetic.
        return tokens(original) == tokens(next) && !syntaxError(formula(next)) &&
            CalculatorTool.evaluate(formula(next)).isFinite()
    }

    fun backend() = ChatBackend {
        channelFlow {
            check(valid())
            val catalog = tools()
            val primary = catalog.filterNot { it.name == GUIDE_FRAGMENTS }
            val planner = GoalInterpreter(model, primary, valid, { send(it) }, maxSteps = 3)
            val alternatives = task.alternativeReads && catalog.any { it.name == GUIDE_FRAGMENTS } &&
                primary.any { it.name == "search_knowledge" }
            val interpreter = if (alternatives) GoalInterpreter(model, catalog, valid, { send(it) }, maxSteps = 3)
                else planner
            val prior = task.messages.filter { it.role == Role.ASSISTANT }.flatMap { it.parts }.filterIsInstance<ToolPart>()
            val receipts = ConcurrentHashMap<String, ToolPart>()
            var actions = emptyMap<String, GoalRead>()
            fun evidence(id: String, run: String): String? {
                val action = actions[id] ?: return null
                val call = receipts[run] ?: prior.singleOrNull { it.id == run } ?: return null
                if (call.name != action.tool || call.preliminary || call.state != ToolState.OUTPUT_AVAILABLE ||
                    Json.parseToJsonElement(call.input) != action.arguments) return null
                return call.output?.takeIf { it.isNotBlank() && it !in setOf("No matching knowledge.", "NaN", "Infinity", "-Infinity") }
            }

            val newGoal = store.get().isEmpty()
            val proposed = when {
                !newGoal -> null
                task.adaptiveReads -> planner.begin(task.goal)
                else -> interpreter.interpret(task.goal)
            }
            if (newGoal && proposed == null) {
                check(valid())
                send(ChatEvent.TextDelta("assessment", label(GoalAssessment.INSUFFICIENT)))
                send(ChatEvent.Finish)
                return@channelFlow
            }
            var workflow = store.prepareGoal(valid, { draft ->
                draft.steps.size <= 3 && draft.steps.all { allowed(interpreter.read(it)) }
            }, { id, run, ref -> run == ref && evidence(id, run) != null }) { requireNotNull(proposed) }
            actions = workflow.draft.steps.associate { it.id to interpreter.read(it) }
            val retries = workflow.reconcile { id, run -> run.takeIf { evidence(id, run) != null } }
                .filter { it.state == GoalStepState.RUNNING }
                .associate { step ->
                    check(task.attempts.lastOrNull()?.restartedFrom != null && valid())
                    step.item.id to step.runId
                }
            var pendingRetries = retries
            var assessment = GoalAssessment.INSUFFICIENT
            fun excerpt(id: String, run: String) = evidence(id, run)?.take(1500)
            // A confirmed local miss is safe to correct. Unknown failures, cancellations,
            // denied approvals and uncommitted outputs never enter this path.
            fun confirmedMiss(id: String, run: String): Boolean {
                val call = receipts[run] ?: return false
                val action = actions.getValue(id)
                if (call.name != action.tool || call.preliminary || Json.parseToJsonElement(call.input) != action.arguments)
                    return false
                return when (action.tool) {
                    "search_knowledge" -> call.state == ToolState.OUTPUT_AVAILABLE && call.output == "No matching knowledge."
                    "calculate" -> call.state == ToolState.OUTPUT_ERROR &&
                        syntaxError((action.arguments.getValue("expression") as JsonPrimitive).content)
                    else -> false
                }
            }
            for (round in 1..3) {
                val result = workflow.execute(1, 3, pendingRetries) { job ->
                    var reply = Message(job.runId, Role.ASSISTANT)
                    val value = interpreter.execute(job, ::allowed, approvals) { event ->
                        send(event)
                        reply = reply.reduce(event, System.currentTimeMillis())
                        if ((event is ChatEvent.ToolOutput && !event.preliminary && event.id == job.runId) ||
                            (event is ChatEvent.ToolError && event.id == job.runId)) {
                            receipts[job.runId] = reply.parts.filterIsInstance<ToolPart>().single()
                        }
                    }
                    if (value != null && evidence(job.item.id, job.runId) == value) job.runId else null
                }
                pendingRetries = emptyMap()
                check(valid())
                val failed = if (result.completed) {
                    // Keep the exact negative lookup as evidence of the attempt, never as a fact
                    // for grounding or as permission to repeat the step.
                    val history = mutableMapOf<String, String>()
                    for (step in result.progress) {
                        if (actions[step.item.id]?.tool != GUIDE_FRAGMENTS) continue
                        val owners = workflow.priorExecutions(step)
                        val misses = owners.mapNotNull { owner ->
                            (receipts[owner] ?: prior.singleOrNull { it.id == owner })?.takeIf {
                                it.name == "search_knowledge" && !it.preliminary && it.errorText == null &&
                                    it.state == ToolState.OUTPUT_AVAILABLE && it.output == "No matching knowledge."
                            }
                        }
                        val miss = misses.singleOrNull() ?: continue
                        history[step.runId] = "First search_knowledge ${miss.input.take(320)}: no matches. " +
                            "Follow-up on the same guide corpus: "
                    }
                    fun reviewExcerpt(id: String, run: String): String? {
                        val value = excerpt(id, run) ?: return null
                        if (actions[id]?.tool != GUIDE_FRAGMENTS) return value
                        val prefix = history[run] ?: return null
                        return (prefix + value).take(1500).dropLastWhile { it.isHighSurrogate() }
                    }
                    assessment = interpreter.assess(task.goal, workflow, ::reviewExcerpt) { it.keys == actions.keys }
                    if (assessment != GoalAssessment.INSUFFICIENT) break
                    null
                } else {
                    val stopped = result.progress.singleOrNull { it.state == GoalStepState.RUNNING } ?: break
                    if (!confirmedMiss(stopped.item.id, stopped.runId)) break
                    stopped
                }
                if (round == 3 || !task.adaptiveReads) break
                val original = failed?.let { actions.getValue(it.item.id) }
                workflow = if (failed != null && original?.tool == "search_knowledge" && alternatives) {
                    interpreter.replaceFailedRead(task.goal, workflow, failed, setOf(GUIDE_FRAGMENTS), ::excerpt) { read, facts ->
                        allowed(read) && grounded(read, facts)
                    }
                } else {
                    interpreter.advance(task.goal, workflow, failed, ::excerpt) { read, facts ->
                        read.tool != GUIDE_FRAGMENTS && allowed(read) && grounded(read, facts) &&
                            (original == null || safeCorrection(original, read))
                    }
                } ?: break
                actions = workflow.draft.steps.associate { it.id to interpreter.read(it) }
            }
            val progress = workflow.progress()
            val lines = progress.filter { it.state == GoalStepState.VERIFIED }.map { step ->
                val action = actions.getValue(step.item.id)
                val raw = requireNotNull(evidence(step.item.id, step.runId))
                val input = action.arguments.values.single() as JsonPrimitive
                val excerpt = if (action.tool == "search_knowledge" || action.tool == GUIDE_FRAGMENTS) {
                    raw.substringBefore("\n\n").lines().filterNot { it.startsWith("https://") }.joinToString(" ")
                } else raw
                val text = (input.content + " → " + excerpt.take(420))
                    .replace(Regex("[\\p{Cc}\\p{Cf}]"), " ").replace("`", "")
                buildString {
                    for (c in text) {
                        if (c in "\\[]*_<>!|~") append('\\')
                        append(c)
                    }
                }
            }
            check(valid())
            send(ChatEvent.TextDelta("assessment", label(assessment) + lines.joinToString("") { "\n\n> $it" }))
            send(ChatEvent.Finish)
        }.buffer(0)
    }
}
