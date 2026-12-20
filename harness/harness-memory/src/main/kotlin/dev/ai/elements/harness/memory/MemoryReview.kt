package dev.ai.elements.harness.memory

import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.harness.HistoryScope
import dev.ai.elements.harness.HistoryTurn
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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

/** Operation proposed by a memory consolidation candidate. */
enum class MemoryAction { ADD, UPDATE, REMOVE }

/**
 * Traceable origin of a proposed memory change.
 * Textual excerpts are redacted in [toString] so logs never expose conversation content.
 */
data class MemorySource(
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
        "MemorySource(conversationId=$conversationId, turnId=$turnId, taskId=$taskId, runId=$runId, excerpt=[redacted], recordedAt=$recordedAt)"

    companion object {
        const val MAX_EXCERPT_CHARS = 512
    }
}

/**
 * A proposed memory change awaiting explicit user confirmation.
 *
 * Set [baseVersion] to the snapshot version read when the candidate was created, or
 * [MemoryReview.ABSENT_VERSION] when the file did not exist yet, to detect concurrent edits
 * before applying the change. Leave it `null` to skip the file-version check.
 * Text fields are redacted in [toString].
 */
data class MemoryCandidate(
    val id: String,
    val file: String,
    val action: MemoryAction,
    val previousText: String? = null,
    val proposedText: String? = null,
    val source: MemorySource,
    val baseVersion: String? = null,
    val expiresAt: Long? = null,
    val reason: String = "",
) {
    val normalizedFile: String = Memory.normalize(file)

    init {
        require(id.isNotBlank() && id.length <= MAX_ID_CHARS) { "Candidate ID must be 1..$MAX_ID_CHARS characters." }
        require(reason.length <= MAX_REASON_CHARS) { "Candidate reason must be at most $MAX_REASON_CHARS characters." }
        require(expiresAt == null || expiresAt > 0) { "expiresAt must be positive when set." }
        require(baseVersion == null || baseVersion.isNotBlank()) { "baseVersion must not be blank when set." }
        when (action) {
            MemoryAction.ADD -> {
                require(previousText == null) { "ADD candidates must not set previousText." }
                require(!proposedText.isNullOrBlank() && proposedText.length <= MemoryReview.MAX_TEXT_CHARS) {
                    "ADD candidates require proposedText of 1..${MemoryReview.MAX_TEXT_CHARS} characters."
                }
            }
            MemoryAction.UPDATE -> {
                require(!previousText.isNullOrBlank() && previousText.length <= MemoryReview.MAX_TEXT_CHARS) {
                    "UPDATE candidates require previousText of 1..${MemoryReview.MAX_TEXT_CHARS} characters."
                }
                require(!proposedText.isNullOrBlank() && proposedText.length <= MemoryReview.MAX_TEXT_CHARS) {
                    "UPDATE candidates require proposedText of 1..${MemoryReview.MAX_TEXT_CHARS} characters."
                }
                require(previousText != proposedText) { "UPDATE candidates must change the text." }
            }
            MemoryAction.REMOVE -> {
                require(!previousText.isNullOrBlank() && previousText.length <= MemoryReview.MAX_TEXT_CHARS) {
                    "REMOVE candidates require previousText of 1..${MemoryReview.MAX_TEXT_CHARS} characters."
                }
                require(proposedText == null) { "REMOVE candidates must not set proposedText." }
            }
        }
    }

    internal val previousFingerprint: String?
        get() = previousText?.let { MemoryReview.fingerprint(normalizedFile, it) }

    /** Normalized SHA-256 fingerprint representing the target fact of this candidate. */
    val fingerprint: String
        get() = MemoryReview.fingerprint(
            normalizedFile,
            when (action) {
                MemoryAction.ADD, MemoryAction.UPDATE -> requireNotNull(proposedText)
                MemoryAction.REMOVE -> requireNotNull(previousText)
            },
        )

    override fun toString(): String =
        "MemoryCandidate(id=$id, file=$normalizedFile, action=$action, previousText=[redacted], proposedText=[redacted], source=$source, baseVersion=$baseVersion, expiresAt=$expiresAt, reason=[redacted])"

    companion object {
        const val MAX_ID_CHARS = 128
        const val MAX_REASON_CHARS = 240
    }
}

/** Result of evaluating a candidate against the current notebook and review ledger. */
enum class ProposalStatus {
    QUEUED,
    DUPLICATE,
    EXPIRED,
    CONFLICT,
    SUPPRESSED_REJECTED,
    SUPPRESSED_FORGOTTEN,
}

data class ProposalOutcome(
    val candidateId: String,
    val status: ProposalStatus,
    val detail: String = "",
)

/** Outcome recorded in the review audit trail. */
enum class MemoryDecision { ACCEPTED, REJECTED, FORGOTTEN }

/**
 * Audit record for a confirmed, rejected, or forgotten memory item.
 * Holds only metadata and a SHA-256 [fingerprint]; never stores deleted plaintext.
 */
data class MemoryAuditEntry(
    val id: String,
    val file: String,
    val action: MemoryAction,
    val decision: MemoryDecision,
    val fingerprint: String,
    val resultingVersion: String? = null,
    val sourceTurnKey: String? = null,
    val decidedAt: Long,
)

/**
 * Durable review state for a single memory scope.
 * Rejected and forgotten facts are persisted only as SHA-256 hashes so deleted content
 * is not retained in plaintext while still blocking automatic resurrection.
 */
data class MemoryLedger(
    val revision: String = "",
    val pending: List<MemoryCandidate> = emptyList(),
    val rejectedFingerprints: Set<String> = emptySet(),
    val forgottenFingerprints: Set<String> = emptySet(),
    val processedTurns: Set<String> = emptySet(),
    val audit: List<MemoryAuditEntry> = emptyList(),
)

/**
 * Persistence seam for a single scope's [MemoryLedger], using compare-and-swap on
 * [MemoryLedger.revision]. Corrupt storage must throw rather than returning an empty ledger,
 * so forgotten tombstones cannot be silently lost.
 */
interface MemoryLedgerStore {
    suspend fun read(): MemoryLedger
    suspend fun write(ledger: MemoryLedger, expectedRevision: String): String
    suspend fun clear()
}

/**
 * File-backed atomic [MemoryLedgerStore] using temp file + rename and striped mutex locks.
 * Pair with [FileMemoryStore] in the same directory for recoverable candidate confirmation.
 * On reopen, an interrupted confirmation checks the actual note version under the note lock.
 * A third version raises [MemoryConflictException] without overwriting either file.
 * The host must serialize access across processes.
 */
class FileMemoryLedgerStore(private val file: File) : MemoryLedgerStore {
    private val path = file.canonicalPath
    private val lock = locks[path.hashCode().and(Int.MAX_VALUE) % locks.size]

    // Serialize a note mutation and its review decision across all in-process reviewers.
    // This must be separate from the IO mutex acquired inside read() and write().
    internal val reviewGate = synchronized(gates) {
        gates.entries.removeAll { it.value.get() == null }
        gates[path]?.get() ?: Mutex().also { gates[path] = WeakReference(it) }
    }

    override suspend fun read(): MemoryLedger = lock.withLock {
        io { readUnlocked() }
    }

    override suspend fun write(ledger: MemoryLedger, expectedRevision: String): String = lock.withLock {
        io {
            val current = readUnlocked()
            if (current.revision != expectedRevision) {
                throw MemoryConflictException("Memory review ledger changed; reload before retrying.")
            }
            val nextRevision = UUID.randomUUID().toString()
            val stored = ledger.copy(revision = nextRevision)
            replaceLedger(encodeLedger(stored))
            nextRevision
        }
    }

    private fun replaceLedger(text: String) {
        val parent = requireNotNull(file.absoluteFile.parentFile)
        if (!parent.exists()) check(parent.mkdirs()) { "Could not create ledger directory." }
        val tmp = File(parent, ".${file.name}.tmp")
        try {
            FileOutputStream(tmp).use { output ->
                output.write(text.toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
    }

    internal fun pairedWith(notes: FileMemoryStore) = notes.sharesDirectory(requireNotNull(file.absoluteFile.parentFile))

    internal suspend fun commit(
        notes: FileMemoryStore, ledger: MemoryLedger, candidate: MemoryCandidate, content: String?,
        before: String?, now: Long, limit: Int, verify: () -> Unit,
    ): MemoryAuditEntry = lock.withLock {
        check(pairedWith(notes))
        require(candidate.normalizedFile != file.name) { "Ledger and note must be distinct files." }
        val current = withContext(Dispatchers.IO) { readUnlocked() }
        if (current.revision != ledger.revision) throw MemoryConflictException("Review state changed.")
        val change = NoteCommit(candidate.id, before, content?.let(FileMemoryStore::version), now, limit)
        val accepted = change.accepted(ledger)
        val context = currentCoroutineContext()
        notes.change(candidate.normalizedFile, content, before, prepare = {
            verify()
            context.ensureActive()
            replaceLedger(encodeLedger(ledger, change))
            verify()
            context.ensureActive()
        }, finish = {
            replaceLedger(encodeLedger(accepted))
        })
        accepted.audit.last()
    }

    override suspend fun clear() = lock.withLock {
        io {
            if (file.exists()) check(file.delete()) { "Could not delete memory review ledger." }
            Unit
        }
    }

    private suspend fun readUnlocked(): MemoryLedger {
        if (Files.notExists(file.toPath())) return MemoryLedger()
        val text = file.readText()
        if (text.isBlank()) throw IllegalStateException("Memory review ledger is empty or corrupt.")
        val root = Json.parseToJsonElement(text).jsonObject
        if (root["version"]?.jsonPrimitive?.content == "1") {
            require("commit" !in root)
            return decodeLedger(root)
        }
        // A prepared ledger is deliberately unreadable by older versions. Never replay
        // an action on recovery. Only the two exact observed states can be reconciled.
        require(root["version"]?.jsonPrimitive?.content == "2") { "Unsupported memory review ledger version." }
        val ledger = decodeLedger(root)
        val change = NoteCommit.decode(root.getValue("commit").jsonObject)
        val candidate = ledger.pending.single { it.id == change.id }
        val notes = FileMemoryStore(requireNotNull(file.absoluteFile.parentFile))
        return notes.inspect(candidate.normalizedFile) { version ->
            val resolved = when (version) {
                change.after -> change.accepted(ledger)
                change.before -> ledger.copy(revision = UUID.randomUUID().toString())
                else -> throw MemoryConflictException("Note changed during recovery. Review the note and ledger together.")
            }
            replaceLedger(encodeLedger(resolved))
            resolved
        }
    }

    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

    companion object {
        const val FILENAME = ".memory-review.json"
        private val locks = Array(64) { Mutex() }
        private val gates = mutableMapOf<String, WeakReference<Mutex>>()

        /**
         * Open the review ledger belonging to the exact same scope as [FileMemoryStore.scoped].
         * Stored as a dotfile so [FileMemoryStore.list] never treats it as a memory note.
         */
        fun scoped(
            root: File,
            userId: String,
            projectId: String? = null,
            conversationId: String? = null,
            taskId: String? = null,
        ): FileMemoryLedgerStore {
            var directory = root.notebookDirectory("user", userId)
            if (projectId != null) directory = directory.notebookDirectory("project", projectId)
            if (conversationId != null) directory = directory.notebookDirectory("conversation", conversationId)
            if (taskId != null) directory = directory.notebookDirectory("task", taskId)
            return FileMemoryLedgerStore(File(directory, FILENAME))
        }
    }
}

/**
 * Coordinates reviewable memory consolidation candidates for a single [MemoryStore].
 *
 * - Candidates are never applied automatically: each requires an explicit [confirm] call.
 * - Rejected and forgotten items are stored as SHA-256 tombstones so old turns cannot
 *   re-propose or resurrect them.
 * - [scan] accepts only completed turns in the exact [HistoryScope] and records processed
 *   turn keys atomically with queued candidates so restarts do not re-bill the extractor.
 * - Every mutation checks `stillAuthorized()` and validates revisions with CAS semantics.
 */
class MemoryReview(
    private val store: MemoryStore,
    private val ledgerStore: MemoryLedgerStore,
    private val maxMemorySize: Int = 65_536,
    private val maxPending: Int = 100,
    private val maxAuditEntries: Int = 200,
    private val maxProcessedTurns: Int = 2_000,
) {
    init {
        require(maxMemorySize > 0 && maxPending > 0 && maxAuditEntries > 0 && maxProcessedTurns > 0)
    }

    private val mutex = (ledgerStore as? FileMemoryLedgerStore)?.reviewGate ?: Mutex()

    /** Read the current review ledger (pending candidates, tombstones, processed turns, audit). */
    suspend fun state(): MemoryLedger = ledgerStore.read()

    /**
     * Evaluate and optionally queue a single candidate.
     * Does not modify [store]. Throws [IllegalStateException] if [stillAuthorized] returns false.
     */
    suspend fun propose(
        candidate: MemoryCandidate,
        now: Long,
        stillAuthorized: () -> Boolean = { true },
    ): ProposalOutcome = mutex.withLock {
        authorize(stillAuthorized)
        val ledger = ledgerStore.read()
        val (outcome, nextLedger) = evaluateAndQueue(ledger, candidate, now)
        if (outcome.status == ProposalStatus.QUEUED) {
            authorize(stillAuthorized)
            ledgerStore.write(nextLedger, ledger.revision)
        }
        outcome
    }

    /**
     * Run [extract] on completed, not-yet-processed turns belonging to [scope].
     * Commits each turn's queued candidates and processed turn key atomically so an
     * interruption mid-batch will not re-run or re-bill already processed turns.
     */
    suspend fun scan(
        scope: HistoryScope,
        turns: List<HistoryTurn>,
        now: Long,
        stillAuthorized: () -> Boolean,
        extract: suspend (HistoryTurn) -> List<MemoryCandidate>,
    ): List<ProposalOutcome> = mutex.withLock {
        authorize(stillAuthorized)
        val outcomes = mutableListOf<ProposalOutcome>()
        var ledger = ledgerStore.read()
        val seenInBatch = mutableSetOf<String>()
        for (turn in turns) {
            authorize(stillAuthorized)
            if (scope.accountId != turn.scope.accountId ||
                scope.conversationId != turn.scope.conversationId ||
                scope.taskId != turn.scope.taskId
            ) continue
            if (turn.user.hasIncompleteWork() || turn.assistant.hasIncompleteWork()) continue
            val turnKey = turn.memoryTurnKey()
            if (!seenInBatch.add(turnKey) || turnKey in ledger.processedTurns) continue

            val extracted = extract(turn)
            authorize(stillAuthorized)

            var updated = ledger
            for (candidate in extracted) {
                val (outcome, after) = evaluateAndQueue(updated, candidate, now)
                outcomes += outcome
                updated = after
            }
            val nextProcessed = boundSet(updated.processedTurns + turnKey, maxProcessedTurns)
            updated = updated.copy(processedTurns = nextProcessed)
            val newRevision = ledgerStore.write(updated, ledger.revision)
            ledger = updated.copy(revision = newRevision)
        }
        outcomes
    }

    /**
     * Atomically record [turnKey] before invoking an external or billed extractor.
     * Returns `false` if the turn was already claimed. A committed claim survives
     * crashes and cancellation so an unknown remote billing outcome is never retried.
     */
    suspend fun claimTurn(
        turnKey: String,
        stillAuthorized: () -> Boolean = { true },
    ): Boolean = mutex.withLock {
        require(turnKey.isNotBlank() && turnKey.length <= MAX_TURN_KEY_CHARS) {
            "turnKey must be 1..$MAX_TURN_KEY_CHARS characters."
        }
        authorize(stillAuthorized)
        val ledger = ledgerStore.read()
        if (turnKey in ledger.processedTurns) return@withLock false
        val nextProcessed = boundSet(ledger.processedTurns + turnKey, maxProcessedTurns)
        authorize(stillAuthorized)
        ledgerStore.write(ledger.copy(processedTurns = nextProcessed), ledger.revision)
        true
    }

    /**
     * Evaluate and queue candidates from an already-claimed turn in one atomic ledger write.
     * Does not modify [store].
     */
    suspend fun recordCandidates(
        candidates: List<MemoryCandidate>,
        now: Long,
        stillAuthorized: () -> Boolean = { true },
    ): List<ProposalOutcome> = mutex.withLock {
        require(now > 0) { "now must be positive." }
        authorize(stillAuthorized)
        if (candidates.isEmpty()) return@withLock emptyList()
        val ledger = ledgerStore.read()
        val outcomes = mutableListOf<ProposalOutcome>()
        var updated = ledger
        var changed = false
        for (candidate in candidates) {
            val (outcome, after) = evaluateAndQueue(updated, candidate, now)
            outcomes += outcome
            if (outcome.status == ProposalStatus.QUEUED) changed = true
            updated = after
        }
        if (changed) {
            authorize(stillAuthorized)
            ledgerStore.write(updated, ledger.revision)
        }
        outcomes
    }

    /**
     * Confirm one pending candidate and apply it to [store] with compare-and-swap protection.
     * Re-checks [stillAuthorized] before reading and before mutating [store].
     * For [MemoryAction.REMOVE], records the removed passage's fingerprint as forgotten.
     */
    suspend fun confirm(
        candidateId: String,
        expectedRevision: String,
        now: Long,
        stillAuthorized: () -> Boolean,
    ): MemoryAuditEntry = mutex.withLock {
        require(now > 0) { "now must be positive." }
        authorize(stillAuthorized)
        val ledger = ledgerStore.read()
        if (ledger.revision != expectedRevision) {
            throw MemoryConflictException("Memory review ledger changed; review the latest candidates.")
        }
        val candidate = ledger.pending.firstOrNull { it.id == candidateId }
            ?: throw MemoryConflictException("Candidate is no longer pending.")
        if (candidate.expiresAt != null && now >= candidate.expiresAt) {
            throw MemoryConflictException("Candidate has expired.")
        }
        val fp = candidate.fingerprint
        if (fp in ledger.forgottenFingerprints || candidate.previousFingerprint in ledger.forgottenFingerprints) {
            throw MemoryConflictException("This fact was forgotten and cannot be restored from a candidate.")
        }
        if (candidate.action != MemoryAction.REMOVE && fp in ledger.rejectedFingerprints) {
            throw MemoryConflictException("This candidate was previously rejected.")
        }

        val existing = store.read(candidate.normalizedFile, maxMemorySize)
        if (existing?.truncated == true) {
            throw IllegalStateException("${candidate.normalizedFile} exceeds maxMemorySize; edit it externally first.")
        }
        checkBaseVersion(candidate, existing)

        val currentContent = existing?.content
        val content: String? = when (candidate.action) {
            MemoryAction.ADD -> {
                val text = requireNotNull(candidate.proposedText).trimEnd()
                if (currentContent != null && containsNormalized(currentContent, text)) {
                    throw MemoryConflictException("This passage is already present in ${candidate.normalizedFile}.")
                }
                val next = if (!currentContent.isNullOrBlank()) "${currentContent.trimEnd()}\n$text\n" else "$text\n"
                if (next.length > maxMemorySize) {
                    throw IllegalArgumentException("${candidate.normalizedFile} would exceed maxMemorySize ($maxMemorySize characters).")
                }
                next
            }
            MemoryAction.UPDATE -> {
                val previous = requireNotNull(candidate.previousText)
                val proposed = requireNotNull(candidate.proposedText)
                if (currentContent == null) {
                    throw MemoryConflictException("${candidate.normalizedFile} no longer exists.")
                }
                val count = occurrences(currentContent, previous)
                if (count != 1) {
                    throw MemoryConflictException("Target passage must occur exactly once in ${candidate.normalizedFile} (found $count).")
                }
                val next = currentContent.replaceFirst(previous, proposed)
                if (next.length > maxMemorySize) {
                    throw IllegalArgumentException("${candidate.normalizedFile} would exceed maxMemorySize ($maxMemorySize characters).")
                }
                next
            }
            MemoryAction.REMOVE -> {
                val previous = requireNotNull(candidate.previousText)
                if (currentContent == null) {
                    throw MemoryConflictException("${candidate.normalizedFile} no longer exists.")
                }
                val count = occurrences(currentContent, previous)
                if (count != 1) {
                    throw MemoryConflictException("Target passage must occur exactly once in ${candidate.normalizedFile} (found $count).")
                }
                val next = removePassage(currentContent, previous)
                next.takeUnless { it.isBlank() && candidate.normalizedFile != Memory.MAIN }
            }
        }

        if (store is FileMemoryStore && ledgerStore is FileMemoryLedgerStore && ledgerStore.pairedWith(store)) {
            return@withLock ledgerStore.commit(store, ledger, candidate, content, existing?.version, now, maxAuditEntries) {
                check(stillAuthorized()) { "Memory access revoked before commit." }
            }
        }
        // Custom stores own their transaction protocol and version representation.
        authorize(stillAuthorized)
        val result = if (content == null) {
            store.delete(candidate.normalizedFile, requireNotNull(existing).version)
            null
        } else store.write(candidate.normalizedFile, content, existing?.version)
        val updated = acceptedLedger(ledger, candidate, result, now, maxAuditEntries)
        ledgerStore.write(updated, ledger.revision)
        updated.audit.last()
    }

    /**
     * Reject a pending candidate and persist its SHA-256 fingerprint so future scans
     * will not re-propose the same fact for this file.
     */
    suspend fun reject(
        candidateId: String,
        expectedRevision: String,
        now: Long,
        stillAuthorized: () -> Boolean = { true },
    ): MemoryAuditEntry = mutex.withLock {
        require(now > 0) { "now must be positive." }
        authorize(stillAuthorized)
        val ledger = ledgerStore.read()
        if (ledger.revision != expectedRevision) {
            throw MemoryConflictException("Memory review ledger changed; review the latest candidates.")
        }
        val candidate = ledger.pending.firstOrNull { it.id == candidateId }
            ?: throw MemoryConflictException("Candidate is no longer pending.")
        val fp = candidate.fingerprint
        val entry = MemoryAuditEntry(
            id = candidate.id,
            file = candidate.normalizedFile,
            action = candidate.action,
            decision = MemoryDecision.REJECTED,
            fingerprint = fp,
            resultingVersion = null,
            sourceTurnKey = candidate.source.turnKey,
            decidedAt = now,
        )
        val nextLedger = ledger.copy(
            pending = ledger.pending.filterNot { it.id == candidateId },
            rejectedFingerprints = ledger.rejectedFingerprints + fp,
            audit = boundList(ledger.audit + entry, maxAuditEntries),
        )
        ledgerStore.write(nextLedger, ledger.revision)
        entry
    }

    /**
     * Record a manually deleted or revoked passage as forgotten (SHA-256 hash only) and
     * drop any matching pending candidates so old turns cannot resurrect it.
     */
    suspend fun forget(
        file: String,
        passage: String,
        now: Long,
        stillAuthorized: () -> Boolean = { true },
    ): MemoryAuditEntry = mutex.withLock {
        require(now > 0) { "now must be positive." }
        require(passage.isNotBlank()) { "Passage to forget must not be blank." }
        authorize(stillAuthorized)
        val normalized = Memory.normalize(file)
        val fp = fingerprint(normalized, passage)
        val ledger = ledgerStore.read()
        val entry = MemoryAuditEntry(
            id = UUID.randomUUID().toString(),
            file = normalized,
            action = MemoryAction.REMOVE,
            decision = MemoryDecision.FORGOTTEN,
            fingerprint = fp,
            resultingVersion = null,
            sourceTurnKey = null,
            decidedAt = now,
        )
        val nextLedger = ledger.copy(
            pending = ledger.pending.filterNot { it.fingerprint == fp || it.previousFingerprint == fp },
            forgottenFingerprints = ledger.forgottenFingerprints + fp,
            audit = boundList(ledger.audit + entry, maxAuditEntries),
        )
        ledgerStore.write(nextLedger, ledger.revision)
        entry
    }

    /** Remove expired pending candidates from the ledger. Returns how many were removed. */
    suspend fun pruneExpired(now: Long): Int = mutex.withLock {
        require(now > 0) { "now must be positive." }
        val ledger = ledgerStore.read()
        val kept = ledger.pending.filter { it.expiresAt == null || now < it.expiresAt }
        val removed = ledger.pending.size - kept.size
        if (removed > 0) {
            ledgerStore.write(ledger.copy(pending = kept), ledger.revision)
        }
        removed
    }

    /** Delete the review ledger for this scope (e.g. during task cleanup). */
    suspend fun clear() = mutex.withLock {
        ledgerStore.clear()
    }

    private suspend fun evaluateAndQueue(
        ledger: MemoryLedger,
        candidate: MemoryCandidate,
        now: Long,
    ): Pair<ProposalOutcome, MemoryLedger> {
        if (candidate.expiresAt != null && now >= candidate.expiresAt) {
            return ProposalOutcome(candidate.id, ProposalStatus.EXPIRED, "expired") to ledger
        }
        val fp = candidate.fingerprint
        if (fp in ledger.forgottenFingerprints || candidate.previousFingerprint in ledger.forgottenFingerprints) {
            return ProposalOutcome(candidate.id, ProposalStatus.SUPPRESSED_FORGOTTEN, "forgotten") to ledger
        }
        if (fp in ledger.rejectedFingerprints && candidate.action != MemoryAction.REMOVE) {
            return ProposalOutcome(candidate.id, ProposalStatus.SUPPRESSED_REJECTED, "rejected") to ledger
        }
        if (ledger.pending.any { it.id == candidate.id || (it.fingerprint == fp && it.action == candidate.action) }) {
            return ProposalOutcome(candidate.id, ProposalStatus.DUPLICATE, "pending") to ledger
        }
        if (candidate.action != MemoryAction.ADD) {
            val conflictPending = ledger.pending.any {
                it.normalizedFile == candidate.normalizedFile &&
                    it.previousText == candidate.previousText &&
                    (it.action != candidate.action || it.proposedText != candidate.proposedText)
            }
            if (conflictPending) {
                return ProposalOutcome(candidate.id, ProposalStatus.CONFLICT, "pending_conflict") to ledger
            }
        }

        val existing = store.read(candidate.normalizedFile, maxMemorySize)
        if (existing?.truncated == true) {
            return ProposalOutcome(candidate.id, ProposalStatus.CONFLICT, "truncated") to ledger
        }
        if (!matchesBaseVersion(candidate.baseVersion, existing)) {
            return ProposalOutcome(candidate.id, ProposalStatus.CONFLICT, "file_changed") to ledger
        }
        val content = existing?.content
        when (candidate.action) {
            MemoryAction.ADD -> {
                val text = requireNotNull(candidate.proposedText)
                if (content != null && containsNormalized(content, text)) {
                    return ProposalOutcome(candidate.id, ProposalStatus.DUPLICATE, "already_present") to ledger
                }
            }
            MemoryAction.UPDATE, MemoryAction.REMOVE -> {
                val previous = requireNotNull(candidate.previousText)
                if (content == null || occurrences(content, previous) != 1) {
                    return ProposalOutcome(candidate.id, ProposalStatus.CONFLICT, "target_mismatch") to ledger
                }
            }
        }
        if (ledger.pending.size >= maxPending) {
            return ProposalOutcome(candidate.id, ProposalStatus.CONFLICT, "pending_full") to ledger
        }
        val queued = ledger.copy(pending = ledger.pending + candidate)
        return ProposalOutcome(candidate.id, ProposalStatus.QUEUED) to queued
    }

    private suspend fun authorize(stillAuthorized: () -> Boolean) {
        currentCoroutineContext().ensureActive()
        check(stillAuthorized()) { "Memory review is not authorized." }
    }

    private fun checkBaseVersion(candidate: MemoryCandidate, existing: MemoryFile?) {
        if (!matchesBaseVersion(candidate.baseVersion, existing)) {
            throw MemoryConflictException("${candidate.normalizedFile} changed since this candidate was created.")
        }
    }

    private fun matchesBaseVersion(baseVersion: String?, existing: MemoryFile?): Boolean = when (baseVersion) {
        null -> true
        ABSENT_VERSION -> existing == null
        else -> existing?.version == baseVersion
    }

    companion object {
        const val MAX_TEXT_CHARS = 4_000
        const val MAX_TURN_KEY_CHARS = 512

        /** Sentinel for [MemoryCandidate.baseVersion] requiring the target file not to exist yet. */
        const val ABSENT_VERSION = "__absent__"

        /**
         * Stable SHA-256 fingerprint of a normalized `(file, text)` pair.
         * Case, leading/trailing spaces, and repeated whitespace are normalized before hashing.
         */
        fun fingerprint(file: String, text: String): String {
            val normalizedFile = Memory.normalize(file)
            val normalizedText = normalizeText(text)
            val input = "$normalizedFile\n$normalizedText"
            return MessageDigest.getInstance("SHA-256")
                .digest(input.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }

        private fun normalizeText(text: String): String =
            text.trim().replace(Regex("\\s+"), " ").lowercase()

        private fun containsNormalized(content: String, passage: String): Boolean {
            val target = normalizeText(passage)
            if (target.isEmpty()) return false
            if ('\n' in passage.trim()) return normalizeText(content).contains(target)
            return content.lineSequence().any { line ->
                val normalized = normalizeText(line)
                normalized == target ||
                    normalizeText(line.trimStart().removePrefix("- ").removePrefix("* ")) == target
            }
        }

        private fun occurrences(content: String, passage: String): Int =
            if (passage.isEmpty()) 0 else Regex(Regex.escape(passage)).findAll(content).count()

        private fun removePassage(content: String, passage: String): String {
            val replaced = content.replaceFirst(passage, "")
            val cleaned = replaced.lines()
                .dropWhile { it.isBlank() }
                .dropLastWhile { it.isBlank() }
                .joinToString("\n")
            return if (cleaned.isEmpty()) "" else "$cleaned\n"
        }

        private fun <T> boundList(items: List<T>, limit: Int): List<T> =
            if (items.size <= limit) items else items.takeLast(limit)

        private fun boundSet(items: Set<String>, limit: Int): Set<String> =
            if (items.size <= limit) items else items.drop(items.size - limit).toSet()
    }
}

internal fun HistoryTurn.memoryTurnKey(): String = listOfNotNull(
    scope.conversationId,
    scope.taskId,
    assistant.id,
).joinToString(":") { it.replace("%", "%25").replace(":", "%3A") }

internal fun Message.hasIncompleteWork(): Boolean = parts.any { part ->
    part.isStreaming || part is ToolPart && (
        part.preliminary ||
            part.state == ToolState.INPUT_STREAMING ||
            part.state == ToolState.INPUT_AVAILABLE ||
            part.state == ToolState.APPROVAL_REQUESTED ||
            part.subagent?.hasIncompleteWork() == true
        )
}

// --- JSON encoding / decoding without adding the serialization compiler plugin ---

private data class NoteCommit(
    val id: String, val before: String?, val after: String?, val now: Long, val limit: Int,
) {
    init {
        require(before != after && id.isNotBlank() && now > 0 && limit > 0)
        require(listOfNotNull(before, after).all { it.matches(Regex("[a-f0-9]{16}")) })
    }

    fun accepted(ledger: MemoryLedger): MemoryLedger {
        val candidate = ledger.pending.single { it.id == id }
        require(before != null || candidate.action == MemoryAction.ADD)
        require(after != null || candidate.action == MemoryAction.REMOVE && candidate.normalizedFile != Memory.MAIN)
        return acceptedLedger(ledger, candidate, after, now, limit).copy(revision = UUID.randomUUID().toString())
    }

    fun encode() = buildJsonObject {
        put("id", id)
        put("before", before?.let(::JsonPrimitive) ?: JsonNull)
        put("after", after?.let(::JsonPrimitive) ?: JsonNull)
        put("now", now)
        put("limit", limit)
    }

    companion object {
        fun decode(obj: JsonObject) = NoteCommit(
            obj.getValue("id").jsonPrimitive.content,
            obj.getValue("before").jsonPrimitive.contentOrNull,
            obj.getValue("after").jsonPrimitive.contentOrNull,
            obj.getValue("now").jsonPrimitive.content.toLong(),
            obj.getValue("limit").jsonPrimitive.content.toInt(),
        )
    }
}

private fun acceptedLedger(
    ledger: MemoryLedger, candidate: MemoryCandidate, result: String?, now: Long, limit: Int,
): MemoryLedger {
    val fp = candidate.fingerprint
    val entry = MemoryAuditEntry(
        id = candidate.id, file = candidate.normalizedFile, action = candidate.action,
        decision = MemoryDecision.ACCEPTED, fingerprint = fp, resultingVersion = result,
        sourceTurnKey = candidate.source.turnKey, decidedAt = now,
    )
    val removing = candidate.action == MemoryAction.REMOVE
    return ledger.copy(
        pending = ledger.pending.filterNot {
            it.id == candidate.id || (removing && (it.fingerprint == fp || it.previousFingerprint == fp))
        },
        forgottenFingerprints = if (removing) ledger.forgottenFingerprints + fp else ledger.forgottenFingerprints,
        audit = (ledger.audit + entry).takeLast(limit),
    )
}

private fun encodeLedger(ledger: MemoryLedger, change: NoteCommit? = null): String = buildJsonObject {
    put("version", if (change == null) 1 else 2)
    if (change != null) put("commit", change.encode())
    put("revision", ledger.revision)
    putJsonArray("pending") {
        ledger.pending.forEach { c ->
            addJsonObject {
                put("id", c.id)
                put("file", c.normalizedFile)
                put("action", c.action.name)
                if (c.previousText != null) put("previousText", c.previousText) else put("previousText", JsonNull)
                if (c.proposedText != null) put("proposedText", c.proposedText) else put("proposedText", JsonNull)
                put("source", buildJsonObject {
                    put("conversationId", c.source.conversationId)
                    put("turnId", c.source.turnId)
                    if (c.source.taskId != null) put("taskId", c.source.taskId) else put("taskId", JsonNull)
                    if (c.source.runId != null) put("runId", c.source.runId) else put("runId", JsonNull)
                    put("excerpt", c.source.excerpt)
                    put("recordedAt", c.source.recordedAt)
                })
                if (c.baseVersion != null) put("baseVersion", c.baseVersion) else put("baseVersion", JsonNull)
                if (c.expiresAt != null) put("expiresAt", c.expiresAt) else put("expiresAt", JsonNull)
                put("reason", c.reason)
            }
        }
    }
    putJsonArray("rejectedFingerprints") { ledger.rejectedFingerprints.forEach(::add) }
    putJsonArray("forgottenFingerprints") { ledger.forgottenFingerprints.forEach(::add) }
    putJsonArray("processedTurns") { ledger.processedTurns.forEach(::add) }
    putJsonArray("audit") {
        ledger.audit.forEach { a ->
            addJsonObject {
                put("id", a.id)
                put("file", a.file)
                put("action", a.action.name)
                put("decision", a.decision.name)
                put("fingerprint", a.fingerprint)
                if (a.resultingVersion != null) put("resultingVersion", a.resultingVersion) else put("resultingVersion", JsonNull)
                if (a.sourceTurnKey != null) put("sourceTurnKey", a.sourceTurnKey) else put("sourceTurnKey", JsonNull)
                put("decidedAt", a.decidedAt)
            }
        }
    }
}.toString()

private fun decodeLedger(root: JsonObject): MemoryLedger {
    val revision = root["revision"]?.jsonPrimitive?.contentOrNull ?: error("Missing ledger revision.")
    val pending = root.getValue("pending").jsonArray.map { element ->
        val obj = element.jsonObject
        val src = obj.getValue("source").jsonObject
        MemoryCandidate(
            id = obj.getValue("id").jsonPrimitive.content,
            file = obj.getValue("file").jsonPrimitive.content,
            action = MemoryAction.valueOf(obj.getValue("action").jsonPrimitive.content),
            previousText = obj.optStr("previousText"),
            proposedText = obj.optStr("proposedText"),
            source = MemorySource(
                conversationId = src.getValue("conversationId").jsonPrimitive.content,
                turnId = src.getValue("turnId").jsonPrimitive.content,
                taskId = src.optStr("taskId"),
                runId = src.optStr("runId"),
                excerpt = src.getValue("excerpt").jsonPrimitive.content,
                recordedAt = src.getValue("recordedAt").jsonPrimitive.longOrNull ?: error("Invalid recordedAt."),
            ),
            baseVersion = obj.optStr("baseVersion"),
            expiresAt = obj.optLong("expiresAt"),
            reason = obj.optStr("reason").orEmpty(),
        )
    }
    val rejected = root.getValue("rejectedFingerprints").jsonArray.mapTo(linkedSetOf()) { it.jsonPrimitive.content }
    val forgotten = root.getValue("forgottenFingerprints").jsonArray.mapTo(linkedSetOf()) { it.jsonPrimitive.content }
    val processed = root.getValue("processedTurns").jsonArray.mapTo(linkedSetOf()) { it.jsonPrimitive.content }
    val audit = root.getValue("audit").jsonArray.map { element ->
        val obj = element.jsonObject
        MemoryAuditEntry(
            id = obj.getValue("id").jsonPrimitive.content,
            file = obj.getValue("file").jsonPrimitive.content,
            action = MemoryAction.valueOf(obj.getValue("action").jsonPrimitive.content),
            decision = MemoryDecision.valueOf(obj.getValue("decision").jsonPrimitive.content),
            fingerprint = obj.getValue("fingerprint").jsonPrimitive.content,
            resultingVersion = obj.optStr("resultingVersion"),
            sourceTurnKey = obj.optStr("sourceTurnKey"),
            decidedAt = obj.getValue("decidedAt").jsonPrimitive.longOrNull ?: error("Invalid decidedAt."),
        )
    }
    return MemoryLedger(
        revision = revision,
        pending = pending,
        rejectedFingerprints = rejected,
        forgottenFingerprints = forgotten,
        processedTurns = processed,
        audit = audit,
    )
}

private fun JsonObject.optStr(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonObject.optLong(key: String): Long? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
