package dev.ai.elements.demo

import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.TaskAction
import dev.ai.elements.harness.runtime.TaskIntent


/** Composer-only grammar. Never classify provider messages or interpret chat text as approval. */
internal data class CoordinationIntent(val topic: String, val instruction: String, val revise: Boolean)

private val changeGoal = Regex(
    """^(?:把|将|將)?(.*?)(?:的目标改为|的目标改成|的目標改成|任务改成|任务改为|任務改成|改目标为|改成|改为|改為)\s*[:：]?\s*(.+)$""",
    RegexOption.DOT_MATCHES_ALL,
)
private val askAgain = Regex(
    """^(?:再问一下|再問一下|追问|追問|继续问|繼續問|再查一下|follow up on)\s*([^:：|｜]*)[:：|｜]\s*(.+)$""",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
)
private val pronoun = Regex("""^(?:刚才|剛才|之前|上面|前面)?(?:这|這|那|上)?(?:个|個|一项|一項|项|項|份)?(?:任务|任務|结果|結果|报告|報告|它)?$""")

internal fun coordinationIntent(text: String): CoordinationIntent? {
    val s = text.trim()
    if (s.startsWith("/revise ", true)) {
        val parts = s.substringAfter(' ').split(separator, limit = 2)
        return CoordinationIntent(if (parts.size == 2) parts.first().trim() else "", parts.last().trim(), true)
    }
    if (s.startsWith("修改任务目标：") || s.startsWith("修改目标：")) {
        return CoordinationIntent("", s.substringAfter('：').trim(), true)
    }
    if (s.startsWith("追问：") || s.startsWith("追問：")) return CoordinationIntent("", s.substringAfter('：').trim(), false)
    askAgain.matchEntire(s)?.let { return CoordinationIntent(it.groupValues[1].trim(), it.groupValues[2].trim(), false) }
    Regex("""^(?:刚才那个|剛才那個|这个任务|這個任務|那个任务|那個任務|它)[，, ]*(还有什么|还有哪些|再补充|再查|能否|为什么|怎么|什么时候|多少|具体|的来源|的依据)(.+)?$""")
        .matchEntire(s)?.let { return CoordinationIntent("", s, false) }
    Regex("""^change (?:the )?(.+?) (?:task|goal) to (.+)$""", RegexOption.IGNORE_CASE).matchEntire(s)?.let {
        val topic = it.groupValues[1].takeUnless { name -> name.lowercase() in setOf("that", "this", "previous") }
        return CoordinationIntent(topic.orEmpty(), it.groupValues[2].trim(), true)
    }
    Regex("""^(?:what about|why did|when will) (?:that|the previous|this) task\b.*$""", RegexOption.IGNORE_CASE)
        .matchEntire(s)?.let { return CoordinationIntent("", s, false) }
    val change = changeGoal.matchEntire(s) ?: return null
    val subject = change.groupValues[1].trim()
    if (subject.isNotEmpty() && !pronoun.matches(subject) && !s.contains("任务") && !s.contains("目标") &&
        !s.contains("任務") && !s.contains("目標")) return null
    return CoordinationIntent(subject, change.groupValues[2].trim(), true)
}

internal fun CoordinationIntent.candidates(tasks: List<AgentTask>): List<AgentTask> {
    val subject = topic.removeSuffix("的").trim()
    if (subject.isBlank() || pronoun.matches(subject)) return tasks
    val exact = tasks.filter { it.id == subject || it.goal.equals(subject, true) }
    if (exact.isNotEmpty()) return exact
    if (subject.matches(Regex("[a-fA-F0-9-]{36}"))) return emptyList()
    val token = subject.removeSuffix("任务").removeSuffix("任務").trim()
    return tasks.filter { token.isNotEmpty() && it.goal.contains(token, ignoreCase = true) }
}

internal fun wantsSummary(text: String) = text.trim().trimEnd('?', '？').lowercase() in setOf(
    "/summary", "汇总任务", "汇总一下", "汇总一下任务结果", "汇总任务结果", "哪些任务失败了", "任务汇总",
    "彙整任務", "summarize my tasks", "summarize task results", "タスクをまとめて",
)

/** Only a deliberate composer action can address a running task. Never parse provider output. */
internal data class TaskCommand(
    val conversationId: String,
    val action: TaskAction,
    val text: String,
    val choices: List<AgentTask>,
    val target: AgentTask? = null,
    val conversational: Boolean = false,
    val revise: Boolean = false,
    val proposed: Boolean = false,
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
