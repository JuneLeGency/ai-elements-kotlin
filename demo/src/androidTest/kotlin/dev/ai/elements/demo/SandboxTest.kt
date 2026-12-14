package dev.ai.elements.demo

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.harness.sandbox.AlpineSandbox
import dev.ai.elements.harness.sandbox.RootfsImage
import dev.ai.elements.harness.shell.Shell
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The Linux sandbox inside the real app process (targetSdk 36, W^X): PRoot from the native
 * library directory runs an Alpine root filesystem downloaded on first use.
 */
@RunWith(AndroidJUnit4::class)
class SandboxTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun alpineSandbox_runsCommands_andSharesTheWorkspace() = runBlocking<Unit> {
        val abi = android.os.Build.SUPPORTED_ABIS.first()
        org.junit.Assume.assumeTrue(abi == "arm64-v8a" || abi == "x86_64")
        val workspace = File(context.cacheDir, "sandbox-test-workspace").apply { deleteRecursively(); mkdirs() }
        val home = kotlin.io.path.createTempDirectory(context.cacheDir.toPath(), "sandbox-test-rootfs-").toFile()
        try {
            // CI downloads on the runner to avoid relying on the guest's public DNS.
            // Only the fetch location changes. The adapter still validates the pinned digest.
            val pinned = requireNotNull(RootfsImage.forDevice())
            val base = InstrumentationRegistry.getArguments().getString("alpineImageBase")
            val image = if (base == null) pinned else pinned.copy(url = "$base/${pinned.url.substringAfterLast('/')}")
            val sandbox = AlpineSandbox(context, workspace, image = image, home = home)
            val shell = Shell(sandbox, defaultTimeoutSeconds = 120.0)

            val uname = shell.runCommand("uname -m && cat /etc/alpine-release && apk --version")
            val architecture = if (abi == "arm64-v8a") "aarch64" else "x86_64"
            assertTrue(uname, uname.contains(architecture) && uname.contains("3.24.4") && uname.contains("apk-tools"))
            assertEquals(AlpineSandbox.State.Ready, sandbox.state.value)

            // Files written in the sandbox are the app's workspace files, and vice versa.
            shell.runCommand("echo from-linux > /workspace/hello.txt")
            assertEquals("from-linux\n", File(workspace, "hello.txt").readText())
            File(workspace, "data.csv").writeText("a,b\n1,2\n")
            assertEquals("[stdout]\n2\n", shell.runCommand("wc -l < data.csv | tr -d ' '"))

            val failed = shell.runCommand("ls /nonexistent")
            assertTrue(failed, failed.contains("[exit code: 1]"))
        } finally {
            home.deleteRecursively()
        }
    }
}
