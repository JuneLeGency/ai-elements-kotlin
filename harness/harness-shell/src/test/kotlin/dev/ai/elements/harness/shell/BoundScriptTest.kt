package dev.ai.elements.harness.shell

import java.io.File
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Host prototype for trusted scripts. No model command, platform dependencies or new wire contract. */
class BoundScriptTest {
    @get:Rule val root = TemporaryFolder()
    private val starts = AtomicInteger()
    private enum class Need { SEPARATE_UID, NO_NETWORK, READ_ONLY_ROOT }
    private class Unsupported(val missing: Set<Need>) : IllegalStateException()

    // The ordinary JVM adapter cannot attest to any of these properties, including group disposal.
    private suspend fun evaluate(script: InputStream, data: InputStream, needs: Set<Need>): ShellResult =
        script.use { source -> data.use { projection ->
            val verified = emptySet<Need>()
            val missing = needs - verified
            if (missing.isNotEmpty()) throw Unsupported(missing)
            val directory = root.newFolder()
            val trusted = object : ShellRuntime {
                override val description = "Fixed host invocation"
                override val isolated = false
                override fun start(command: String): Process {
                    val file = File(directory, "script")
                    file.outputStream().use { source.copyTo(it) }
                    val input = File(directory, "projection")
                    input.outputStream().use { projection.copyTo(it) }
                    starts.incrementAndGet()
                    return ProcessBuilder(listOf("/bin/sh", file.path))
                        .directory(directory).redirectInput(input).apply { environment().clear() }.start()
                }
            }
            val instance = Shell(trusted)
            try {
                instance.capture("bound")
            } finally {
                instance.close()
                // Never reuse paths, even if cleanup fails. A redirected fd is not a read-only filesystem.
                check(directory.deleteRecursively())
            }
        } }

    @Test fun unverifiedRequirementPreventsStartup() = runBlocking<Unit> {
        for (need in Need.entries) {
            val failure = runCatching { evaluate("exit 1".byteInputStream(), "".byteInputStream(), setOf(need)) }.exceptionOrNull()
            assertEquals(setOf(need), (failure as Unsupported).missing)
        }
        assertEquals(0, starts.get())
        assertTrue(root.root.list()!!.isEmpty())
    }

    @Test fun projectionsAreDataAndWorkspacesAreOneShot() = runBlocking<Unit> {
        val values = listOf("A ' ; echo x", "B $()")
        val results = values.map { value ->
            async { evaluate("cat".byteInputStream(), value.byteInputStream(), emptySet()) }
        }
        assertEquals(values, results.map { it.await().requireCompleteOutput() })
        assertEquals(2, starts.get())
        assertTrue(root.root.list()!!.isEmpty())
    }
}
