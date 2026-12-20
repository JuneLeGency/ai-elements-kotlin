package dev.ai.elements.harness

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.lang.ref.WeakReference
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** One editable field corresponding to [UserProfile], with matching length constraints. */
enum class ProfileField(val maxChars: Int) {
    PREFERRED_NAME(80),
    LANGUAGE(80),
    HABITS(512),
    PREFERENCES(512),
    ;

    /** Read this field's trimmed value from [profile] (empty string when unset). */
    fun valueOf(profile: UserProfile): String = when (this) {
        PREFERRED_NAME -> profile.preferredName.trim()
        LANGUAGE -> profile.language.trim()
        HABITS -> profile.habits.trim()
        PREFERENCES -> profile.preferences.trim()
    }
}

/** Operation proposed by a user-profile candidate. */
enum class ProfileAction { SET, UPDATE, REMOVE }

/** Outcome recorded in the user-profile review audit trail. */
enum class ProfileDecision { ACCEPTED, REJECTED, WITHDRAWN }

/** Evaluation status returned when proposing profile candidates. */
enum class ProfileProposalStatus {
    QUEUED,
    DUPLICATE,
    EXPIRED,
    CONFLICT,
    SUPPRESSED_REJECTED,
    SUPPRESSED_WITHDRAWN,
}

/**
 * Traceable origin of a proposed [UserProfile] change.
 * Textual excerpts are redacted in [toString] so logs never leak conversation content.
 */
data class ProfileSource(
    val conversationId: String,
    val turnId: String,
    val taskId: String? = null,
    val runId: String? = null,
    val excerpt: String,
    val recordedAt: Long,
) {
    init {
        require(conversationId.isNotBlank() && turnId.isNotBlank()) { "Source IDs must not be blank." }
        require(taskId?.isBlank() != true && runId?.isBlank() != true) { "Optional source IDs must not be blank." }
        require(excerpt.isNotBlank() && excerpt.length <= MAX_EXCERPT_CHARS) {
            "Source excerpt must be 1..$MAX_EXCERPT_CHARS characters."
        }
        require(excerpt.none { it.isISOControl() && it != '\n' && it != '\t' }) {
            "Source excerpt must not contain control characters."
        }
        require(recordedAt > 0) { "recordedAt must be positive." }
    }

    /** Stable opaque identifier for the source turn, including task/run scope when present. */
    val turnKey: String
        get() = listOfNotNull(conversationId, if (runId == null) taskId else taskId.orEmpty(), runId, turnId).joinToString(":") {
            it.replace("%", "%25").replace(":", "%3A")
        }

    override fun toString(): String =
        "ProfileSource(conversationId=$conversationId, turnId=$turnId, taskId=$taskId, runId=$runId, excerpt=[redacted], recordedAt=$recordedAt)"

    companion object {
        const val MAX_EXCERPT_CHARS = 512
    }
}

/**
 * A proposed [UserProfile] change awaiting explicit per-item user confirmation.
 * Shows provenance ([source]), prior value ([previousValue]), proposed value ([proposedValue]),
 * and target [scope] (such as a recipient or channel identifier owned by the host).
 * Values are validated to match [UserProfile]'s single-line plain-text rules and redacted in [toString].
 */
data class ProfileCandidate(
    val id: String,
    val field: ProfileField,
    val action: ProfileAction,
    val scope: String,
    val previousValue: String? = null,
    val proposedValue: String? = null,
    val source: ProfileSource,
    val expiresAt: Long? = null,
    val reason: String = "",
) {
    init {
        require(id.isNotBlank() && id.length <= MAX_ID_CHARS) { "Candidate ID must be 1..$MAX_ID_CHARS characters." }
        require(scope.isNotBlank() && scope.length <= MAX_SCOPE_CHARS) {
            "Scope must be 1..$MAX_SCOPE_CHARS characters."
        }
        require(reason.length <= MAX_REASON_CHARS) { "Reason must be at most $MAX_REASON_CHARS characters." }
        require(expiresAt == null || expiresAt > 0) { "expiresAt must be positive when set." }
        when (action) {
            ProfileAction.SET -> {
                require(previousValue == null) { "SET candidates must not specify previousValue." }
                validateFieldValue(field, proposedValue, "proposedValue")
            }
            ProfileAction.UPDATE -> {
                validateFieldValue(field, previousValue, "previousValue")
                validateFieldValue(field, proposedValue, "proposedValue")
                require(previousValue!!.trim() != proposedValue!!.trim()) { "UPDATE candidates must change the value." }
            }
            ProfileAction.REMOVE -> {
                validateFieldValue(field, previousValue, "previousValue")
                require(proposedValue == null) { "REMOVE candidates must not specify proposedValue." }
            }
        }
    }

    internal val previousFingerprint: String?
        get() = previousValue?.let { UserProfileReview.fingerprint(scope, this.field, it) }

    /** Normalized SHA-256 fingerprint for the target value of this candidate within its [scope] and [field]. */
    val fingerprint: String
        get() = UserProfileReview.fingerprint(
            scope = scope,
            field = this.field,
            value = when (action) {
                ProfileAction.SET, ProfileAction.UPDATE -> requireNotNull(proposedValue)
                ProfileAction.REMOVE -> requireNotNull(previousValue)
            },
        )

    override fun toString(): String =
        "ProfileCandidate(id=$id, field=$field, action=$action, scope=$scope, previousValue=[redacted], proposedValue=[redacted], source=$source, expiresAt=$expiresAt, reason=[redacted])"

    companion object {
        const val MAX_ID_CHARS = 128
        const val MAX_SCOPE_CHARS = 128
        const val MAX_REASON_CHARS = 240

        internal fun validateFieldValue(field: ProfileField, raw: String?, label: String) {
            require(!raw.isNullOrBlank()) { "$label must not be blank." }
            val trimmed = raw.trim()
            require(trimmed.length <= field.maxChars) { "$label exceeds ${field.maxChars} characters for $field." }
            require(trimmed.none { it.isISOControl() || it == '\u2028' || it == '\u2029' }) {
                "Use single-line plain text for $label."
            }
        }
    }
}

data class ProfileProposalOutcome(
    val candidateId: String,
    val status: ProfileProposalStatus,
    val detail: String = "",
)

/**
 * Hash-only audit entry for a confirmed, rejected, or withdrawn [UserProfile] change.
 * Never retains rejected or deleted profile plaintext.
 */
data class ProfileAuditEntry(
    val id: String,
    val field: ProfileField,
    val scope: String,
    val action: ProfileAction,
    val decision: ProfileDecision,
    val fingerprint: String,
    val sourceTurnKey: String? = null,
    val decidedAt: Long,
)

/** Durable review state for one user-profile review ledger. */
data class UserProfileLedger(
    val revision: String = "",
    val pending: List<ProfileCandidate> = emptyList(),
    val rejectedFingerprints: Set<String> = emptySet(),
    val withdrawnFingerprints: Set<String> = emptySet(),
    val processedTurns: Set<String> = emptySet(),
    val audit: List<ProfileAuditEntry> = emptyList(),
)

/**
 * Persistence seam for [UserProfileLedger], using compare-and-swap on [UserProfileLedger.revision].
 * Corrupt storage must throw rather than returning an empty ledger so tombstones cannot be lost.
 */
interface UserProfileLedgerStore {
    suspend fun read(): UserProfileLedger
    suspend fun write(ledger: UserProfileLedger, expectedRevision: String): String
    suspend fun clear()
}

/**
 * File-backed atomic [UserProfileLedgerStore] using API 24-safe `fd.sync()` + rename writes
 * and striped mutex locks. Keeps zero new dependencies and zero library manifest permissions.
 */
class FileUserProfileLedgerStore(private val file: File) : UserProfileLedgerStore {
    private val path = file.canonicalPath
    private val lock = locks[path.hashCode().and(Int.MAX_VALUE) % locks.size]

    // File CAS detects a race only after the host callback. Coordinate the whole review
    // within this process, without holding an IO stripe while calling application code.
    internal val reviewGate = synchronized(gates) {
        gates.entries.removeAll { it.value.get() == null }
        gates[path]?.get() ?: Mutex().also { gates[path] = WeakReference(it) }
    }

    override suspend fun read(): UserProfileLedger = lock.withLock {
        withContext(Dispatchers.IO) { readUnlocked() }
    }

    override suspend fun write(ledger: UserProfileLedger, expectedRevision: String): String = lock.withLock {
        withContext(Dispatchers.IO) {
            val current = readUnlocked()
            if (current.revision != expectedRevision) {
                throw IllegalStateException("User profile review ledger changed; reload before retrying.")
            }
            val nextRevision = UUID.randomUUID().toString()
            val stored = ledger.copy(revision = nextRevision)
            val parent = file.absoluteFile.parentFile ?: throw IOException("Ledger file has no parent directory.")
            if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
                throw IOException("Cannot create user profile ledger directory.")
            }
            val tmp = File.createTempFile("profile-review-", ".tmp", parent)
            try {
                FileOutputStream(tmp).use { output ->
                    output.write(encodeLedger(stored).toByteArray(Charsets.UTF_8))
                    output.fd.sync()
                }
                if (!tmp.renameTo(file)) throw IOException("Cannot replace user profile review ledger.")
            } finally {
                tmp.delete()
            }
            nextRevision
        }
    }

    override suspend fun clear() = lock.withLock {
        withContext(Dispatchers.IO) {
            if (file.exists() && !file.delete()) {
                throw IOException("Cannot delete user profile review ledger.")
            }
        }
    }

    private fun readUnlocked(): UserProfileLedger {
        if (!file.exists()) return UserProfileLedger()
        check(file.isFile) { "User profile review ledger path is not a regular file." }
        val text = file.readText()
        if (text.isBlank()) throw IllegalStateException("User profile review ledger is empty or corrupt.")
        return decodeLedger(text)
    }

    companion object {
        const val FILENAME = ".user-profile-review.json"
        private val locks = Array(64) { Mutex() }
        private val gates = mutableMapOf<String, WeakReference<Mutex>>()

        /** Open a ledger isolated by an opaque host [scopeId] (hashed into a subdirectory name). */
        fun scoped(root: File, scopeId: String): FileUserProfileLedgerStore {
            require(scopeId.isNotBlank()) { "scopeId must not be blank." }
            val key = MessageDigest.getInstance("SHA-256")
                .digest(scopeId.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            return FileUserProfileLedgerStore(File(File(root, "profile-$key"), FILENAME))
        }
    }
}

/**
 * Coordinates reviewable [UserProfile] candidates with explicit per-item user confirmation and
 * hash-only rejection/withdrawal tombstones so old conversations can never silently overwrite
 * or resurrect profile details.
 */
class UserProfileReview(
    private val ledgerStore: UserProfileLedgerStore,
    private val maxPending: Int = 50,
    private val maxAuditEntries: Int = 200,
    private val maxProcessedTurns: Int = 2_000,
) {
    init {
        require(maxPending > 0 && maxAuditEntries > 0 && maxProcessedTurns > 0)
    }

    private val mutex = (ledgerStore as? FileUserProfileLedgerStore)?.reviewGate ?: Mutex()

    /** Read the current review ledger after checking `stillAuthorized`. */
    suspend fun ledger(stillAuthorized: () -> Boolean = { true }): UserProfileLedger = mutex.withLock {
        readAuthorized(stillAuthorized)
    }

    /**
     * Evaluate and queue [candidates] without modifying the active [UserProfile].
     * Pass all suggestions for a turn together. While [processedTurnKey] is retained,
     * another batch for that key cannot reintroduce an older value.
     * Suppresses expired, duplicate, rejected, and withdrawn values (by SHA-256 fingerprint) and
     * flags stale `previousValue` snapshots or conflicting pending items for the same `(scope, field)`.
     */
    suspend fun propose(
        candidates: List<ProfileCandidate>,
        currentValue: (ProfileField, String) -> String?,
        now: Long,
        stillAuthorized: () -> Boolean = { true },
        processedTurnKey: String? = null,
    ): List<ProfileProposalOutcome> = mutex.withLock {
        require(now > 0) { "now must be positive." }
        val ledger = readAuthorized(stillAuthorized)
        val pending = ledger.pending.toMutableList()
        val activePending = pending.filter { it.expiresAt == null || now < it.expiresAt }.toMutableList()
        val outcomes = mutableListOf<ProfileProposalOutcome>()
        var changed = activePending.size != pending.size

        val replay = !processedTurnKey.isNullOrBlank() && processedTurnKey in ledger.processedTurns
        for (candidate in candidates) {
            if (candidate.expiresAt != null && now >= candidate.expiresAt) {
                outcomes += ProfileProposalOutcome(candidate.id, ProfileProposalStatus.EXPIRED, "Candidate expired.")
                continue
            }
            val fp = candidate.fingerprint
            if (fp in ledger.withdrawnFingerprints || candidate.previousFingerprint in ledger.withdrawnFingerprints) {
                outcomes += ProfileProposalOutcome(candidate.id, ProfileProposalStatus.SUPPRESSED_WITHDRAWN, "Value was withdrawn.")
                continue
            }
            if (fp in ledger.rejectedFingerprints) {
                outcomes += ProfileProposalOutcome(candidate.id, ProfileProposalStatus.SUPPRESSED_REJECTED, "Candidate was previously rejected.")
                continue
            }
            if (replay || activePending.any { it.id == candidate.id || it.fingerprint == fp }) {
                outcomes += ProfileProposalOutcome(candidate.id, ProfileProposalStatus.DUPLICATE, "Already processed or pending review.")
                continue
            }
            val existing = currentValue(candidate.field, candidate.scope)?.trim()?.ifEmpty { null }
            val expectedPrev = candidate.previousValue?.trim()?.ifEmpty { null }
            val desired = candidate.proposedValue?.trim()?.ifEmpty { null }
            if (candidate.action == ProfileAction.SET && existing != null) {
                if (existing == desired) {
                    outcomes += ProfileProposalOutcome(candidate.id, ProfileProposalStatus.DUPLICATE, "Value is already saved.")
                } else {
                    outcomes += ProfileProposalOutcome(candidate.id, ProfileProposalStatus.CONFLICT, "Field already has a different value.")
                }
                continue
            }
            if (candidate.action != ProfileAction.SET && existing != expectedPrev) {
                outcomes += ProfileProposalOutcome(candidate.id, ProfileProposalStatus.CONFLICT, "Field changed since the candidate was captured.")
                continue
            }
            if (activePending.any { it.scope == candidate.scope && it.field == candidate.field }) {
                outcomes += ProfileProposalOutcome(candidate.id, ProfileProposalStatus.CONFLICT, "Another change for this field and scope is pending.")
                continue
            }
            if (activePending.size >= maxPending) {
                outcomes += ProfileProposalOutcome(candidate.id, ProfileProposalStatus.CONFLICT, "Pending review queue is full.")
                continue
            }
            activePending += candidate
            changed = true
            outcomes += ProfileProposalOutcome(candidate.id, ProfileProposalStatus.QUEUED)
        }

        val nextTurns = if (!processedTurnKey.isNullOrBlank() && processedTurnKey !in ledger.processedTurns) {
            changed = true
            boundSet(ledger.processedTurns + processedTurnKey, maxProcessedTurns)
        } else {
            ledger.processedTurns
        }
        if (changed) {
            authorize(stillAuthorized)
            ledgerStore.write(ledger.copy(pending = activePending, processedTurns = nextTurns), ledger.revision)
        }
        outcomes
    }

    /**
     * Confirm one pending candidate bound to [expectedRevision] and a live `stillAuthorized` check.
     * Verifies the host's live value still matches `previousValue` before calling [apply].
     * Hosts should apply idempotently by candidate ID. A host write and a ledger update
     * are separate operations, including if the process dies between them.
     * Confirming a [ProfileAction.REMOVE] records a hash-only withdrawal tombstone.
     */
    suspend fun confirm(
        candidateId: String,
        expectedRevision: String,
        currentValue: (ProfileField, String) -> String?,
        apply: suspend (ProfileCandidate) -> Unit,
        now: Long,
        stillAuthorized: () -> Boolean = { true },
    ): ProfileAuditEntry = mutex.withLock {
        require(now > 0) { "now must be positive." }
        val ledger = readAuthorized(stillAuthorized)
        if (ledger.revision != expectedRevision) {
            throw IllegalStateException("User profile review ledger changed; reload before confirming.")
        }
        val candidate = ledger.pending.firstOrNull { it.id == candidateId }
            ?: throw IllegalStateException("Profile candidate is no longer pending.")
        if (candidate.expiresAt != null && now >= candidate.expiresAt) {
            throw IllegalStateException("Profile candidate expired.")
        }
        val fp = candidate.fingerprint
        if (fp in ledger.withdrawnFingerprints || candidate.previousFingerprint in ledger.withdrawnFingerprints) {
            throw IllegalStateException("Profile value was withdrawn; cannot apply old suggestion.")
        }
        val existing = currentValue(candidate.field, candidate.scope)?.trim()?.ifEmpty { null }
        val expectedPrev = candidate.previousValue?.trim()?.ifEmpty { null }
        if (existing != expectedPrev) {
            throw IllegalStateException("Profile field changed since this candidate was captured.")
        }
        authorize(stillAuthorized)
        apply(candidate)
        val entry = ProfileAuditEntry(
            id = candidate.id,
            field = candidate.field,
            scope = candidate.scope,
            action = candidate.action,
            decision = ProfileDecision.ACCEPTED,
            fingerprint = fp,
            sourceTurnKey = candidate.source.turnKey,
            decidedAt = now,
        )
        val nextWithdrawn = if (candidate.action == ProfileAction.REMOVE) {
            ledger.withdrawnFingerprints + fp
        } else ledger.withdrawnFingerprints
        val nextPending = ledger.pending.filterNot {
            it.id == candidate.id || (candidate.action == ProfileAction.REMOVE && (it.fingerprint == fp || it.previousFingerprint == fp))
        }
        ledgerStore.write(
            ledger.copy(
                pending = nextPending,
                withdrawnFingerprints = nextWithdrawn,
                audit = (ledger.audit + entry).takeLast(maxAuditEntries),
            ),
            ledger.revision,
        )
        entry
    }

    /** Reject a pending candidate and persist only its SHA-256 fingerprint to prevent re-proposal. */
    suspend fun reject(
        candidateId: String,
        expectedRevision: String,
        now: Long,
        stillAuthorized: () -> Boolean = { true },
    ): ProfileAuditEntry = mutex.withLock {
        require(now > 0) { "now must be positive." }
        val ledger = readAuthorized(stillAuthorized)
        if (ledger.revision != expectedRevision) {
            throw IllegalStateException("User profile review ledger changed; reload before rejecting.")
        }
        val candidate = ledger.pending.firstOrNull { it.id == candidateId }
            ?: throw IllegalStateException("Profile candidate is no longer pending.")
        val fp = candidate.fingerprint
        val entry = ProfileAuditEntry(
            id = candidate.id,
            field = candidate.field,
            scope = candidate.scope,
            action = candidate.action,
            decision = ProfileDecision.REJECTED,
            fingerprint = fp,
            sourceTurnKey = candidate.source.turnKey,
            decidedAt = now,
        )
        ledgerStore.write(
            ledger.copy(
                pending = ledger.pending.filterNot { it.id == candidateId },
                rejectedFingerprints = ledger.rejectedFingerprints + fp,
                audit = (ledger.audit + entry).takeLast(maxAuditEntries),
            ),
            ledger.revision,
        )
        entry
    }

    /**
     * Record a manually deleted or revoked profile value as withdrawn (SHA-256 hash only) and
     * drop matching pending candidates so older turns cannot rebuild it automatically.
     */
    suspend fun withdraw(
        field: ProfileField,
        scope: String,
        value: String,
        now: Long,
        stillAuthorized: () -> Boolean = { true },
    ): ProfileAuditEntry = mutex.withLock {
        require(now > 0) { "now must be positive." }
        require(scope.isNotBlank() && value.isNotBlank()) { "scope and value must not be blank." }
        val ledger = readAuthorized(stillAuthorized)
        val fp = fingerprint(scope, field, value)
        val entry = ProfileAuditEntry(
            id = UUID.randomUUID().toString(),
            field = field,
            scope = scope,
            action = ProfileAction.REMOVE,
            decision = ProfileDecision.WITHDRAWN,
            fingerprint = fp,
            sourceTurnKey = null,
            decidedAt = now,
        )
        ledgerStore.write(
            ledger.copy(
                pending = ledger.pending.filterNot { it.fingerprint == fp || it.previousFingerprint == fp },
                withdrawnFingerprints = ledger.withdrawnFingerprints + fp,
                audit = (ledger.audit + entry).takeLast(maxAuditEntries),
            ),
            ledger.revision,
        )
        entry
    }

    /** Remove expired pending candidates from the ledger. Returns how many were removed. */
    suspend fun pruneExpired(now: Long, stillAuthorized: () -> Boolean = { true }): Int = mutex.withLock {
        require(now > 0) { "now must be positive." }
        val ledger = readAuthorized(stillAuthorized)
        val kept = ledger.pending.filter { it.expiresAt == null || now < it.expiresAt }
        val removed = ledger.pending.size - kept.size
        if (removed > 0) {
            ledgerStore.write(ledger.copy(pending = kept), ledger.revision)
        }
        removed
    }

    /** Delete the review ledger for this scope. */
    suspend fun clear(stillAuthorized: () -> Boolean = { true }) = mutex.withLock {
        authorize(stillAuthorized)
        ledgerStore.clear()
    }

    private suspend fun readAuthorized(stillAuthorized: () -> Boolean): UserProfileLedger {
        authorize(stillAuthorized)
        return ledgerStore.read().also { authorize(stillAuthorized) }
    }

    private fun authorize(stillAuthorized: () -> Boolean) {
        check(stillAuthorized()) { "User profile review access is no longer authorized." }
    }

    private fun boundSet(values: Set<String>, limit: Int): Set<String> =
        if (values.size <= limit) values else values.drop(values.size - limit).toCollection(LinkedHashSet())

    companion object {
        /** Normalized SHA-256 fingerprint scoped to `(scope, field, normalizedText)`. */
        fun fingerprint(scope: String, field: ProfileField, value: String): String {
            val normalized = value.trim().replace(Regex("\\s+"), " ").lowercase()
            val input = "$scope\u0000${field.name}\u0000$normalized"
            return MessageDigest.getInstance("SHA-256")
                .digest(input.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }
    }
}

private fun encodeLedger(ledger: UserProfileLedger): String = buildJsonObject {
    put("version", 1)
    put("revision", ledger.revision)
    putJsonArray("pending") {
        for (c in ledger.pending) {
            addJsonObject {
                put("id", c.id)
                put("field", c.field.name)
                put("action", c.action.name)
                put("scope", c.scope)
                put("previousValue", c.previousValue?.let(::JsonPrimitive) ?: JsonNull)
                put("proposedValue", c.proposedValue?.let(::JsonPrimitive) ?: JsonNull)
                put("expiresAt", c.expiresAt?.let(::JsonPrimitive) ?: JsonNull)
                put("reason", c.reason)
                put(
                    "source",
                    buildJsonObject {
                        put("conversationId", c.source.conversationId)
                        put("turnId", c.source.turnId)
                        put("taskId", c.source.taskId?.let(::JsonPrimitive) ?: JsonNull)
                        put("runId", c.source.runId?.let(::JsonPrimitive) ?: JsonNull)
                        put("excerpt", c.source.excerpt)
                        put("recordedAt", c.source.recordedAt)
                    },
                )
            }
        }
    }
    putJsonArray("rejectedFingerprints") { ledger.rejectedFingerprints.sorted().forEach(::add) }
    putJsonArray("withdrawnFingerprints") { ledger.withdrawnFingerprints.sorted().forEach(::add) }
    putJsonArray("processedTurns") { ledger.processedTurns.sorted().forEach(::add) }
    putJsonArray("audit") {
        for (entry in ledger.audit) {
            addJsonObject {
                put("id", entry.id)
                put("field", entry.field.name)
                put("scope", entry.scope)
                put("action", entry.action.name)
                put("decision", entry.decision.name)
                put("fingerprint", entry.fingerprint)
                put("sourceTurnKey", entry.sourceTurnKey?.let(::JsonPrimitive) ?: JsonNull)
                put("decidedAt", entry.decidedAt)
            }
        }
    }
}.toString()

private fun decodeLedger(raw: String): UserProfileLedger {
    val root = Json.parseToJsonElement(raw).jsonObject
    val version = root["version"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
    check(version == 1) { "Unsupported user profile review ledger version: $version" }
    val revision = root.reqString("revision")
    val pending = root.getValue("pending").jsonArray.map { item ->
        val obj = item.jsonObject
        val src = obj["source"]?.jsonObject ?: error("Missing candidate source.")
        ProfileCandidate(
            id = obj.reqString("id"),
            field = ProfileField.valueOf(obj.reqString("field")),
            action = ProfileAction.valueOf(obj.reqString("action")),
            scope = obj.reqString("scope"),
            previousValue = obj.optString("previousValue"),
            proposedValue = obj.optString("proposedValue"),
            expiresAt = obj["expiresAt"]?.let { if (it is JsonNull) null else it.jsonPrimitive.longOrNull },
            reason = obj.optString("reason").orEmpty(),
            source = ProfileSource(
                conversationId = src.reqString("conversationId"),
                turnId = src.reqString("turnId"),
                taskId = src.optString("taskId"),
                runId = src.optString("runId"),
                excerpt = src.reqString("excerpt"),
                recordedAt = src["recordedAt"]?.jsonPrimitive?.longOrNull ?: error("Missing recordedAt."),
            ),
        )
    }
    val rejected = root.getValue("rejectedFingerprints").jsonArray.mapTo(LinkedHashSet()) { it.jsonPrimitive.content }
    val withdrawn = root.getValue("withdrawnFingerprints").jsonArray.mapTo(LinkedHashSet()) { it.jsonPrimitive.content }
    val processed = root.getValue("processedTurns").jsonArray.mapTo(LinkedHashSet()) { it.jsonPrimitive.content }
    val audit = root.getValue("audit").jsonArray.map { item ->
        val obj = item.jsonObject
        ProfileAuditEntry(
            id = obj.reqString("id"),
            field = ProfileField.valueOf(obj.reqString("field")),
            scope = obj.reqString("scope"),
            action = ProfileAction.valueOf(obj.reqString("action")),
            decision = ProfileDecision.valueOf(obj.reqString("decision")),
            fingerprint = obj.reqString("fingerprint"),
            sourceTurnKey = obj.optString("sourceTurnKey"),
            decidedAt = obj["decidedAt"]?.jsonPrimitive?.longOrNull ?: error("Missing decidedAt."),
        )
    }
    return UserProfileLedger(
        revision = revision,
        pending = pending,
        rejectedFingerprints = rejected,
        withdrawnFingerprints = withdrawn,
        processedTurns = processed,
        audit = audit,
    )
}

private fun JsonObject.reqString(key: String): String =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        ?: error("Missing string field: $key")

private fun JsonObject.optString(key: String): String? =
    when (val value = this[key]) {
        null, JsonNull -> null
        is JsonPrimitive -> if (value.isString) value.contentOrNull else error("Expected string for $key")
        else -> error("Expected string for $key")
    }
