package dev.argos.spike

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Keeps the history in step with what the CLIs have: see [Transcripts]. */
object Conversations {
    /** Where what was said in each conversation is, by the CLI's own name for it. */
    @Volatile
    private var sources: Map<String, Transcripts.Source> = emptyMap()
    private val one = Mutex()

    fun source(record: ChatRecord): Transcripts.Source? = sources[record.conversation ?: record.id]

    /** The folder inside the guest where the CLI of [account] keeps what is its own. */
    fun path(account: Account): String = when (account.cli) {
        Cli.CLAUDE -> account.dir
        Cli.CODEX -> account.dir + "/.codex"
        Cli.GEMINI -> account.dir + "/.gemini/antigravity-cli"
    }

    /** Looks for conversations that are not in the history and puts them there. From the main thread. */
    suspend fun look(ctx: Context) = one.withLock {
        val app = ctx.applicationContext
        val accounts = Accounts.list.toList() + Cli.entries.map(Accounts::byHand)
        val running = Sessions.running
        val talks = Chats.list.filter { it.account.cli == Cli.CODEX }
        val talking = talks.filter { it.busy }.map { Transcripts.Live(it.account.id, it.account.cli, it.project.path, it.startedAt) }
        val named = talks.mapNotNull { it.thread }
        val records = History.list.toList()
        val found = withContext(Dispatchers.IO) {
            val live = talking + running.mapNotNull { session ->
                val account = session.account
                if (account != null) {
                    Transcripts.Live(account.id, account.cli, session.cwd, session.startedAt)
                } else if (session.kind == SessionKind.Shell) {
                    session.pty.agentInFront()?.let { Transcripts.Live(Accounts.HAND_ID, it, null, session.startedAt) }
                } else {
                    null
                }
            }
            // A conversation with Codex kept its name only in its own copy, before they were in the history.
            val older = records.filter { it.chat && it.cliId == Cli.CODEX.id && it.conversation == null }.mapNotNull { Chats.copy(app, it.id)?.thread }
            val all = accounts.flatMap { account ->
                val path = path(account)
                GuestFiles.file(app, path)?.let { Transcripts.of(Transcripts.Home(account.cli, account.id, path, it)) }.orEmpty()
            }
            Triple(all, live, older)
        }
        val (all, live, older) = found
        sources = all.associate { it.id to it.source }
        History.found(app, all, live, (named + older).toSet())
    }
}

/** Looks for conversations when the screen opens and when a terminal ends. */
@Composable
fun LookForConversations() {
    val context = LocalContext.current
    LaunchedEffect(Sessions.runningCount) { Conversations.look(context) }
}
