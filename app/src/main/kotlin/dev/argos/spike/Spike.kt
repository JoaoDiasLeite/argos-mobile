package dev.argos.spike

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlin.concurrent.thread

private const val ROOTFS_URL =
    "https://dl-cdn.alpinelinux.org/alpine/v3.24/releases/aarch64/alpine-minirootfs-3.24.4-aarch64.tar.gz"
private const val ROOTFS_SHA256 = "4b14c18f7e90a063b61462ea1462a5732c154bf6adad594974fe6487cd98a8de"

/**
 * Spike 1 of the Android port plan: can an app that targets the current SDK run
 * Linux binaries it downloaded, through proot, with no root and no developer options?
 *
 * Each step logs what it ran, the output and PASS or FAIL. Nothing here is meant to
 * survive into the app except the proot invocation, which is the thing under test.
 */
class Spike(private val ctx: Context, private val out: (String) -> Unit) {
    private val nativeDir = File(ctx.applicationInfo.nativeLibraryDir)
    private val proot = File(nativeDir, "libproot.so")
    private val loader = File(nativeDir, "libproot-loader.so")
    private val rootfs = File(ctx.filesDir, "rootfs")
    private val prootTmp = File(ctx.cacheDir, "proot-tmp")
    private val tarball = File(ctx.cacheDir, "alpine-minirootfs.tar.gz")
    private val results = mutableListOf<Pair<String, Boolean>>()
    private var noSeccomp = false

    private class Result(val code: Int, val output: String)

    fun run(reset: Boolean) {
        deviceInfo()
        if (reset) {
            out("\nRemoving the old rootfs")
            // Through the shell, not File.deleteRecursively: the rootfs is full of
            // symlinks and must be removed without following them.
            exec(listOf("/system/bin/rm", "-rf", rootfs.path, prootTmp.path, tarball.path))
        }
        prootTmp.mkdirs()

        val ok = step("1. proot starts from the app's native library folder") {
            exec(listOf(proot.path, "--version")).code == 0
        } && step("2. rootfs downloaded and its SHA-256 matches") {
            download()
        } && step("3. rootfs extracted to app storage") {
            extract()
        } && step("4. a downloaded binary runs inside proot") {
            runsInGuest()
        }
        if (!ok) {
            out("\nA basic step failed, so the remaining steps were skipped.")
            summary()
            return
        }

        step("5. the guest looks like Alpine Linux") {
            guest("cat /etc/alpine-release && ls -l /bin/sh && id").code == 0
        }
        directExecControl()
        step("6. apk installs Node and git from the network") {
            guest("apk update && apk add nodejs git", timeoutSec = 900).code == 0
        }
        step("7. Node runs and reports linux arm64") {
            val r = guest("""node -e 'console.log(process.platform, process.arch, process.version)'""")
            r.code == 0 && r.output.contains("linux arm64")
        }
        step("8. git runs") {
            guest("git --version").code == 0
        }
        step("9. Node reaches the network over HTTPS (DNS and TLS)") {
            guest(
                """node -e 'fetch("https://registry.npmjs.org/-/ping").then(r => { console.log("status", r.status); process.exit(r.ok ? 0 : 1) }).catch(e => { console.error(e); process.exit(1) })'""",
                timeoutSec = 60,
            ).code == 0
        }
        step("10. Node starts child processes") {
            val r = guest(
                """node -e 'console.log(require("child_process").execSync("echo from-shell && git --version").toString())'""",
            )
            r.code == 0 && r.output.contains("from-shell")
        }
        summary()
    }

    private fun deviceInfo() {
        out("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
        out("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), patch ${Build.VERSION.SECURITY_PATCH}")
        out("Build: ${Build.DISPLAY}")
        out("App targetSdk: ${ctx.applicationInfo.targetSdkVersion}")
        out("ABIs: ${Build.SUPPORTED_ABIS.joinToString()}")
        out("Page size: ${Os.sysconf(OsConstants._SC_PAGESIZE)}")
        out("Native library folder: $nativeDir")
        for (f in listOf(proot, loader)) {
            out("  ${f.name}: exists=${f.exists()} size=${f.length()} executable=${f.canExecute()}")
        }
    }

    private fun step(name: String, body: () -> Boolean): Boolean {
        out("\n== $name")
        val t0 = SystemClock.elapsedRealtime()
        val pass = try {
            body()
        } catch (e: Exception) {
            out("    error: $e")
            false
        }
        val seconds = (SystemClock.elapsedRealtime() - t0) / 1000.0
        out("   ${if (pass) "PASS" else "FAIL"} (${"%.1f".format(seconds)} s)")
        results += name to pass
        return pass
    }

    private fun summary() {
        out("\n== Summary")
        results.forEach { (name, pass) -> out("${if (pass) "PASS" else "FAIL"}  $name") }
        if (noSeccomp) out("Note: proot needed PROOT_NO_SECCOMP=1 (slower ptrace mode).")
        val all = results.size == 10 && results.all { it.second }
        out(if (all) "\nSpike 1: PASS" else "\nSpike 1: FAIL")
    }

    private fun download(): Boolean {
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

    private fun extract(): Boolean {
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

    /** First run inside the guest. Falls back to proot without seccomp once. */
    private fun runsInGuest(): Boolean {
        val first = guest("busybox uname -a")
        if (first.code == 0 && first.output.contains("Linux")) return true
        out("    retrying with PROOT_NO_SECCOMP=1")
        noSeccomp = true
        val second = guest("busybox uname -a")
        return second.code == 0 && second.output.contains("Linux")
    }

    /**
     * Not a pass or fail step: shows what Android says when the same downloaded
     * binary is exec'd directly, without proot. "Permission denied" is the Android 10
     * exec block; "No such file" only means the musl loader path does not exist here.
     */
    private fun directExecControl() {
        out("\n-- Control: the same binary exec'd directly, without proot")
        val r = exec(listOf(File(rootfs, "bin/busybox").path, "uname", "-a"))
        out("   exit ${r.code} (a failure here is expected)")
    }

    private fun guest(command: String, timeoutSec: Long = 300): Result {
        out("    $ $command")
        val env = mutableMapOf(
            "HOME" to "/root",
            "PATH" to "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "TERM" to "xterm-256color",
            "LANG" to "C.UTF-8",
            "PROOT_TMP_DIR" to prootTmp.path,
            "PROOT_LOADER" to loader.path,
        )
        if (noSeccomp) env["PROOT_NO_SECCOMP"] = "1"
        val argv = listOf(
            proot.path,
            "-r", rootfs.path,
            "-0",
            "--link2symlink",
            "--kill-on-exit",
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
            "-w", "/root",
            "/bin/busybox", "sh", "-c", command,
        )
        return exec(argv, env, timeoutSec)
    }

    private fun exec(
        argv: List<String>,
        env: Map<String, String> = emptyMap(),
        timeoutSec: Long = 120,
    ): Result {
        val builder = ProcessBuilder(argv).redirectErrorStream(true)
        builder.environment().apply {
            clear()
            putAll(env)
        }
        val process = try {
            builder.start()
        } catch (e: IOException) {
            out("    could not start: ${e.message}")
            return Result(-1, e.message.orEmpty())
        }
        process.outputStream.close()
        val output = StringBuffer()
        val reader = thread {
            process.inputStream.bufferedReader().forEachLine {
                output.append(it).append('\n')
                out("    $it")
            }
        }
        val finished = process.waitFor(timeoutSec, TimeUnit.SECONDS)
        if (!finished) {
            out("    timed out after $timeoutSec s, killing")
            process.destroyForcibly()
        }
        reader.join(5_000)
        val code = if (finished) process.exitValue() else -2
        if (code != 0) out("    exit $code")
        return Result(code, output.toString())
    }
}
