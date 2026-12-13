package dev.argos.spike

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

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
        queue.clear()
        queue.addAll(Cli.entries.filter { it.npmPackage != null && versions[it] != null })
        start(ctx, update = true)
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
        val pkg = cli.npmPackage ?: return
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
                val prefix = "/opt/argos/cli/${cli.id}"
                // npm checks each package against the registry's integrity hash.
                // The cache holds a second copy of everything, so it goes.
                guest.run(
                    "apk add npm && npm install --global --no-fund --no-audit --prefix $prefix $pkg@latest" +
                        " && npm cache clean --force",
                    timeoutSec = 2400,
                    onLine = out,
                ).code == 0 &&
                    guest.run(
                        "mkdir -p /root/.argos/check && ${cli.command} --version",
                        mapOf(
                            "PATH" to "$prefix/bin:${Guest.GUEST_PATH}",
                            "HOME" to "/root/.argos/check",
                        ),
                        timeoutSec = 120,
                        onLine = out,
                    ).code == 0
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
        guest.prootTmp.mkdirs()
        val base = BaseSystem(app, out)
        val finished = step(STEP_BASE) { base.download() && base.extract() } &&
            step(STEP_TOOLS) {
                guest.run("apk update && apk add nodejs git bash", timeoutSec = 900, onLine = out).code == 0
            } &&
            step(STEP_CLAUDE) {
                File(guest.rootfs, "root/install-claude.mjs").outputStream().use { target ->
                    app.assets.open("install-claude.mjs").use { it.copyTo(target) }
                }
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
        if (!finished) out("stopped at a failed step")
    }
}
