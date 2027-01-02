package dev.argos.spike

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
    internal val cwd: String,
    private val command: String,
    /** What starts it again once it has ended; null when starting over makes no sense. */
    private var againCommand: String?,
    /** On a server: a CLI runs there, instead of its shell. */
    val serverCli: Boolean,
    pty: PtySession,
) {
    /** Counts what [Sessions.heard] is told, so that a wait that ended at once is not announced. */
    internal var signals = 0

    /** What the CLI stands still for until it is answered, when it says so. */
    internal var asking: Attention.Why? = null

    /** The CLI's own name for this chat's conversation, once known. */
    var conversation: String? = null
        private set

    /** The conversations its account already had when it started: none of them is this chat's. */
    internal var conversationsBefore: Set<String> = emptySet()

    internal fun learn(conversation: String, again: String?) {
        this.conversation = conversation
        againCommand = again
    }

    /** When the program on the terminal now was started, on the clock that only runs forward. */
    internal var begunAt = SystemClock.elapsedRealtime()

    /** The CLI that was asked for on the server; null for its shell. */
    var remoteCli: Cli? = null
        internal set

    var title by mutableStateOf(title)
    var pty by mutableStateOf(pty)
        internal set

    val running: Boolean get() = pty.exitStatus == null

    /** A terminal on a server or a plain console, as opposed to a chat with a CLI. */
    val isConnection: Boolean get() = kind == SessionKind.Ssh || kind == SessionKind.Shell
    val canRestart: Boolean get() = againCommand != null

    /** The line under the name in lists: "Claude Code · Personal · argos". */
    val detail: String
        get() = listOfNotNull(cli?.label ?: server?.let(Servers::address), account?.name, project?.name).joinToString(" · ")

    /** Ends the program if it still runs and starts it again in the same terminal slot. */
    /** How many times in a row it was started again by itself; see [Sessions.lost]. */
    internal var tries = 0

    /** The connection was lost, and is being made again by itself. */
    var returning by mutableStateOf(false)
        internal set

    /** In a container of the server: a file put on the server is not there. */
    var inContainer = false
        internal set

    /** Whether a file of the phone can be brought to where the program runs. */
    val takesFiles: Boolean get() = server == null || (!inContainer && tunnel == null)

    /** The port of the phone this holds open towards the server, when it is a tunnel. */
    var tunnel: Forward? = null
        internal set

    internal fun restart(ctx: Context, resume: Boolean): Boolean {
        val next = Sessions.spawn(
            ctx, env, folder, cwd, if (resume) againCommand ?: command else command, server, serverCli, cli,
            onSignal = { Sessions.heard(ctx.applicationContext, this, it) },
            onExit = { Sessions.lost(ctx.applicationContext, this) },
        ) ?: return false
        begunAt = SystemClock.elapsedRealtime()
        returning = false
        asking = null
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
        session.conversationsBefore = conversations(ctx, account)
        remember(ctx, session)
        Projects.touch(ctx, project)
        return session
    }

    /**
     * Antigravity and Codex keep each conversation in a file named after it, in the
     * home folder of the account. The names alone.
     */
    private fun conversations(ctx: Context, account: Account): Set<String> {
        if (account.cli == Cli.CODEX) {
            return GuestFiles.file(ctx, Conversations.path(account))?.let(Transcripts::rollouts).orEmpty().map { it.first }.toSet()
        }
        if (account.cli != Cli.GEMINI) return emptySet()
        val folder = GuestFiles.file(ctx, account.dir + "/.gemini/antigravity-cli/conversations") ?: return emptySet()
        return folder.list()?.filter { it.endsWith(".db") }?.map { it.removeSuffix(".db") }?.toSet() ?: emptySet()
    }

    /**
     * Finds out which conversation an Antigravity chat is: the one that appeared
     * in its account since the chat started and that no other chat claims. With
     * that, the chat is resumed as itself, not as the latest of its folder.
     * Nothing is opened: only the names of the files are read. Codex's say nothing of
     * the folder, and are opened: see [learnCodex].
     */
    fun learnConversation(ctx: Context, session: Session) {
        val account = session.account ?: return
        if (session.cli == Cli.CODEX) return learnCodex(ctx, session, account)
        if (session.cli != Cli.GEMINI || session.conversation != null || session.recordId == null) return
        val folder = GuestFiles.file(ctx, account.dir + "/.gemini/antigravity-cli/conversations") ?: return
        val claimed = History.list.mapNotNull { it.conversation } + list.mapNotNull { it.conversation }
        val mine = folder.listFiles()
            ?.filter { it.name.endsWith(".db") }
            ?.filter { it.name.removeSuffix(".db") !in session.conversationsBefore }
            ?.filter { it.name.removeSuffix(".db") !in claimed }
            ?.maxByOrNull { it.lastModified() }
            ?: return
        val name = mine.name.removeSuffix(".db")
        session.learn(name, Cli.GEMINI.resumeCommandFor(session.recordId, name))
        remember(ctx, session)
    }

    /** The conversation that began with the chat's first message; else the only one that began in its folder since. */
    private fun learnCodex(ctx: Context, session: Session, account: Account) {
        if (session.conversation != null || session.recordId == null) return
        val claimed = History.list.mapNotNull { it.conversation } + list.mapNotNull { it.conversation } + Chats.list.mapNotNull { it.thread }
        val new = GuestFiles.file(ctx, Conversations.path(account))?.let(Transcripts::rollouts).orEmpty()
            .filter { (id, file) -> id !in session.conversationsBefore && id !in claimed && file.lastModified() >= session.startedAt }
            .mapNotNull { (id, file) -> Transcripts.beginning(file)?.let { Triple(id, it.first, it.second) } }
            .filter { it.second == session.cwd }
        val name = (new.firstOrNull { it.third.take(48) == session.title } ?: new.singleOrNull())?.first ?: return
        session.learn(name, Cli.CODEX.resumeCommandFor(session.recordId, name))
        remember(ctx, session)
    }

    /** Picks a chat from the history up again, in a new terminal. */
    fun resume(ctx: Context, record: ChatRecord): Session? {
        val cli = Cli.byId(record.cliId) ?: return null
        val account = Accounts.of(record, cli) ?: return null
        val project = Projects.byId(record.projectId)
        list.firstOrNull { it.recordId == record.id }?.let { return it }
        val again = cli.resumeCommandFor(record.id, record.conversation)
        // A CLI finds a conversation only from the folder it ran in.
        val cwd = record.folder ?: project.path
        val session = start(
            ctx, record.title, SessionKind.Chat, record.id, cli, account, project, null, shortPath(cwd),
            account.env, account.dir, cwd, again ?: cli.command, again,
        ) ?: return null
        record.conversation?.let { session.learn(it, again) }
        session.conversationsBefore = conversations(ctx, account)
        remember(ctx, session)
        Projects.touch(ctx, project)
        return session
    }

    /** The CLI's own sign-in, in a terminal. Argos shows it and stays out of it. */
    fun openSignIn(ctx: Context, account: Account, title: String, onExit: () -> Unit): Session? = start(
        ctx, title, SessionKind.SignIn, null, account.cli, account, null, null, "~",
        account.env, account.dir, "/root/work", account.cli.loginCommand ?: account.cli.command, null, onExit,
    )

    /** The sign-in of an MCP server, by Claude Code's own command, in the project it is asked from. */
    fun openMcpSignIn(ctx: Context, account: Account, project: Project, name: String, title: String, onExit: () -> Unit): Session? = start(
        ctx, title, SessionKind.SignIn, null, account.cli, account, null, null, "~",
        account.env, account.dir, project.path, "claude mcp login " + Guest.quote(name), null, onExit,
    )

    /** A terminal on [server], or [cli] there. Null too when the server's shared login or gateway is gone. */
    fun openServer(ctx: Context, server: Server, cli: Cli?, title: String): Session? {
        val command = Servers.sshCommand(server, cli) ?: return null
        return start(
            ctx, title, SessionKind.Ssh, null, null, null, null, server, server.host,
            mapOf("SHELL" to "/bin/bash"), "/root/.ssh", "/root", command, command, serverCli = cli != null,
        )?.also { it.remoteCli = cli }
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
        serverCli: Boolean = false,
    ): Session? {
        var made: Session? = null
        val app = ctx.applicationContext
        val pty = spawn(
            ctx, env, folder, cwd, command, server, serverCli, cli,
            onSignal = { signal -> made?.let { heard(app, it, signal) } },
        ) {
            made?.let { learnConversation(app, it) }
            made?.let { lost(app, it) }
            onExit()
        } ?: return null
        val session = Session(
            nextId++, title, kind, recordId, cli, account, project, server, place,
            System.currentTimeMillis(), draft, env, folder, cwd, command, againCommand, serverCli, pty,
        )
        made = session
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
        server: Server? = null,
        serverCli: Boolean = false,
        cli: Cli? = null,
        onSignal: (TerminalSignals.Signal) -> Unit = {},
        onExit: () -> Unit = {},
    ): PtySession? {
        val app = ctx.applicationContext
        return try {
            PtySession(
                app, command, env, folder, cwd,
                TerminalColors.foreground, TerminalColors.background,
                server, serverCli,
                // A plain shell rings its bell at every turn, and so does what runs in it: only the
                // CLIs are listened to. Of those, Antigravity is the one whose title does not tell:
                // one too old to report its state may still ring the bell.
                signals = if (cli == null && !serverCli) {
                    null
                } else {
                    TerminalSignals(bell = cli == Cli.GEMINI) { signal -> Background.main { onSignal(signal) } }
                },
                onExit = {
                    KeepAlive.update(app)
                    onExit()
                },
            )
        } catch (e: Throwable) {
            SpikeApp.recordFailure(app, "Could not start '${command.substringBefore(' ')}'", e)
            Setup.failure = e.toString()
            null
        }
    }

    /** [remote] in a terminal on [server]: a container's shell or its log. */
    fun openRemote(ctx: Context, server: Server, remote: String, title: String): Session? {
        val command = Servers.sshRun(server, remote) ?: return null
        return start(
            ctx, title, SessionKind.Ssh, null, null, null, null, server, server.host,
            mapOf("SHELL" to "/bin/bash"), "/root/.ssh", "/root", command, command,
        )?.also { it.inContainer = true }
    }

    /** The open tunnel of [forward], if there is one. */
    fun tunnel(server: Server, forward: Forward): Session? =
        list.firstOrNull { it.running && it.server?.id == server.id && it.tunnel?.localPort == forward.localPort }

    fun openTunnel(ctx: Context, server: Server, forward: Forward, title: String): Session? {
        tunnel(server, forward)?.let { return it }
        val command = Servers.sshTunnel(server, forward) ?: return null
        return start(
            ctx, title, SessionKind.Ssh, null, null, null, null, server, server.host,
            mapOf("SHELL" to "/bin/bash"), "/root/.ssh", "/root", command, command,
            // Nothing but the login is ever asked for on this one.
            serverCli = true,
        )?.also { it.tunnel = forward }
    }

    private val WAITS = listOf(3_000L, 10_000L, 30_000L, 60_000L, 120_000L)

    /** The terminal of a server ended. One kept by tmux there is reached again, for a while. */
    internal fun lost(app: Context, session: Session) {
        if (session.server?.tmux != true && session.tunnel == null) return
        val stood = SystemClock.elapsedRealtime() - session.begunAt > 20_000
        if (stood) session.tries = 0
        val gone = when (session.pty.problem) {
            SshWatch.Problem.Dropped, SshWatch.Problem.Timeout -> stood || session.tries > 0
            // While the phone goes from one network to another.
            SshWatch.Problem.Name, SshWatch.Problem.NoRoute, SshWatch.Problem.Refused -> session.tries > 0
            else -> false
        }
        if (!gone || session.tries >= WAITS.size) {
            session.returning = false
            return
        }
        session.returning = true
        Handler(Looper.getMainLooper()).postDelayed({
            if (session in list && !session.running && session.returning) restart(app, session, resume = true)
        }, WAITS[session.tries++])
    }

    fun restart(ctx: Context, session: Session, resume: Boolean) {
        session.restart(ctx, resume)
        KeepAlive.update(ctx.applicationContext)
        remember(ctx, session)
    }

    /** How long a CLI must stay still to count as waiting: between two steps it stops for an instant. */
    private const val STILL_MS = 1_500L

    /** The CLI in [session] set to work, or stopped and waits. */
    internal fun heard(app: Context, session: Session, signal: TerminalSignals.Signal) {
        if (signal == TerminalSignals.Signal.Idle) {
            // Comes after an answer too, which may not have been seen yet: only a question goes with it.
            if (session.asking != null) {
                session.signals++
                session.asking = null
                Attention.clear(app, Attention.keyOf(session))
            }
            return
        }
        val now = ++session.signals
        val why = when (signal) {
            TerminalSignals.Signal.Permission -> Attention.Why.Asking
            TerminalSignals.Signal.Question -> Attention.Why.Question
            TerminalSignals.Signal.Done -> Attention.Why.Done
            TerminalSignals.Signal.Failed -> Attention.Why.Failed
            else -> Attention.Why.Waiting
        }
        session.asking = why.takeIf { it == Attention.Why.Asking || it == Attention.Why.Question }
        if (signal == TerminalSignals.Signal.Working) {
            Attention.clear(app, Attention.keyOf(session))
            return
        }
        Handler(Looper.getMainLooper()).postDelayed({
            if (session.signals == now && session in list && session.running) {
                Attention.raise(app, Attention.keyOf(session), session.title, session.detail, why)
            }
        }, STILL_MS)
    }

    /** The chat [key] was left. One whose question was seen and not answered still waits for the answer. */
    fun left(app: Context, key: String) {
        val session = list.firstOrNull { Attention.keyOf(it) == key } ?: return
        if (!session.running) return
        session.asking?.let { Attention.raise(app, key, session.title, session.detail, it) }
    }

    /** Gives the open terminals the colours of the theme picked now. */
    fun recolour() {
        val foreground = TerminalColors.foreground.toArgb()
        val background = TerminalColors.background.toArgb()
        list.forEach { it.pty.colours(foreground, background) }
    }

    fun rename(ctx: Context, session: Session, title: String) {
        if (title.isBlank()) return
        session.title = title.trim()
        remember(ctx, session)
        // A chat gets its name with its first message, and the CLI writes the
        // conversation a moment after that.
        val app = ctx.applicationContext
        listOf(15_000L, 90_000L).forEach { wait ->
            Handler(Looper.getMainLooper()).postDelayed({ if (session in list) learnConversation(app, session) }, wait)
        }
    }

    fun close(ctx: Context, session: Session) {
        learnConversation(ctx.applicationContext, session)
        list.remove(session)
        session.pty.close()
        Attention.clear(ctx, Attention.keyOf(session))
        KeepAlive.update(ctx.applicationContext)
    }

    /** Writes the chat into the history, with its name as it is now. */
    private fun remember(ctx: Context, session: Session) {
        val id = session.recordId ?: return
        val cli = session.cli ?: return
        val account = session.account ?: return
        val project = session.project ?: return
        History.record(
            ctx,
            ChatRecord(id, session.title, cli.id, account.id, project.id, System.currentTimeMillis(), conversation = session.conversation, folder = session.cwd.takeIf { it != project.path }),
        )
    }
}
