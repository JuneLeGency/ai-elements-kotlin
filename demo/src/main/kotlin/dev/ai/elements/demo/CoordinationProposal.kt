package dev.ai.elements.demo

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.TaskAction
import dev.ai.elements.harness.runtime.TaskDependency
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

internal data class GoalDraft(
    val conversation: String,
    val owner: String,
    val text: String,
    val candidates: List<AgentTask>,
    val nonce: String = UUID.randomUUID().toString(),
    val selected: Set<String> = emptySet(),
    val repairInputs: List<TaskDependency> = emptyList(),
    val repairOf: TaskDependency? = null,
    val staged: Boolean = false,
    val review: Boolean = false,
    val tomorrow: Boolean = false,
    val investigate: Boolean = false,
) {
    val repairCount get() = if (repairOf == null) null else repairInputs.size - selected.size

    /** Replacements occupy holes in the old order. Only a user selection can bind a newer run. */
    fun slots(ids: Set<String>): List<AgentTask?> {
        val chosen = candidates.filter { it.id in ids }
        if (repairOf == null) return chosen
        val originalIds = repairInputs.map { it.taskId }.toSet()
        val replacements = chosen.filterNot { it.id in originalIds }.iterator()
        return repairInputs.map { original ->
            if (original.taskId in selected) {
                chosen.singleOrNull { it.id == original.taskId && it.runId == original.runId }
            } else if (original.taskId in ids) {
                chosen.singleOrNull { it.id == original.taskId && it.runId != original.runId }
            } else if (replacements.hasNext()) replacements.next() else null
        }
    }

    fun resolve(ids: Set<String>): List<AgentTask>? {
        if (ids.size !in 1..4 || repairOf != null && (ids.size != repairInputs.size || !ids.containsAll(selected))) return null
        val rows = slots(ids).filterNotNull()
        return rows.takeIf { rows.size == ids.size && rows.map { it.id }.toSet() == ids &&
            rows.all { it.conversationId == conversation } }
    }
}

internal fun dependentInstruction(text: String): String? {
    val request = text.trim()
    if (request == "/after") return ""
    return Regex(
        """^(?:/after\s+|等(?:这几项|这些|上述|这两项|这几个|所有)?任务(?:都)?(?:完成|结束|跑完)(?:以?后)?|等(?:它们|这两项|这些结果)(?:都)?(?:完成|出来|跑完)后|待任务完成后|(?:once|after) (?:these |both |the )?tasks (?:finish|complete))\s*[,，:：]?\s*(.*)$""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    ).matchEntire(request)?.groupValues?.get(1)
}

/** Only a suggestion. The model cannot approve, stop, dispatch or write to an existing task here. */
internal class CoordinationProposal(
    private val conversation: String,
    private val candidates: List<AgentTask>,
    private val propose: suspend (TaskCommand) -> Boolean,
) : AgentTool {
    private val used = AtomicBoolean()
    override val name = "propose_task_update"
    override val description = "For a user asking to refine, revise or ask about existing background work, " +
        "propose the change for human confirmation instead of delegating again. " +
        "Use follow_up to retain context or revise to replace a goal. Use an exact taskId from this chat or an empty string for ambiguous references. Never approve anything."
    override val parameters = Json.parseToJsonElement(
        """{"type":"object","properties":{"action":{"type":"string","enum":["follow_up","revise"]},"taskId":{"type":"string"},"instruction":{"type":"string"}},"required":["action","taskId","instruction"],"additionalProperties":false}"""
    ).jsonObject

    override suspend fun execute(arguments: JsonObject): String {
        fun field(key: String) = (arguments[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
        val action = field("action")
        val text = field("instruction")
        val id = field("taskId")
        val invalid = "No task changed. Ask the user to clarify."
        if (arguments.size != 3 || action !in setOf("follow_up", "revise") || id == null ||
            text == null || text.length !in 1..2000) return invalid
        val choices = candidates.filter {
            it.conversationId == conversation && (id.isBlank() || it.id == id) &&
                (it.isActive || it.status == AgentTaskStatus.COMPLETED)
        }
        if (choices.isEmpty() || !used.compareAndSet(false, true)) return invalid
        val accepted = propose(TaskCommand(conversation, TaskAction.FOLLOW_UP, text, choices,
            choices.singleOrNull(), conversational = true, revise = action == "revise", proposed = true))
        return if (accepted) "Proposal shown. No task changed yet. Wait for the user. Do not call other tools." else invalid
    }
}
