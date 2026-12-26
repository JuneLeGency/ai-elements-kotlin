package dev.ai.elements.harness.shell

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.agent.Capability
import dev.ai.elements.core.model.TerminalText
import dev.ai.elements.core.protocol.ToolConventions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Where commands run. [start] launches `command` through the runtime's shell;
 * the adapter owns descendant cleanup. Direct process exit cannot verify group termination.
 */
interface ShellRuntime {
    /** Shown to the model, e.g. "Alpine Linux 3.24 (aarch64) with busybox and apk". */
    val description: String

    /** Whether commands are isolated from the app and device (a sandbox); if not, they need approval by default. */
    val isolated: Boolean

    /** One-time setup before the first command (e.g. installing a root filesystem); idempotent. */
    suspend fun prepare() = Unit

    fun start(command: String): Process
}

/**
 * The device's own `/system/bin/sh` (toybox) in [workingDirectory]: no package
 * manager and the app's permissions, so commands need approval by default.
 */
class AndroidShellRuntime(private val workingDirectory: File) : ShellRuntime {
    override val description = "Android's /system/bin/sh (toybox utilities), working directory ${workingDirectory.path}"
    override val isolated = false

    override fun start(command: String): Process =
        ProcessBuilder("/system/bin/sh", "-c", command).directory(workingDirectory.apply { mkdirs() })
            // No terminal and non-interactive defaults so prompts fail fast instead of stalling.
            .apply { environment().putAll(Shell.NON_INTERACTIVE_ENV) }
            .start()
}

/**
 * Shell commands with the tools and output format of Pydantic AI Harness
 * `Shell`: `run_command` (labelled `[stdout]` / `[stderr]`, `[exit code: N]` on
 * failure, the tail kept when longer than [maxOutputChars]), and background
 * `start_command` / `check_command` / `stop_command`.
 *
 * @param approveCommands ask the user before each command; defaults to on unless the runtime is isolated.
 */
class Shell(
    private val runtime: ShellRuntime,
    val defaultTimeoutSeconds: Double = 30.0,
    val maxOutputChars: Int = 50_000,
    val approveCommands: Boolean = !runtime.isolated,
) : Capability {
    private var limits = ShellLimits(bytesPerStream = (maxOutputChars * 4L).coerceIn(1L, Int.MAX_VALUE.toLong()).toInt())
    /** Whether `send_input` is exposed and child stdin stays open for opt-in interactive commands. */
    var allowInteractiveInput: Boolean = false
        private set
    private val active = mutableSetOf<RunningCommand>()
    private val background = mutableMapOf<String, RunningCommand>()
    private val completed = linkedMapOf<String, RunningCommand>()
    private var starting = 0
    private var closed = false
    private var uncertain = false

    constructor(
        runtime: ShellRuntime,
        limits: ShellLimits,
        defaultTimeoutSeconds: Double = 30.0,
        maxOutputChars: Int = 50_000,
        approveCommands: Boolean = !runtime.isolated,
    ) : this(runtime, defaultTimeoutSeconds, maxOutputChars, approveCommands) {
        this.limits = limits
    }

    /** Create a shell with explicit limits and opt-in interactive stdin (`send_input`). */
    constructor(
        runtime: ShellRuntime,
        limits: ShellLimits,
        defaultTimeoutSeconds: Double,
        maxOutputChars: Int,
        approveCommands: Boolean,
        allowInteractiveInput: Boolean,
    ) : this(runtime, limits, defaultTimeoutSeconds, maxOutputChars, approveCommands) {
        this.allowInteractiveInput = allowInteractiveInput
    }

    override val instructions: String
        get() = buildString {
            append("You can run shell commands in ${runtime.description} with `run_command`. ")
            append("Prefer non-interactive diagnostics. Never auto-confirm destructive actions. Default CI/non-interactive env vars are set (`CI=true`, `GIT_TERMINAL_PROMPT=0`, `PAGER=cat`, `NO_COLOR=1`). ")
            append("Use `yield_seconds` on `run_command` for commands of unknown duration so slow builds promote to background instead of being killed. ")
            append("Use `start_command` for long-running processes (servers, watchers; background `&` or `nohup` processes in `run_command` exit when that command finishes), ")
            append("`check_command` (with `wait_seconds` and byte offsets) to read incremental output without busy-polling, and always `stop_command` them when done.")
            if (allowInteractiveInput) {
                append(" Only use `send_input` for benign CLI prompts (never for passwords, secrets, or bypassing destructive safety confirmations; ask the user instead).")
            }
        }

    override suspend fun tools(): List<AgentTool> = buildList {
        add(tool("run_command", "Execute a short-lived shell command and return its combined [stdout]/[stderr] (tail-truncated if long) and [exit code: N] on failure. Each call starts in a fresh shell (cd/export changes do not persist). Non-interactive defaults are set (CI=true, GIT_TERMINAL_PROMPT=0, PAGER=cat, NO_COLOR=1). Background '&' or nohup processes exit when this command finishes; pass `yield_seconds` to promote a slow command to background without killing it, or use `start_command` for servers.", mapOf(
            "command" to prop("string", "The shell command to run."),
            "timeout_seconds" to prop("number", "Maximum seconds to wait before killing (default: ${defaultTimeoutSeconds.toInt()})."),
            "yield_seconds" to prop("number", "Optional seconds to wait synchronously before promoting a still-running command to background (returns command ID instead of killing it)."),
        ), listOf("command"), approval = approveCommands) { a ->
            runOrYieldCommand(
                a.s("command")!!,
                (a["timeout_seconds"] as? JsonPrimitive)?.doubleOrNull,
                (a["yield_seconds"] as? JsonPrimitive)?.doubleOrNull,
            )
        })
        add(tool("start_command", "Start a long-running command in the background (e.g. a server or watcher). Read startup logs and errors with `check_command(command_id, wait_seconds=...)`. Servers listening on 127.0.0.1 or 0.0.0.0 are reachable from the host on 127.0.0.1:<port>.\n\nCallers MUST call `stop_command(command_id)` when done (unless the user asked to keep it running) to terminate the process tree and clean up.", mapOf(
            "command" to prop("string", "The shell command to run in the background."),
        ), listOf("command"), approval = approveCommands) { a -> startCommand(a.s("command")!!) })
        add(tool("check_command", "Check the status and output of a background command. Pass `wait_seconds` (0-30) to block until new output or exit instead of busy-polling, and pass the previous `stdout_offset`/`stderr_offset` to read only newly emitted bytes.", mapOf(
            "command_id" to prop("string", "The ID returned by start_command or a yielded run_command."),
            "wait_seconds" to prop("number", "Optional seconds (0-30) to wait for new output or exit."),
            "stdout_offset" to prop("integer", "Optional cumulative stdout byte offset from the previous check_command call."),
            "stderr_offset" to prop("integer", "Optional cumulative stderr byte offset from the previous check_command call."),
        ), listOf("command_id")) { a ->
            checkCommand(
                a.s("command_id")!!,
                (a["wait_seconds"] as? JsonPrimitive)?.doubleOrNull,
                (a["stdout_offset"] as? JsonPrimitive)?.longOrNull,
                (a["stderr_offset"] as? JsonPrimitive)?.longOrNull,
            )
        })
        add(tool("stop_command", "Stop a background command and return its final output.", mapOf(
            "command_id" to prop("string", "The ID returned by start_command."),
        ), listOf("command_id")) { a -> stopCommand(a.s("command_id")!!) })
        if (allowInteractiveInput) {
            add(tool("send_input", "Write UTF-8 text to a running background command's stdin and return newly emitted output. By default `press_enter=true` appends a single newline when missing (set `press_enter=false` for raw bytes). Do NOT use send_input for passwords, secrets, tokens, sudo, or to bypass destructive safety confirmations; escalate those to the user instead.", mapOf(
                "command_id" to prop("string", "The ID of a running background command."),
                "input" to prop("string", "UTF-8 text to write to stdin (e.g. 'y')."),
                "press_enter" to prop("boolean", "Append '\\n' when input does not already end with a newline. Default: true."),
                "close_stdin" to prop("boolean", "Close stdin after writing (EOF). Default: false."),
                "wait_seconds" to prop("number", "Seconds (0-30) to wait for new output after writing. Default: 1.5."),
            ), listOf("command_id", "input"), approval = approveCommands) { a ->
                val raw = a.s("input")!!
                val pressEnter = (a["press_enter"] as? JsonPrimitive)?.booleanOrNull ?: true
                val payload = if (pressEnter && !raw.endsWith("\n") && !raw.endsWith("\r")) "$raw\n" else raw
                sendInput(
                    a.s("command_id")!!,
                    payload,
                    (a["close_stdin"] as? JsonPrimitive)?.booleanOrNull ?: false,
                    (a["wait_seconds"] as? JsonPrimitive)?.doubleOrNull ?: 1.5,
                )
            })
        }
    }

    suspend fun runCommand(command: String, timeoutSeconds: Double? = null): String {
        val timeout = timeoutSeconds ?: defaultTimeoutSeconds
        val result = capture(command, timeout)
        if (result.reason == ShellExit.TIMED_OUT) {
            val label = "[Command timed out after ${format(timeout)}s]"
            return if (result.stdout.text.isEmpty() && result.stderr.text.isEmpty()) label
            else display(result, "", "\n$label")
        }
        val status = if (result.exitCode != null && result.exitCode != 0) "\n[exit code: ${result.exitCode}]" else ""
        return display(result, "(no output)", status)
    }

    /**
     * Run [command] synchronously up to [yieldSeconds]. If it finishes in time, returns the
     * normal `run_command` output without consuming a background record. If it is still running,
     * leaves it running in the background and returns its partial output and command ID instead of
     * killing it. When [yieldSeconds] is `null`, behaves identically to [runCommand].
     */
    suspend fun runOrYieldCommand(
        command: String,
        timeoutSeconds: Double? = null,
        yieldSeconds: Double? = null,
    ): String {
        if (yieldSeconds == null) return runCommand(command, timeoutSeconds)
        require(yieldSeconds.isFinite() && yieldSeconds > 0.0) { "yield_seconds must be a positive finite number." }
        if (timeoutSeconds != null) {
            require(timeoutSeconds.isFinite() && timeoutSeconds > 0.0) { "timeout_seconds must be a positive finite number." }
            if (yieldSeconds >= timeoutSeconds) return runCommand(command, timeoutSeconds)
        }
        val id = UUID.randomUUID().toString().replace("-", "").take(12)
        val running = launch(command, id)
        val finished = withTimeoutOrNull((yieldSeconds * 1000).toLong().coerceAtLeast(1)) {
            running.done.await()
            true
        } ?: false
        if (finished) {
            synchronized(this) { completed.remove(id) }
            val result = running.snapshot()
            val status = if (result.exitCode != null && result.exitCode != 0) "\n[exit code: ${result.exitCode}]" else ""
            return display(result, "(no output)", status)
        }
        val partial = running.snapshot()
        val status = "\n[status: running]\n[Command still running after ${format(yieldSeconds)}s; promoted to background]\nID: $id\n" +
            cursorLine(partial) +
            "\nUse check_command(command_id=\"$id\", wait_seconds=10, stdout_offset=${partial.stdout.totalBytes}, stderr_offset=${partial.stderr.totalBytes}) " +
            "to wait for new output or stop_command(command_id=\"$id\") to stop it."
        return display(partial, "(no output yet)", status)
    }

    /** Host entry point. Like [runCommand], this does not run the agent's approval policy. */
    suspend fun capture(command: String, timeoutSeconds: Double? = null): ShellResult {
        val timeout = timeoutSeconds ?: defaultTimeoutSeconds
        require(timeout.isFinite() && timeout > 0) { "timeout_seconds must be a positive finite number." }
        val running = launch(command, null)
        try {
            if (withTimeoutOrNull((timeout * 1000).toLong().coerceAtLeast(1)) { running.done.await() } == null) {
                running.stop(ShellExit.TIMED_OUT)
                running.done.await()
            }
            return running.snapshot()
        } finally {
            running.stop(ShellExit.STOPPED)
            if (!running.done.isCompleted) withContext(NonCancellable) { running.done.await() }
        }
    }

    suspend fun startCommand(command: String): String {
        val id = UUID.randomUUID().toString().replace("-", "").take(12)
        launch(command, id)
        return "Started background command: '$command'\nID: $id"
    }

    private suspend fun launch(command: String, id: String?): RunningCommand {
        synchronized(this) {
            check(!closed && !uncertain) { "Shell closed or cleanup unconfirmed" }
            check(starting + active.size < limits.maxProcesses) {
                "Shell process limit reached (${limits.maxProcesses}). Call `stop_command` on an unused background command first."
            }
            starting++
        }
        var registered: RunningCommand? = null
        try {
            runtime.prepare()
            return withContext(Dispatchers.IO) {
                synchronized(this@Shell) { check(!closed && !uncertain) }
                val process = runtime.start(command)
                // Own every returned Process, even if cancellation or close won during start().
                val running = try {
                    RunningCommand(process, limits.bytesPerStream, allowInteractiveInput = allowInteractiveInput) { finish(it, id) }
                } catch (error: Throwable) {
                    synchronized(this@Shell) { uncertain = true }
                    bestEffortCleanup { if (process.isAlive) process.destroyTree() }
                    throw error
                }
                synchronized(this@Shell) {
                    active.add(running)
                    if (!closed && id != null) background[id] = running
                    starting--
                    registered = running
                }
                try {
                    running.start()
                } catch (error: Throwable) {
                    synchronized(this@Shell) {
                        active.remove(running)
                        uncertain = true
                    }
                    running.stop(ShellExit.UNCONFIRMED)
                    running.done.complete(Unit)
                    throw error
                }
                ensureActive()
                synchronized(this@Shell) { check(!closed) }
                running
            }
        } catch (error: Throwable) {
            synchronized(this) {
                if (registered == null) starting--
                if (id != null) {
                    background.remove(id)
                    completed.remove(id)
                }
            }
            registered?.let {
                it.stop(ShellExit.STOPPED)
                withContext(NonCancellable) { it.done.await() }
            }
            throw error
        }
    }

    @Synchronized
    private fun finish(running: RunningCommand, id: String?) {
        active.remove(running)
        if (running.unconfirmed) uncertain = true
        if (id != null && background.remove(id) === running) {
            completed[id] = running
            if (completed.size > limits.retainedBackground) completed.remove(completed.keys.first())
        }
    }

    @Synchronized
    private fun find(id: String) = background[id] ?: completed[id]

    fun inspectCommand(id: String): ShellResult? = find(id)?.snapshot()

    /** Cancelling a waiter leaves the independently started background command running. */
    suspend fun awaitCommand(id: String): ShellResult? {
        val running = find(id) ?: return null
        running.done.await()
        return running.snapshot()
    }

    fun checkCommand(id: String): String {
        val result = inspectCommand(id) ?: return "[Error: unknown command ID '$id']"
        val status = when (result.reason) {
            ShellExit.RUNNING -> "running"
            ShellExit.UNCONFIRMED -> "unconfirmed"
            else -> "finished"
        }
        return display(result, "(no output yet)", "\n[status: $status]" + exitLabel(result))
    }

    /**
     * Poll a background command with optional long-polling ([waitSeconds] in `0..30`) and
     * incremental byte cursors ([stdoutOffset], [stderrOffset]). Always appends `[next_offset ...]`
     * and warns when a running command has produced no output for [IDLE_HINT_SECONDS] seconds.
     */
    suspend fun checkCommand(
        id: String,
        waitSeconds: Double?,
        stdoutOffset: Long?,
        stderrOffset: Long?,
    ): String {
        if (waitSeconds != null) {
            require(waitSeconds.isFinite() && waitSeconds in 0.0..MAX_WAIT_SECONDS) {
                "wait_seconds must be between 0 and ${MAX_WAIT_SECONDS.toInt()}."
            }
        }
        if (stdoutOffset != null) require(stdoutOffset >= 0L) { "stdout_offset must be non-negative." }
        if (stderrOffset != null) require(stderrOffset >= 0L) { "stderr_offset must be non-negative." }
        val running = find(id) ?: return "[Error: unknown command ID '$id']"
        if (waitSeconds != null && waitSeconds > 0.0 && running.snapshot().reason == ShellExit.RUNNING) {
            val baseOut = stdoutOffset ?: running.stdoutTotal()
            val baseErr = stderrOffset ?: running.stderrTotal()
            running.awaitActivity(baseOut, baseErr, (waitSeconds * 1000).toLong().coerceAtLeast(1))
        }
        val result = running.snapshotSince(stdoutOffset, stderrOffset)
        val status = when (result.reason) {
            ShellExit.RUNNING -> "running"
            ShellExit.UNCONFIRMED -> "unconfirmed"
            else -> "finished"
        }
        val idleHint = if (result.reason == ShellExit.RUNNING && result.idleMillis >= IDLE_HINT_SECONDS * 1000L) {
            val guidance = if (allowInteractiveInput) {
                "Use send_input only for benign prompts, or stop_command to abort."
            } else {
                "Use non-interactive flags/env vars or stop_command to abort."
            }
            "\n[no new output for ${result.idleMillis / 1000L}s; command may be waiting for input or stalled. $guidance]"
        } else ""
        val empty = if (stdoutOffset != null || stderrOffset != null) "(no new output)" else "(no output yet)"
        return display(result, empty, "\n[status: $status]" + exitLabel(result) + "\n" + cursorLine(result) + idleHint)
    }

    /**
     * Send UTF-8 bytes to a running background command's stdin when [allowInteractiveInput] is
     * enabled. Input is never echoed back into the returned output.
     */
    suspend fun sendInput(
        commandId: String,
        input: String,
        closeStdin: Boolean = false,
        waitSeconds: Double? = 1.5,
    ): String {
        check(allowInteractiveInput) { "Interactive stdin is disabled on this Shell." }
        if (waitSeconds != null) {
            require(waitSeconds.isFinite() && waitSeconds in 0.0..MAX_WAIT_SECONDS) {
                "wait_seconds must be between 0 and ${MAX_WAIT_SECONDS.toInt()}."
            }
        }
        val running = find(commandId) ?: return "[Error: unknown command ID '$commandId']"
        val beforeOut = running.stdoutTotal()
        val beforeErr = running.stderrTotal()
        val written = try {
            running.writeInput(input, closeStdin)
        } catch (e: IllegalStateException) {
            return "[Error: ${e.message}]"
        }
        if (waitSeconds != null && waitSeconds > 0.0) {
            running.awaitActivity(beforeOut, beforeErr, (waitSeconds * 1000).toLong().coerceAtLeast(1))
        }
        val result = running.snapshotSince(beforeOut, beforeErr)
        val status = when (result.reason) {
            ShellExit.RUNNING -> "running"
            ShellExit.UNCONFIRMED -> "unconfirmed"
            else -> "finished"
        }
        val closedNote = if (closeStdin) ", stdin closed" else ""
        return display(
            result,
            "(no new output)",
            "\n[sent $written bytes$closedNote]\n[status: $status]" + exitLabel(result) + "\n" + cursorLine(result),
        )
    }

    private fun cursorLine(result: ShellResult) =
        "[next_offset stdout=${result.stdout.totalBytes} stderr=${result.stderr.totalBytes}]"

    suspend fun stopCommand(id: String): String {
        val running = synchronized(this) { background.remove(id) ?: completed.remove(id) }
            ?: return "[Error: unknown command ID '$id']"
        running.stop(ShellExit.STOPPED)
        running.done.await()
        val result = running.snapshot()
        val status = if (result.reason == ShellExit.UNCONFIRMED) "" else "\n[stopped]"
        return display(result, "(no output)", status + exitLabel(result))
    }

    /** Terminal, idempotent. Requests stop, including foreground commands. Does not attest group cleanup. */
    @Synchronized
    fun close() {
        closed = true
        background.clear()
        completed.clear()
        active.forEach { it.stop(ShellExit.STOPPED) }
    }

    private fun exitLabel(result: ShellResult) = result.exitCode?.let { "\n[exit code: $it]" }.orEmpty()

    private fun display(result: ShellResult, empty: String, status: String): String {
        val output = listOfNotNull(
            result.stdout.text.takeIf { it.isNotEmpty() }?.let { "[stdout]\n${screen(it)}" },
            result.stderr.text.takeIf { it.isNotEmpty() }?.let { "[stderr]\n${screen(it)}" },
        ).joinToString("\n").ifEmpty { empty }
        val cut = if (result.stdout.truncated || result.stderr.truncated) "[... output truncated]\n" else ""
        val warning = when {
            result.reason == ShellExit.UNCONFIRMED -> "\n[cleanup or output unconfirmed]"
            result.reason == ShellExit.STOPPED && !result.streamsDrained -> "\n[output incomplete]"
            else -> ""
        }
        return truncateTail(cut + output + status + warning, maxOutputChars)
    }

    private fun tool(name: String, description: String, properties: Map<String, JsonObject>, required: List<String>, approval: Boolean = false, run: suspend (JsonObject) -> String) = object : AgentTool {
        override val name = name
        override val description = description
        override val parameters = buildJsonObject {
            put("type", "object")
            put("properties", JsonObject(properties))
            put("required", JsonArray(required.map(::JsonPrimitive)))
        }
        override val requiresApproval = approval
        override fun titleFor(arguments: JsonObject) = arguments.s("command")?.lineSequence()?.first()?.take(60) ?: arguments.s("command_id")
        override fun categoryFor(arguments: JsonObject) = ToolConventions.categoryOf(name, arguments)
        override suspend fun execute(arguments: JsonObject) = run(arguments)
    }

    companion object {
        internal const val MAX_WAIT_SECONDS = 30.0
        internal const val IDLE_HINT_SECONDS = 20L

        /**
         * Standard environment variables that prevent interactive prompts, pagers, and ANSI
         * escapes across common CLI tools (`git`, `apt`, `pip`, `npm`, and test runners).
         */
        val NON_INTERACTIVE_ENV: Map<String, String> = linkedMapOf(
            "TERM" to "dumb",
            "NO_COLOR" to "1",
            "CI" to "true",
            "PAGER" to "cat",
            "GIT_PAGER" to "cat",
            "GIT_TERMINAL_PROMPT" to "0",
            "DEBIAN_FRONTEND" to "noninteractive",
            "PIP_NO_INPUT" to "1",
            "NPM_CONFIG_YES" to "true",
        )

        /**
         * Output as a terminal would show it ([TerminalText.plain]): progress bars redrawn with `\r`
         * collapse to their last state and escape codes go, so the model reads text, not control codes.
         */
        fun screen(output: String): String = TerminalText.plain(output)

        /** Keep the end of [text] (errors land there), marking what was cut, within [maxChars] (Harness `truncate_tail`). */
        fun truncateTail(text: String, maxChars: Int): String {
            if (text.length <= maxChars) return text
            fun marker(n: Int) = "[... output truncated, showing last $n chars]\n"
            var tail = (maxChars - marker(maxChars).length).coerceAtLeast(0)
            if (tail + 1 + marker(tail + 1).length <= maxChars) tail += 1
            if (tail > 0 && text[text.length - tail].isLowSurrogate()) tail--
            return (marker(tail) + text.takeLast(tail)).take(maxChars.coerceAtLeast(0))
        }

        private fun format(seconds: Double) = if (seconds == Math.floor(seconds)) "${seconds.toInt()}.0" else seconds.toString()
        private fun prop(type: String, description: String) = buildJsonObject { put("type", type); put("description", description) }
        private fun JsonObject.s(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

        /**
         * Stop pipe holders across the entire process tree. The JDK returns only a snapshot
         * (Process.descendants), so the waiter must still verify exit and both reader completions.
         * Android's Process API lacks ProcessHandle, so it snapshots `/proc` descendants recursively,
         * sends SIGTERM first (allowing `proot --kill-on-exit` and servers to release sockets),
         * and falls back to SIGKILL for any surviving descendants verified by start time.
         */
        internal fun Process.destroyTree() {
            bestEffortCleanup {
                val descendants = try {
                    Process::class.java.getMethod("descendants")
                } catch (_: NoSuchMethodException) {
                    null
                }
                if (descendants != null) {
                    val toHandle = Process::class.java.getMethod("toHandle")
                    val handleClass = Class.forName("java.lang.ProcessHandle")
                    val destroy = handleClass.getMethod("destroy")
                    val destroyForcibly = handleClass.getMethod("destroyForcibly")
                    val isHandleAlive = handleClass.getMethod("isAlive")
                    val selfHandle = toHandle.invoke(this)
                    val handles = (descendants.invoke(this) as java.util.stream.Stream<*>).use { stream ->
                        stream.collect(java.util.stream.Collectors.toList())
                    }
                    // Phase 1: send SIGTERM via ProcessHandle so stdout/stderr stay open while traps flush
                    // (Process.destroy() on OpenJDK closes pipes eagerly and triggers SIGPIPE / exit 141).
                    handles.forEach { child -> bestEffortCleanup { destroy.invoke(child) } }
                    if (isAlive) bestEffortCleanup { destroy.invoke(selfHandle) }
                    val deadline = System.nanoTime() + 350_000_000L
                    while (System.nanoTime() < deadline) {
                        if (!isAlive && handles.none { runCatching { isHandleAlive.invoke(it) as Boolean }.getOrDefault(false) }) {
                            return@bestEffortCleanup
                        }
                        waitFor(25, TimeUnit.MILLISECONDS)
                    }
                    handles.forEach { child ->
                        if (runCatching { isHandleAlive.invoke(child) as Boolean }.getOrDefault(false)) {
                            bestEffortCleanup { destroyForcibly.invoke(child) }
                        }
                    }
                    if (isAlive) destroyForcibly()
                } else {
                    val pid = javaClass.getDeclaredField("pid").apply { isAccessible = true }.getInt(this)
                    terminateAndroidProcessTree(this, pid)
                }
            }
            if (isAlive) destroyForcibly()
        }
    }
}
