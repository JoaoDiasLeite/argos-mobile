package dev.argos.spike

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import java.util.UUID

enum class SessionKind { Chat, SignIn, Ssh, Shell }

/** One program on one terminal: a chat with a CLI, a sign-in, a server, a console. */
class Session(
    val id: Long,
    title: String,
    val kind: SessionKind,
    /** The chat's entry in the history; null for everything that is not a chat. */
    val recordId: String?,
    val cli: Cli?,
    val account: Account?,
    val project: Project?,
    val server: Server?,
    /** The folder shown next to the name: "~/projects/argos". */
    val place: String,
    val startedAt: Long,
    /** A first message the CLI could not be started with: it waits in the message box. */
    val draft: String,
    private val env: Map<String, String>,
    private val folder: String,
    private val cwd: String,
    private val command: String,
    /** What starts it again once it has ended; null when starting over makes no sense. */
    private val againCommand: String?,
    pty: PtySession,
) {
    var title by mutableStateOf(title)
    var pty by mutableStateOf(pty)
        internal set

    val running: Boolean get() = pty.exitStatus == null

    /** A terminal on a server or a plain console, as opposed to a chat with a CLI. */
    val isConnection: Boolean get() = kind == SessionKind.Ssh || kind == SessionKind.Shell
    val canRestart: Boolean get() = againCommand != null

    /** The line under the name in lists: "Claude Code · Personal · argos". */
    val detail: String
        get() = listOfNotNull(cli?.label ?: server?.address, account?.name, project?.name).joinToString(" · ")

    /** Ends the program if it still runs and starts it again in the same terminal slot. */
    internal fun restart(ctx: Context, resume: Boolean): Boolean {
        val next = Sessions.spawn(ctx, env, folder, cwd, if (resume) againCommand ?: command else command) ?: return false
        pty.close()
        pty = next
        return true
    }
}

/**
 * The open sessions. They belong to the process, not to a screen, and a
 * foreground service keeps the process alive while any of them runs.
 */
object Sessions {
    val list = mutableStateListOf<Session>()
    private var nextId = 1L

    val running: List<Session> get() = list.filter { it.running }
    val runningCount: Int get() = list.count { it.running }

    /** The chats on one side, the connections on the other: each has its own tab and its own bar. */
    val chats: List<Session> get() = list.filter { !it.isConnection }
    val connections: List<Session> get() = list.filter { it.isConnection }

    /** A chat with [account]'s CLI in [project], optionally with a first message. */
    fun openChat(ctx: Context, account: Account, project: Project, prompt: String, title: String): Session? {
        val cli = account.cli
        val recordId = UUID.randomUUID().toString()
        val session = start(
            ctx, title, SessionKind.Chat, recordId, cli, account, project, null, project.shortPath,
            account.env, account.dir, project.path,
            cli.chatCommand(prompt, recordId), cli.resumeCommandFor(recordId),
            draft = if (cli.takesPrompt) "" else prompt.trim(),
        ) ?: return null
        remember(ctx, session)
        Projects.touch(ctx, project)
        return session
    }

    /** Picks a chat from the history up again, in a new terminal. */
    fun resume(ctx: Context, record: ChatRecord): Session? {
        val cli = Cli.byId(record.cliId) ?: return null
        val account = Accounts.list.firstOrNull { it.id == record.accountId } ?: Settings.defaultAccount(cli) ?: return null
        val project = Projects.byId(record.projectId)
        list.firstOrNull { it.recordId == record.id }?.let { return it }
        val again = cli.resumeCommandFor(record.id)
        val session = start(
            ctx, record.title, SessionKind.Chat, record.id, cli, account, project, null, project.shortPath,
            account.env, account.dir, project.path, again ?: cli.command, again,
        ) ?: return null
        remember(ctx, session)
        Projects.touch(ctx, project)
        return session
    }

    /** The CLI's own sign-in, in a terminal. Argos shows it and stays out of it. */
    fun openSignIn(ctx: Context, account: Account, title: String, onExit: () -> Unit): Session? = start(
        ctx, title, SessionKind.SignIn, null, account.cli, account, null, null, "~",
        account.env, account.dir, "/root/work", account.cli.loginCommand ?: account.cli.command, null, onExit,
    )

    fun openServer(ctx: Context, server: Server, remote: String?, title: String): Session? {
        val command = Servers.sshCommand(server, remote)
        return start(
            ctx, title, SessionKind.Ssh, null, null, null, null, server, server.host,
            mapOf("SHELL" to "/bin/bash"), "/root/.ssh", "/root", command, command,
        )
    }

    /** A plain shell in the guest: no CLI, no account, nothing sent anywhere. */
    fun openShell(ctx: Context, title: String, command: String = "bash -l", cwd: String = "/root"): Session? = start(
        ctx, title, SessionKind.Shell, null, null, null, null, null, "~" + cwd.removePrefix("/root"),
        mapOf("SHELL" to "/bin/bash"), "/root/work", cwd, command, command,
    )

    private fun start(
        ctx: Context,
        title: String,
        kind: SessionKind,
        recordId: String?,
        cli: Cli?,
        account: Account?,
        project: Project?,
        server: Server?,
        place: String,
        env: Map<String, String>,
        folder: String,
        cwd: String,
        command: String,
        againCommand: String?,
        onExit: () -> Unit = {},
        draft: String = "",
    ): Session? {
        val pty = spawn(ctx, env, folder, cwd, command, onExit) ?: return null
        val session = Session(
            nextId++, title, kind, recordId, cli, account, project, server, place,
            System.currentTimeMillis(), draft, env, folder, cwd, command, againCommand, pty,
        )
        list.add(0, session)
        KeepAlive.update(ctx.applicationContext)
        return session
    }

    internal fun spawn(
        ctx: Context,
        env: Map<String, String>,
        folder: String,
        cwd: String,
        command: String,
        onExit: () -> Unit = {},
    ): PtySession? {
        val app = ctx.applicationContext
        return try {
            PtySession(
                app, command, env, folder, cwd,
                TerminalColors.foreground, TerminalColors.background,
                onExit = {
                    KeepAlive.update(app)
                    onExit()
                },
            )
        } catch (e: Throwable) {
            SpikeApp.recordFailure(app, "Could not start '$command'", e)
            Setup.failure = e.toString()
            null
        }
    }

    fun restart(ctx: Context, session: Session, resume: Boolean) {
        session.restart(ctx, resume)
        KeepAlive.update(ctx.applicationContext)
        remember(ctx, session)
    }

    /** Gives the open terminals the colours of the theme picked now. */
    fun recolour() {
        val foreground = TerminalColors.foreground.toArgb()
        val background = TerminalColors.background.toArgb()
        list.forEach { if (it.pty.usable) it.pty.emulator.setDefaultColors(foreground, background) }
    }

    fun rename(ctx: Context, session: Session, title: String) {
        if (title.isBlank()) return
        session.title = title.trim()
        remember(ctx, session)
    }

    fun close(ctx: Context, session: Session) {
        list.remove(session)
        session.pty.close()
        KeepAlive.update(ctx.applicationContext)
    }

    /** Writes the chat into the history, with its name as it is now. */
    private fun remember(ctx: Context, session: Session) {
        val id = session.recordId ?: return
        val cli = session.cli ?: return
        val account = session.account ?: return
        val project = session.project ?: return
        History.record(ctx, ChatRecord(id, session.title, cli.id, account.id, project.id, System.currentTimeMillis()))
    }
}
