package dev.ai.elements.demo

import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.TaskAction
import dev.ai.elements.harness.runtime.TaskIntent

/** Only a deliberate composer action can address a running task. Never parse provider output. */
internal data class TaskCommand(
    val conversationId: String,
    val action: TaskAction,
    val text: String,
    val choices: List<AgentTask>,
    val target: AgentTask? = null,
)

private val inspect = Regex(
    """^(?:/status\b|task status\b|check task\b|show task\b|查看任务|查询任务|任务进度|任务状态|查看任務|查詢任務|任務進度|任務狀態|タスクの状態)\s*[:：]?\s*(.*)$""",
    RegexOption.IGNORE_CASE,
)
private val stop = Regex(
    """^(?:/stop\b|stop task\b|cancel task\b|停止任务|取消任务|停止任務|取消任務|タスクを停止)\s*[:：]?\s*(.*)$""",
    RegexOption.IGNORE_CASE,
)
private val follow = Regex(
    """^(?:/follow\b|follow up on\b|追加任务|补充任务|追加任務|補充任務|タスクに追加)\s*(.*)$""",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
)
private val separator = Regex("""\s*[|｜:：]\s*""")

/** Conservative, literal matching. Missing targets go through the conversation's chooser. */
internal fun taskIntent(text: String): TaskIntent? {
    val prompt = text.trim()
    inspect.matchEntire(prompt)?.let { return TaskIntent(TaskAction.INSPECT, it.groupValues[1]) }
    stop.matchEntire(prompt)?.let { return TaskIntent(TaskAction.STOP, it.groupValues[1]) }
    follow.matchEntire(prompt)?.let {
        val fields = it.groupValues[1].split(separator, limit = 2)
        val instruction = fields.last().trim()
        if (instruction.isEmpty()) return TaskIntent(TaskAction.CLARIFY)
        return TaskIntent(TaskAction.FOLLOW_UP, fields.firstOrNull()?.takeIf { fields.size == 2 }, text = instruction)
    }
    return when (prompt.trimEnd('?', '？').lowercase()) {
        "进展如何", "任务怎么样了", "做到哪了", "任務進度如何", "how are my tasks going", "show my tasks" -> TaskIntent(TaskAction.INSPECT)
        "停掉刚才的任务", "停止这个任务", "停止這個任務", "stop that task", "cancel that task" -> TaskIntent(TaskAction.STOP)
        else -> null
    }
}
