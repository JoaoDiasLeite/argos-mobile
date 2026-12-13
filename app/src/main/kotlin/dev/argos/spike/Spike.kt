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

/**
 * Spike 1 of the Android port plan: can an app that targets the current SDK run
 * Linux binaries it downloaded, through proot, with no root and no developer options?
 *
 * Each step logs what it ran, the output and PASS or FAIL. Nothing here is meant to
 * survive into the app except the proot invocation, which is the thing under test.
 */
class Spike(private val ctx: Context, private val out: (String) -> Unit) {
    private val g = Guest(ctx)
    private val installer = BaseSystem(ctx, out)
    private val nativeDir = File(ctx.applicationInfo.nativeLibraryDir)
    private val proot = g.proot
    private val loader = g.loader
    private val rootfs = g.rootfs
    private val prootTmp = g.prootTmp
    private val tarball = installer.tarball
    private val results = mutableListOf<Pair<String, Boolean>>()
    private var noSeccomp = false

    fun runSpike1(reset: Boolean) {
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
            installer.download()
        } && step("3. rootfs extracted to app storage") {
            installer.extract()
        } && step("4. a downloaded binary runs inside proot") {
            runsInGuest()
        }
        if (!ok) {
            out("\nA basic step failed, so the remaining steps were skipped.")
            summary("Spike 1", 10)
            return
        }

        step("5. the guest looks like Alpine Linux") {
            guest("cat /etc/alpine-release && ls -l /bin/sh && id").code == 0
        }
        directExecControl()
        step("6. apk installs Node, git and bash from the network") {
            guest("apk update && apk add nodejs git bash", timeoutSec = 900).code == 0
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
        summary("Spike 1", 10)
    }

    /**
     * Spike 2: does the official Claude Code binary, unmodified, start in this
     * userland? Needs the rootfs and Node from spike 1. Signing in and a real turn
     * need a terminal and are not part of this run.
     */
    fun runSpike2() {
        deviceInfo()
        prootTmp.mkdirs()
        val claudeEnv = CLAUDE_ENV

        val ready = step("1. rootfs and Node from spike 1 are present") {
            File(rootfs, "bin/busybox").exists() && guest("node --version").code == 0
        }
        if (!ready) {
            out("\nRun spike 1 first.")
            summary("Spike 2", 6)
            return
        }
        val installed = step("2. official package downloaded, verified and unpacked") {
            File(rootfs, "root/install-claude.mjs").outputStream().use { target ->
                ctx.assets.open("install-claude.mjs").use { it.copyTo(target) }
            }
            guest("node /root/install-claude.mjs", timeoutSec = 1800).code == 0
        }
        if (!installed) {
            summary("Spike 2", 6)
            return
        }
        step("3. claude --version (first start)") {
            guest("claude --version", claudeEnv).code == 0
        }
        step("4. claude --version (second start, for timing)") {
            guest("claude --version", claudeEnv).code == 0
        }
        step("5. claude --help") {
            guest("claude --help", claudeEnv).code == 0
        }
        // Not signed in, so an error message is the expected outcome. The step
        // passes when the CLI comes all the way up and exits by itself, and fails
        // when a signal kills it (exit 128 or more) or it hangs.
        step("6. full start without a login exits cleanly (an error message is expected)") {
            val r = guest(
                """busybox time -v claude -p 'Reply with the single word ok'""",
                claudeEnv,
                timeoutSec = 180,
            )
            r.code in 0..127
        }
        out("\n-- Info: what the CLI says about its login state (not counted)")
        guest("claude auth status", claudeEnv, timeoutSec = 60)
        summary("Spike 2", 6)
    }

    /**
     * Second half of spike 2: with the CLI signed in (through the terminal screen),
     * does a real turn that uses a shell tool and a search complete?
     */
    fun runTurn() {
        deviceInfo()
        prootTmp.mkdirs()
        val signedIn = step("1. the CLI reports that it is signed in") {
            // Only these fields: the full answer holds the account's e-mail and ids,
            // which have no place in a log that gets shared.
            val r = guest(
                "claude auth status | grep -E 'loggedIn|authMethod|subscriptionType'",
                CLAUDE_ENV,
                timeoutSec = 60,
            )
            r.output.contains("\"loggedIn\": true")
        }
        if (!signedIn) {
            out("\nSign in first: tap Sign in, then Start.")
            summary("Spike 2, real turn", 3)
            return
        }
        step("2. bash is installed (the CLI's shell tool needs bash or zsh)") {
            guest("apk add bash && bash --version | head -n 1", timeoutSec = 300).code == 0
        }
        // The answer must contain the SHA-256 of a random token. The model cannot
        // work that out by itself, so the hash only appears if the shell tool ran.
        val token = java.util.UUID.randomUUID().toString()
        val expected = MessageDigest.getInstance("SHA-256")
            .digest(token.toByteArray())
            .joinToString("") { "%02x".format(it) }
        step("3. a turn that runs a shell command and a search completes") {
            val r = guest(
                """mkdir -p /root/work && cd /root/work && busybox time -v claude -p 'Use the Bash tool to run exactly this command: printf %s $token | sha256sum . Then use the Grep tool to find the line that contains PRETTY_NAME in /etc/os-release. Reply with the full output of both.' --allowedTools Bash Grep""",
                CLAUDE_ENV,
                timeoutSec = 300,
            )
            val ranShell = r.output.contains(expected)
            val ranSearch = r.output.contains("Alpine Linux")
            out("    shell tool output found: $ranShell, search output found: $ranSearch")
            r.code == 0 && ranShell && ranSearch
        }
        summary("Spike 2, real turn", 3)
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

    private fun summary(title: String, expected: Int) {
        out("\n== Summary")
        results.forEach { (name, pass) -> out("${if (pass) "PASS" else "FAIL"}  $name") }
        if (noSeccomp) out("Note: proot needed PROOT_NO_SECCOMP=1 (slower ptrace mode).")
        val all = results.size == expected && results.all { it.second }
        out("\n$title: ${if (all) "PASS" else "FAIL"}")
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

    private fun guest(
        command: String,
        extraEnv: Map<String, String> = emptyMap(),
        timeoutSec: Long = 300,
    ): Guest.Result {
        out("    $ $command")
        return exec(guestArgv(command), guestEnv(extraEnv), timeoutSec)
    }

    private fun guestArgv(command: String) = g.argv(command)

    private fun guestEnv(extraEnv: Map<String, String> = emptyMap()): Map<String, String> {
        val env = g.env(extraEnv).toMutableMap()
        if (noSeccomp) env["PROOT_NO_SECCOMP"] = "1"
        return env
    }

    private fun exec(
        argv: List<String>,
        env: Map<String, String> = emptyMap(),
        timeoutSec: Long = 120,
    ): Guest.Result = Guest.exec(argv, env, timeoutSec) { out("    $it") }

    companion object {
        /** One config folder for the spike's single account; no self-update. */
        val CLAUDE_ENV = Guest.claudeEnv(Accounts.DEFAULT_CONFIG_DIR)
    }


}
