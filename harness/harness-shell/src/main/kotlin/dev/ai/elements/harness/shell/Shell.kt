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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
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
            // No terminal: programs print plain text (as in the sandbox and agent shells generally).
            .apply { environment()["TERM"] = "dumb" }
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

    override val instructions: String
        get() = "You can run shell commands in ${runtime.description} with `run_command`. " +
            "Use `start_command` for long-running processes (servers, watchers; background `&` or `nohup` processes in `run_command` exit when that command finishes), " +
            "`check_command` to read their output, and always `stop_command` them when done."

    override suspend fun tools(): List<AgentTool> = listOf(
        tool("run_command", "Execute a short-lived shell command and return its combined [stdout]/[stderr] (tail-truncated if long) and [exit code: N] on failure. Each call starts in a fresh shell (cd/export changes do not persist). Background '&' or nohup processes exit when this command finishes; use `start_command` for servers.", mapOf(
            "command" to prop("string", "The shell command to run."),
            "timeout_seconds" to prop("number", "Maximum seconds to wait (default: ${defaultTimeoutSeconds.toInt()})."),
        ), listOf("command"), approval = approveCommands) { a -> runCommand(a.s("command")!!, (a["timeout_seconds"] as? JsonPrimitive)?.doubleOrNull) },
        tool("start_command", "Start a long-running command in the background (e.g. a server or watcher). Read startup logs and errors with `check_command(command_id)` (wait briefly if still starting). Servers listening on 127.0.0.1 or 0.0.0.0 are reachable from the host on 127.0.0.1:<port>.\n\nCallers MUST call `stop_command(command_id)` when done (unless the user asked to keep it running) to terminate the process tree and clean up.", mapOf(
            "command" to prop("string", "The shell command to run in the background."),
        ), listOf("command"), approval = approveCommands) { a -> startCommand(a.s("command")!!) },
        tool("check_command", "Check the status and recent output of a background command.", mapOf(
            "command_id" to prop("string", "The ID returned by start_command."),
        ), listOf("command_id")) { a -> checkCommand(a.s("command_id")!!) },
        tool("stop_command", "Stop a background command and return its final output.", mapOf(
            "command_id" to prop("string", "The ID returned by start_command."),
        ), listOf("command_id")) { a -> stopCommand(a.s("command_id")!!) },
    )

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
                    RunningCommand(process, limits.bytesPerStream) { finish(it, id) }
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
                    val stop = Class.forName("java.lang.ProcessHandle").getMethod("destroyForcibly")
                    (descendants.invoke(this) as java.util.stream.Stream<*>).use { children ->
                        children.forEach { child -> bestEffortCleanup { stop.invoke(child) } }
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
