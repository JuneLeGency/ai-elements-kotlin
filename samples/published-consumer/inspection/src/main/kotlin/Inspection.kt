package dev.ai.elements.samples.inspection

import dev.ai.elements.core.agent.askUserQuestions
import dev.ai.elements.core.agent.askUserSchema
import dev.ai.elements.core.chat.InputResponse
import dev.ai.elements.core.model.FilePart
import java.io.File
import java.io.FileOutputStream
import java.math.BigDecimal
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

internal fun opaque() = UUID.randomUUID().toString()
internal fun digest(value: String) = MessageDigest.getInstance("SHA-256").digest(value.encodeToByteArray())
    .joinToString("") { "%02x".format(it) }

internal enum class Photo { A, B, C }
internal enum class Purpose { REVIEW, CONFIRM, SUBMIT }
internal enum class Code {
    OK, WRONG_SCOPE, INVALID_LINK, RESELECT, REVOKED, STALE_VERSION, NO_VISION,
    BAD_DECIMAL, POSSIBLE_DUPLICATE, UNKNOWN_VISIT, UNEXPECTED_RESULT, LIMIT,
    TIMEOUT, REJECTED, INTERRUPTED, SKILL_CHANGED, SAVE_UNKNOWN, STORAGE, CANCELLED,
}

@Serializable
internal data class Evidence(val id: String, val version: Long, val fixture: Photo)
@Serializable
internal data class Finding(val evidence: String, val path: String, val code: Code, val reviewable: Boolean)
@Serializable
internal data class Summary(val evidence: String, val device: String, val reading: String?, val date: String?)

// All fields on the model side are untrusted, even a valid decimal. Never serialize a Candidate.
internal class Candidate(val evidence: String, val device: String?, val reading: String, val date: String?)
internal data class Checked(val row: Summary, val issues: List<Finding>)
internal fun interface Validator { fun check(ref: Evidence, raw: Candidate): Checked }

/** Sample-specific validation. No Double conversion, rounding or blanket replacement. */
internal val equipmentValidator = Validator { ref, raw ->
    require(raw.evidence == ref.id && raw.device in setOf("P17", "K22"))
    require(raw.date == null || raw.date in setOf("2026-03-02", "2026-03-09"))
    val exact = raw.reading.takeIf {
        it.length <= 128 && it.matches(Regex("""-?[0-9]+(\.[0-9]+)?""")) && it.toBigDecimalOrNull() != null
    }
    val issues = buildList {
        if (exact == null) add(Finding(ref.id, "/reading", Code.BAD_DECIMAL, true))
        if (ref.fixture == Photo.C) add(Finding(ref.id, "/device", Code.POSSIBLE_DUPLICATE, false))
        if (raw.date == null) add(Finding(ref.id, "/date", Code.UNKNOWN_VISIT, false))
    }
    Checked(Summary(ref.id, requireNotNull(raw.device), exact, raw.date), issues)
}

internal fun initialCandidate(ref: Evidence) = when (ref.fixture) {
    Photo.A -> Candidate(ref.id, "P17", "3.1250", "2026-03-02")
    Photo.B -> Candidate(ref.id, "K22", "8.?00", "2026-03-09")
    Photo.C -> Candidate(ref.id, "P17", "3.1250", null)
}

internal enum class AnswerState { UNANSWERED, PARTIAL, UNSURE, RESOLVED, DECLINED, DISMISSED }
internal enum class Submission { NONE, DENIED, STARTED, COMMITTED, UNKNOWN }
internal enum class Stage { SKILL, MODEL, VALIDATE, REVIEW, CONFIRM, SUBMIT }

@Serializable
internal data class Metric(
    val run: String, val stage: Stage, val code: Code, val count: Int, val elapsedMs: Long,
)

/** App-owned recovery facts. No image locators, raw model text, free-form input or live request ID. */
@Serializable
internal data class Inspection(
    val owner: String,
    val conversation: String,
    val batch: String = opaque(),
    val refs: List<Evidence> = Photo.entries.map { Evidence(opaque(), 1, it) },
    val rows: List<Summary> = emptyList(),
    val issues: List<Finding> = emptyList(),
    val scanRun: String? = null,
    val reviewRun: String? = null,
    val reviewed: Boolean = false,
    val requests: Int = 0,
    val reservedMicros: Long = 0,
    val answers: Map<String, String> = emptyMap(),
    val answerState: AnswerState = AnswerState.UNANSWERED,
    val submission: Submission = Submission.NONE,
    val skillDigest: String? = null,
    val metrics: List<Metric> = emptyList(),
) {
    fun evidence(photo: Photo) = refs.single { it.fixture == photo }
    fun row(ref: Evidence) = rows.single { it.evidence == ref.id }
    val uncertainRead get() = requests > 0 && !reviewed
    val unresolved get() = groups().filter { it.key !in answers }
    val ready get() = reviewed && issues.isEmpty() && unresolved.isEmpty() && submission == Submission.NONE

    fun merge(ref: Evidence, checked: Checked, run: String): Inspection {
        require(ref == evidence(Photo.B) && reviewRun == run && !reviewed)
        require(checked.row.evidence == ref.id && issues.any { it.evidence == ref.id && it.path == "/reading" && it.reviewable })
        require(checked.issues.none { it.evidence == ref.id && it.path == "/reading" })
        val value = requireNotNull(checked.row.reading)
        require(value.length <= 128 && value.matches(Regex("""-?[0-9]+(\.[0-9]+)?""")))
        BigDecimal(value) // Preserve the original representation, including trailing zeros.
        return copy(
            rows = rows.map { if (it.evidence == ref.id) it.copy(reading = value) else it },
            issues = issues.filterNot { it.evidence == ref.id && it.path == "/reading" },
            reviewed = true,
        )
    }

    // A host key, not the localised title or the row index, identifies each independent field.
    fun groups(): List<Group> {
        val c = evidence(Photo.C).id
        return listOf(
            Group(c, "/device", "C 与 A 是同一设备吗？", mapOf("same" to "同一设备", "different" to "不同设备")),
            Group(c, "/date", "C 属于哪次巡检？", mapOf("first" to "3 月 2 日", "second" to "3 月 9 日")),
        )
    }

    fun applyAnswer(response: InputResponse): Inspection {
        if (response is InputResponse.Decline) return copy(answerState = AnswerState.DECLINED)
        if (response is InputResponse.Cancel) return copy(answerState = AnswerState.DISMISSED)
        val choices = requireNotNull(checkedChoices(unresolved, response))
        val resolved = choices.filterValues { it != "unsure" }
        val accepted = unresolved.filter { it.key in resolved }
        val visit = accepted.singleOrNull { it.path == "/date" }
        val date = when (visit?.let { resolved[it.key] }) {
            "first" -> "2026-03-02"
            "second" -> "2026-03-09"
            else -> null
        }
        return copy(
            rows = rows.map { if (date != null && it.evidence == visit?.evidence) it.copy(date = date) else it },
            issues = issues.filterNot { issue -> accepted.any { it.evidence == issue.evidence && it.path == issue.path } },
            answers = answers + resolved,
            answerState = when {
                resolved.isEmpty() -> AnswerState.UNSURE
                resolved.size < choices.size -> AnswerState.PARTIAL
                else -> AnswerState.RESOLVED
            },
        )
    }
}

internal class Group(val evidence: String, val path: String, val title: String, labels: Map<String, String>) {
    val key = digest("$evidence|$path").take(24)
    val options = labels + ("unsure" to "暂不确定")
}

internal fun questions(groups: List<Group>): JsonObject = buildJsonObject {
    require(groups.distinctBy { it.key }.size == groups.size && groups.all { "unsure" in it.options })
    putJsonArray("questions") {
        for (group in groups) addJsonObject {
            put("header", group.key)
            put("question", group.title)
            put("multi_select", false)
            putJsonArray("options") {
                for ((code, label) in group.options) addJsonObject {
                    put("label", code)
                    put("description", label)
                }
            }
        }
    }
}

internal fun schema(groups: List<Group>) = askUserSchema(askUserQuestions(questions(groups)))

internal fun checkedChoices(groups: List<Group>, response: InputResponse): Map<String, String>? {
    if (response !is InputResponse.Accept) return emptyMap()
    val values = response.content ?: return null
    if (groups.isEmpty() || values.keys != groups.map { it.key }.toSet()) return null
    return groups.associate { group ->
        val selected = values[group.key] as? JsonPrimitive ?: return null
        if (!selected.isString || selected.content !in group.options) return null
        group.key to selected.content
    }
}

/** The caller supplies opaque account and conversation IDs, never customer names. */
internal class Access(
    val owner: String,
    val conversation: String,
    val image: suspend (Evidence) -> FilePart,
) {
    @Volatile var signedIn = owner
    @Volatile var activeConversation = conversation
    @Volatile var vision = true
    @Volatile var purposeAllowed: (Evidence, Purpose) -> Boolean = { ref, purpose ->
        purpose != Purpose.REVIEW || ref.fixture == Photo.B
    }
    @Volatile var version: (Evidence) -> Long? = { it.version }

    fun verify(batch: Inspection, ref: Evidence, purpose: Purpose): Code {
        if (signedIn != batch.owner || activeConversation != batch.conversation) return Code.WRONG_SCOPE
        if (batch.refs.singleOrNull { it.id == ref.id } != ref) return Code.INVALID_LINK
        if (!purposeAllowed(ref, purpose)) return Code.REVOKED
        val current = version(ref) ?: return Code.RESELECT
        if (current != ref.version) return Code.STALE_VERSION
        if (purpose == Purpose.REVIEW && !vision) return Code.NO_VISION
        return Code.OK
    }
}

/** Single owning process, one batch per private directory. Use encrypted transactions for real data. */
internal class Journal(private val file: File, access: Access) {
    private val state = MutableStateFlow(if (file.exists()) Json.decodeFromString(Inspection.serializer(), file.readText())
        else Inspection(access.owner, access.conversation).also(::write))
    val flow = state.asStateFlow()
    val current get() = state.value

    init {
        require(current.owner == access.owner && current.conversation == access.conversation)
        require(current.refs.size == 3 && current.refs.map { it.fixture }.toSet() == Photo.entries.toSet())
        require(current.refs.distinctBy { it.id }.size == current.refs.size)
    }

    @Synchronized
    fun change(edit: (Inspection) -> Inspection) {
        val next = edit(current)
        write(next)
        state.value = next
    }

    private fun write(value: Inspection) {
        val directory = requireNotNull(file.parentFile)
        check(directory.isDirectory || directory.mkdirs())
        val tmp = File.createTempFile("review-", ".tmp", directory)
        try {
            FileOutputStream(tmp).use {
                it.write(Json.encodeToString(Inspection.serializer(), value).encodeToByteArray())
                it.fd.sync()
            }
            check(tmp.renameTo(file))
        } finally {
            tmp.delete()
        }
    }
}
