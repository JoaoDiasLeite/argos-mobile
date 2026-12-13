package dev.argos.spike

import android.content.Context
import android.system.Os
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

private const val ROOTFS_URL =
    "https://dl-cdn.alpinelinux.org/alpine/v3.24/releases/aarch64/alpine-minirootfs-3.24.4-aarch64.tar.gz"
private const val ROOTFS_SHA256 = "4b14c18f7e90a063b61462ea1462a5732c154bf6adad594974fe6487cd98a8de"


/** Downloads the pinned Alpine rootfs, checks its hash and unpacks it. */
class BaseSystem(ctx: Context, private val out: (String) -> Unit) {
    private val rootfs = File(ctx.filesDir, "rootfs")
    val tarball = File(ctx.cacheDir, "alpine-minirootfs.tar.gz")

    fun download(): Boolean {
        if (!tarball.exists()) {
            out("    GET $ROOTFS_URL")
            val conn = URL(ROOTFS_URL).openConnection() as HttpURLConnection
            conn.connectTimeout = 30_000
            conn.readTimeout = 30_000
            try {
                if (conn.responseCode != 200) {
                    out("    HTTP ${conn.responseCode}")
                    return false
                }
                val part = File(tarball.path + ".part")
                conn.inputStream.use { input -> FileOutputStream(part).use { input.copyTo(it) } }
                if (!part.renameTo(tarball)) return false
            } finally {
                conn.disconnect()
            }
        }
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(tarball).use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        out("    ${tarball.length()} bytes, sha256 $actual")
        if (actual != ROOTFS_SHA256) {
            out("    expected $ROOTFS_SHA256")
            tarball.delete()
            return false
        }
        return true
    }

    fun extract(): Boolean {
        if (File(rootfs, "bin/busybox").exists()) {
            out("    already extracted")
            return true
        }
        rootfs.mkdirs()
        var files = 0
        var links = 0
        TarArchiveInputStream(GZIPInputStream(BufferedInputStream(FileInputStream(tarball)))).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                val name = entry.name.removePrefix("./").trimEnd('/')
                if (name.isEmpty()) continue
                if (name.startsWith("/") || name.split('/').any { it == ".." }) {
                    throw IOException("unsafe path in archive: ${entry.name}")
                }
                val dest = File(rootfs, name)
                when {
                    entry.isDirectory -> {
                        dest.mkdirs()
                        // Keep directories writable by us, whatever the archive says.
                        Os.chmod(dest.path, (entry.mode and 0xFFF) or 0x1C0)
                    }
                    entry.isSymbolicLink -> {
                        dest.parentFile?.mkdirs()
                        Os.symlink(entry.linkName, dest.path)
                        links++
                    }
                    entry.isLink -> {
                        // Hard link: app storage does not allow them, so copy.
                        val source = File(rootfs, entry.linkName.removePrefix("./"))
                        dest.parentFile?.mkdirs()
                        source.copyTo(dest, overwrite = true)
                        Os.chmod(dest.path, entry.mode and 0xFFF)
                        files++
                    }
                    entry.isFile -> {
                        dest.parentFile?.mkdirs()
                        FileOutputStream(dest).use { tar.copyTo(it) }
                        Os.chmod(dest.path, entry.mode and 0xFFF)
                        files++
                    }
                    else -> out("    skipped ${entry.name} (not a file, folder or link)")
                }
            }
        }
        // The guest has no resolver configuration of its own.
        File(rootfs, "etc/resolv.conf").writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
        out("    $files files, $links symlinks")
        return File(rootfs, "bin/busybox").exists()
    }
}
