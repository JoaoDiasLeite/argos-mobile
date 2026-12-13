package dev.argos.spike

import android.content.Context
import android.system.Os
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The Linux environment on the phone: where it lives and how a command is run in
 * it. proot is started as a separate program; nothing from the app's own
 * environment is passed on.
 */
class Guest(ctx: Context) {
    private val nativeDir = File(ctx.applicationInfo.nativeLibraryDir)
    val proot = File(nativeDir, "libproot.so")
    val loader = File(nativeDir, "libproot-loader.so")
    val rootfs = File(ctx.filesDir, "rootfs")
    val prootTmp = File(ctx.cacheDir, "proot-tmp")

    class Result(val code: Int, val output: String)

    /** The proot command line that runs [command] in the guest's shell. */
    fun argv(command: String): List<String> = listOf(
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

    fun env(extra: Map<String, String> = emptyMap()): Map<String, String> {
        prootTmp.mkdirs()
        val env = mutableMapOf(
            "HOME" to "/root",
            "PATH" to GUEST_PATH,
            "TERM" to "xterm-256color",
            "LANG" to "C.UTF-8",
            "PROOT_TMP_DIR" to prootTmp.path,
            "PROOT_LOADER" to loader.path,
        )
        env.putAll(extra)
        return env
    }

    /** Runs [command] to the end and returns its exit code and combined output. */
    fun run(
        command: String,
        extraEnv: Map<String, String> = emptyMap(),
        timeoutSec: Long = 300,
        onLine: (String) -> Unit = {},
    ): Result = exec(argv(command), env(extraEnv), timeoutSec, onLine)

    val baseInstalled: Boolean get() = present("bin/busybox")
    val toolsInstalled: Boolean get() = present("usr/bin/node") && present("bin/bash")

    /** The installed Claude Code version, or null. Looks at folder names only. */
    fun claudeVersion(): String? {
        val base = File(rootfs, "opt/argos/cli/claude")
        val version = try {
            Os.readlink(File(base, "current").path)
        } catch (_: Exception) {
            return null
        }
        return version.takeIf { File(File(base, it), "claude").isFile }
    }

    /** The installed version of [cli], or null. Reads folder names and package.json only. */
    fun cliVersion(cli: Cli): String? {
        if (cli == Cli.CLAUDE) return claudeVersion()
        val prefix = File(rootfs, "opt/argos/cli/${cli.id}")
        val pkg = cli.npmPackage
        if (pkg == null) {
            // Installed by its vendor's script: Argos noted the version it reported.
            if (!Files.exists(File(prefix, ".local/bin/${cli.command}").toPath(), LinkOption.NOFOLLOW_LINKS)) return null
            return try {
                Regex("[0-9]+(\\.[0-9]+)+").find(File(prefix, "version").readText())?.value ?: "?"
            } catch (_: Exception) {
                "?"
            }
        }
        if (!Files.exists(File(prefix, "bin/${cli.command}").toPath(), LinkOption.NOFOLLOW_LINKS)) return null
        return try {
            JSONObject(File(prefix, "lib/node_modules/$pkg/package.json").readText()).getString("version")
        } catch (_: Exception) {
            null
        }
    }

    // Many guest paths are symlinks that only resolve inside the guest, so test
    // for the entry itself instead of following it.
    private fun present(path: String) =
        Files.exists(File(rootfs, path).toPath(), LinkOption.NOFOLLOW_LINKS)

    companion object {
        /** [text] as one word for the guest's shell. */
        fun quote(text: String): String = "'" + text.replace("'", "'\\''") + "'"

        const val GUEST_PATH = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"

        /** What Claude Code needs: its folder on PATH, a config folder, bash, no self-update. */
        fun claudeEnv(configDir: String) = mapOf(
            "PATH" to "/opt/argos/cli/claude/current:$GUEST_PATH",
            "CLAUDE_CONFIG_DIR" to configDir,
            "DISABLE_AUTOUPDATER" to "1",
            "SHELL" to "/bin/bash",
        )

        fun exec(
            argv: List<String>,
            env: Map<String, String>,
            timeoutSec: Long,
            onLine: (String) -> Unit,
        ): Result {
            val builder = ProcessBuilder(argv).redirectErrorStream(true)
            builder.environment().apply {
                clear()
                putAll(env)
            }
            val process = try {
                builder.start()
            } catch (e: IOException) {
                onLine("could not start: ${e.message}")
                return Result(-1, e.message.orEmpty())
            }
            process.outputStream.close()
            val output = StringBuffer()
            val reader = thread {
                process.inputStream.bufferedReader().forEachLine {
                    output.append(it).append('\n')
                    onLine(it)
                }
            }
            val finished = process.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!finished) {
                onLine("timed out after $timeoutSec s, killing")
                process.destroyForcibly()
            }
            reader.join(5_000)
            val code = if (finished) process.exitValue() else -2
            if (code != 0) onLine("exit $code")
            return Result(code, output.toString())
        }
    }
}
