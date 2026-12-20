package dev.ai.elements.harness.sandbox

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

class AlpineSandboxExtractTest {
    @get:Rule val temp = TemporaryFolder()

    private sealed interface TarItem {
        val name: String

        data class RegularFile(override val name: String, val content: ByteArray, val executable: Boolean = false) : TarItem
        data class HardLink(override val name: String, val linkTarget: String) : TarItem
        data class Symlink(override val name: String, val linkTarget: String) : TarItem
    }

    private fun tarGz(vararg items: TarItem): ByteArray {
        val bytes = ByteArrayOutputStream()
        GzipCompressorOutputStream(bytes).use { gz ->
            TarArchiveOutputStream(gz).use { tar ->
                tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                for (item in items) {
                    when (item) {
                        is TarItem.RegularFile -> {
                            val entry = TarArchiveEntry(item.name).apply {
                                size = item.content.size.toLong()
                                mode = if (item.executable) 0b111_101_101 else 0b110_100_100
                            }
                            tar.putArchiveEntry(entry)
                            tar.write(item.content)
                            tar.closeArchiveEntry()
                        }
                        is TarItem.HardLink -> {
                            val entry = TarArchiveEntry(item.name, TarArchiveEntry.LF_LINK).apply {
                                linkName = item.linkTarget
                            }
                            tar.putArchiveEntry(entry)
                            tar.closeArchiveEntry()
                        }
                        is TarItem.Symlink -> {
                            val entry = TarArchiveEntry(item.name, TarArchiveEntry.LF_SYMLINK).apply {
                                linkName = item.linkTarget
                            }
                            tar.putArchiveEntry(entry)
                            tar.closeArchiveEntry()
                        }
                    }
                }
            }
        }
        return bytes.toByteArray()
    }

    private fun extractJvm(archive: ByteArray, rootfs: File) {
        AlpineSandbox.extract(
            ByteArrayInputStream(archive),
            rootfs,
            symlink = { linkTarget, linkPath -> Files.createSymbolicLink(linkPath.toPath(), Path.of(linkTarget)) },
            chmod = { path, mode -> if (mode and 0b001_000_000 != 0) path.setExecutable(true) },
        )
    }

    @Test fun extractsValidHardLinkAndPreservesExecutableBit() {
        val rootfs = temp.newFolder("rootfs")
        val archive = tarGz(
            TarItem.RegularFile("bin/busybox", "#!/bin/sh\necho ok\n".toByteArray(), executable = true),
            TarItem.HardLink("bin/sh", "bin/busybox"),
        )
        extractJvm(archive, rootfs)
        val sh = File(rootfs, "bin/sh")
        assertEquals("#!/bin/sh\necho ok\n", sh.readText())
        assertTrue(sh.canExecute())
    }

    @Test fun rejectsHardLinkEscapingRootfsByRelativeOrAbsolutePath() {
        val secret = temp.newFile("secret.txt").apply { writeText("top-secret") }
        val rootfs = temp.newFolder("rootfs")
        assertThrows(IllegalStateException::class.java) {
            extractJvm(tarGz(TarItem.HardLink("leak.txt", "../secret.txt")), rootfs)
        }
        assertThrows(IllegalStateException::class.java) {
            extractJvm(tarGz(TarItem.HardLink("leak2.txt", secret.absolutePath)), rootfs)
        }
    }

    @Test fun rejectsHardLinkWhenLaterSymlinkRedirectsSourceOutsideRootfs() {
        val secret = temp.newFile("secret.txt").apply { writeText("top-secret") }
        val rootfs = temp.newFolder("rootfs")
        val archive = tarGz(
            TarItem.HardLink("leak.txt", "bin/target"),
            TarItem.Symlink("bin/target", secret.absolutePath),
        )
        assertThrows(IllegalStateException::class.java) {
            extractJvm(archive, rootfs)
        }
    }

    @Test fun rejectsHardLinkWhenLaterSymlinkReplacesDestinationPath() {
        val outside = temp.newFile("outside.txt").apply { writeText("untouched") }
        val rootfs = temp.newFolder("rootfs")
        val archive = tarGz(
            TarItem.RegularFile("bin/data", "overwritten".toByteArray()),
            TarItem.HardLink("bin/dest", "bin/data"),
            TarItem.Symlink("bin/dest", outside.absolutePath),
        )
        assertThrows(IllegalStateException::class.java) {
            extractJvm(archive, rootfs)
        }
        assertEquals("untouched", outside.readText())
    }

    @Test fun rejectsHardLinkTargetingRootfsDirectoryItself() {
        val rootfs = temp.newFolder("rootfs")
        val archive = tarGz(
            TarItem.RegularFile("bin/data", "x".toByteArray()),
            TarItem.HardLink(".", "bin/data"),
        )
        assertThrows(IllegalStateException::class.java) {
            extractJvm(archive, rootfs)
        }
    }
}
