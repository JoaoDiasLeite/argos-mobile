package dev.argos.spike

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths

enum class StepState { Pending, Running, Done, Failed }

/**
 * First-run installation and later updates: base system, tools, the official
 * Claude Code package, one start of the CLI as a check. Lives for the whole
 * process, so it carries on when the screen goes away.
 */
object Setup {
    const val STEP_BASE = 0
    const val STEP_TOOLS = 1
    const val STEP_CLAUDE = 2
    const val STEP_VERIFY = 3

    val steps = mutableStateListOf(StepState.Pending, StepState.Pending, StepState.Pending, StepState.Pending)
    var running by mutableStateOf(false)
        private set
    var claudeVersion by mutableStateOf<String?>(null)
        private set

    /** Installed versions of the CLIs, Claude Code included. */
    val versions = mutableStateMapOf<Cli, String>()

    /** The state of an install or update of one of the other CLIs, while it matters. */
    val cliSteps = mutableStateMapOf<Cli, StepState>()

    /** The last line the running step printed. */
    var lastLine by mutableStateOf("")
        private set

    /** The tail of the output of a step that failed. */
    var failure by mutableStateOf<String?>(null)

    val ready: Boolean get() = claudeVersion != null && !running

    /** Reads the state from what is on disk. */
    fun refresh(ctx: Context) {
        if (running) return
        val guest = Guest(ctx)
        // An update the app was ended in the middle of: what was there comes back.
        Cli.entries.filter { it.installer != null }.forEach { putBack(guest, it, onlyIf = guest.cliVersion(it) == null) }
        val version = guest.claudeVersion()
        claudeVersion = version
        for (cli in Cli.entries) {
            val installed = guest.cliVersion(cli)
            if (installed == null) versions.remove(cli) else versions[cli] = installed
        }
        steps[STEP_BASE] = done(guest.baseInstalled)
        steps[STEP_TOOLS] = done(guest.baseInstalled && guest.toolsInstalled)
        steps[STEP_CLAUDE] = done(version != null)
        steps[STEP_VERIFY] = done(version != null)
    }

    private fun done(yes: Boolean) = if (yes) StepState.Done else StepState.Pending

    /** Installs what is missing; with [update], fetches Claude Code again as well. */
    fun start(ctx: Context, update: Boolean = false) {
        if (running) return
        val app = ctx.applicationContext
        running = true
        failure = null
        lastLine = ""
        if (update) {
            steps[STEP_CLAUDE] = StepState.Pending
            steps[STEP_VERIFY] = StepState.Pending
        }
        KeepAlive.update(app)
        Background.setup.execute {
            try {
                install(app)
            } catch (e: Throwable) {
                SpikeApp.recordFailure(app, "Installation stopped", e)
                Background.main { failure = e.toString() }
            }
            Background.main {
                running = false
                refresh(app)
                KeepAlive.update(app)
                Accounts.refreshAll(app)
                next(app)
            }
        }
    }

    /** The CLIs still to update after the run in progress; see [updateAll]. */
    private val queue = ArrayDeque<Cli>()

    /** Updates Claude Code and then every other installed CLI, one after the other. */
    fun updateAll(ctx: Context) {
        if (running) return
        if (Sessions.runningCount + Chats.busyCount > 0) {
            // A CLI is not changed under a chat that runs it.
            waiting = !waiting
            return
        }
        waiting = false
        queue.clear()
        queue.addAll(Cli.entries.filter { it.installer != null && versions[it] != null })
        start(ctx, update = true)
    }

    /** The updates were asked for, and start when no chat runs any more. */
    var waiting by mutableStateOf(false)
        private set

    /** Something started or ended: the updates that waited may be able to go. Main thread. */
    fun due(ctx: Context) {
        if (waiting && !running && Sessions.runningCount + Chats.busyCount == 0) updateAll(ctx)
    }

    private fun home(guest: Guest, cli: Cli) = File(guest.rootfs, cli.home.trimStart('/'))

    private fun aside(guest: Guest, cli: Cli) = home(guest, cli).let { File(it.parentFile, it.name + ".old") }

    /** Puts the version from before an update back in its place. False when there is none. */
    private fun putBack(guest: Guest, cli: Cli, onlyIf: Boolean): Boolean {
        val old = aside(guest, cli)
        if (!onlyIf || !old.isDirectory) return false
        val home = home(guest, cli)
        Storage.wipe(home)
        return old.renameTo(home)
    }

    /** The version of Claude Code before the last update, while it is still on the phone. */
    fun previousClaude(ctx: Context): String? {
        val now = claudeVersion ?: return null
        return claudeFolder(Guest(ctx)).listFiles().orEmpty()
            .filter { File(it, "claude").isFile && it.name != "current" && Updater.newer(now, it.name) }
            .map { it.name }.maxWithOrNull { a, b -> if (Updater.newer(a, b)) 1 else if (Updater.newer(b, a)) -1 else 0 }
    }

    fun useClaude(ctx: Context, version: String) {
        if (running || Sessions.runningCount + Chats.busyCount > 0) return
        pointTo(Guest(ctx), version)
        refresh(ctx)
    }

    private fun claudeFolder(guest: Guest) = File(guest.rootfs, "opt/argos/cli/claude")

    private fun pointTo(guest: Guest, version: String) {
        val link = File(claudeFolder(guest), "current").toPath()
        Files.deleteIfExists(link)
        Files.createSymbolicLink(link, Paths.get(version))
    }

    private fun next(app: Context) {
        val cli = queue.removeFirstOrNull() ?: return
        if (failure != null) {
            queue.clear()
            return
        }
        installCli(app, cli)
    }

    /** Installs or updates one of the CLIs that come from npm as they are. */
    fun installCli(ctx: Context, cli: Cli) {
        val installer = cli.installer ?: return
        if (running) return
        val app = ctx.applicationContext
        running = true
        failure = null
        lastLine = ""
        cliSteps[cli] = StepState.Running
        KeepAlive.update(app)
        Background.setup.execute {
            val tail = ArrayDeque<String>()
            val out: (String) -> Unit = { line ->
                synchronized(tail) {
                    tail.addLast(line)
                    if (tail.size > 12) tail.removeFirst()
                }
                Background.main { lastLine = line.trim() }
            }
            val ok = try {
                val guest = Guest(app)
                // The vendor's own package or installer, unchanged. npm checks each package
                // against the registry's integrity hash; Antigravity is checked by the script.
                cli.script?.let { place(app, guest, it) }
                val env = mapOf("PATH" to cli.path, "HOME" to cli.home)
                // The version that works is kept aside until the new one has shown it does too.
                val old = aside(guest, cli)
                if (guest.cliVersion(cli) != null) {
                    Storage.wipe(old)
                    home(guest, cli).renameTo(old)
                }
                val installed = guest.run("mkdir -p ${cli.home} && $installer", mapOf("HOME" to cli.home), timeoutSec = 2400, onLine = out)
                    .code == 0 &&
                    guest.run("${cli.command} --version > ${cli.home}/version && cat ${cli.home}/version", env, timeoutSec = 120, onLine = out)
                        .code == 0
                if (installed) Storage.wipe(old) else if (putBack(guest, cli, onlyIf = true)) out("the version from before was put back")
                installed
            } catch (e: Throwable) {
                SpikeApp.recordFailure(app, "Installing ${cli.label} stopped", e)
                out(e.toString())
                false
            }
            val text = synchronized(tail) { tail.joinToString("\n") }
            Background.main {
                running = false
                if (ok) cliSteps.remove(cli) else cliSteps[cli] = StepState.Failed
                if (!ok) failure = text
                refresh(app)
                KeepAlive.update(app)
                Accounts.refreshAll(app)
                next(app)
            }
        }
    }

    private fun place(app: Context, guest: Guest, script: String) =
        File(guest.rootfs, "root/$script").outputStream().use { target -> app.assets.open(script).use { it.copyTo(target) } }

    private fun install(app: Context) {
        val guest = Guest(app)
        val tail = ArrayDeque<String>()
        val out: (String) -> Unit = { line ->
            synchronized(tail) {
                tail.addLast(line)
                if (tail.size > 12) tail.removeFirst()
            }
            Background.main { lastLine = line.trim() }
        }
        fun step(index: Int, body: () -> Boolean): Boolean {
            if (steps[index] == StepState.Done) return true
            synchronized(tail) { tail.clear() }
            Background.main {
                steps[index] = StepState.Running
                lastLine = ""
            }
            val ok = body()
            val text = synchronized(tail) { tail.joinToString("\n") }
            Background.main {
                steps[index] = if (ok) StepState.Done else StepState.Failed
                if (!ok) failure = text
            }
            return ok
        }
        val before = runCatching { File(claudeFolder(guest), "current").canonicalFile.name }.getOrNull()
        guest.prootTmp.mkdirs()
        val base = BaseSystem(app, out)
        val finished = step(STEP_BASE) { base.download() && base.extract() } &&
            step(STEP_TOOLS) {
                guest.run("apk update && apk add nodejs git bash", timeoutSec = 900, onLine = out).code == 0
            } &&
            step(STEP_CLAUDE) {
                place(app, guest, "install-claude.mjs")
                guest.run("node /root/install-claude.mjs", timeoutSec = 1800, onLine = out).code == 0
            } &&
            step(STEP_VERIFY) {
                guest.run(
                    "claude --version",
                    Guest.claudeEnv(Accounts.DEFAULT_CONFIG_DIR),
                    timeoutSec = 120,
                    onLine = out,
                ).code == 0
            }
        if (finished) {
            // One version back is kept, to return to.
            Storage.leftovers(claudeFolder(guest)).forEach { Storage.wipe(it) }
        } else {
            if (before != null && steps[STEP_VERIFY] != StepState.Done && File(claudeFolder(guest), "$before/claude").isFile) pointTo(guest, before)
            out("stopped at a failed step")
        }
    }
}
