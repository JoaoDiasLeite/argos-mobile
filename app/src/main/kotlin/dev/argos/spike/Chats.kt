package dev.argos.spike

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/** Fresh marks the place where the CLI had lost the conversation and began it again. */
enum class Role { User, Assistant, Tool, Note, Error, Fresh }

/** One entry of a conversation as the screen shows it. */
class Msg(val role: Role, text: String) {
    var text by mutableStateOf(text)

    /** True while the answer is still arriving. */
    var live by mutableStateOf(false)
}

/**
 * A conversation in chat form. The engine is the CLI itself, run once per
 * message in its non-interactive mode (`claude -p`), with the account's own
 * sign-in: nothing is spent that the CLI would not spend in its terminal.
 * The CLI keeps the conversation; Argos keeps what it showed, to show it again.
 */
class Talk(val id: String, title: String, val account: Account, val project: Project, val startedAt: Long) {
    var title by mutableStateOf(title)
    val messages = mutableStateListOf<Msg>()
    var busy by mutableStateOf(false)
        internal set

    /** How much it may do unasked, and which model answers with how much thought. */
    var choice by mutableStateOf(TalkChoice())

    /** What the CLI wants to do and waits to be told. The turn stands still until each is answered. */
    val asks = mutableStateListOf<TalkAsk>()

    /** What it says in a notification while [asks] wait: only questions, or something to be allowed. */
    val asking: Attention.Why
        get() = if (asks.all { it.kind == TalkAsk.Kind.Question }) Attention.Why.Question else Attention.Why.Asking

    /** What the user said yes to for the whole conversation, while it is open. */
    internal val allowed = mutableSetOf<String>()

    /** Written while an answer was arriving: sent one by one as each turn ends well. */
    val queue = mutableStateListOf<String>()

    /** Whether the CLI already has this conversation, so the next message resumes it. */
    internal var started = false

    /** Codex names its conversations itself; this is its name for this one. */
    internal var thread: String? = null

    @Volatile
    internal var process: Process? = null

    /** Writes one line to the CLI of the turn in progress. */
    @Volatile
    internal var write: ((String) -> Unit)? = null

    /** The user ended the turn in progress. */
    @Volatile
    internal var stopped = false

    /** When its copy was last sent to its file, on the clock that only runs forward. */
    internal var savedAt = 0L

    val detail: String get() = listOf(account.cli.label, account.name, project.name).joinToString(" · ")
}

object Chats {
    val list = mutableStateListOf<Talk>()

    val busyCount: Int get() = list.count { it.busy }

    /** Those at work, and not standing still for an answer of the user. */
    val workingCount: Int get() = list.count { it.busy && it.asks.isEmpty() }

    /** Which CLIs can be talked to this way. The others open in their terminal. */
    fun supports(cli: Cli) = cli == Cli.CLAUDE || (cli == Cli.CODEX && Settings.codexTalk.value)

    fun byId(id: String?): Talk? = list.firstOrNull { it.id == id }

    fun open(ctx: Context, account: Account, project: Project, prompt: String, title: String): Talk {
        val talk = Talk(UUID.randomUUID().toString(), title, account, project, System.currentTimeMillis())
        // The model and the effort are those chosen last; what it may do always starts from asking.
        talk.choice = if (account.cli == Cli.CLAUDE) TalkChoice(TalkMode.Ask, Settings.talkModel.value, Settings.talkEffort.value) else TalkChoice()
        list.add(0, talk)
        remember(ctx, talk)
        Projects.touch(ctx, project)
        if (prompt.isNotBlank()) send(ctx, talk, prompt)
        return talk
    }

    /** Opens a conversation from the history again, with what was on screen. */
    fun resume(ctx: Context, record: ChatRecord): Talk? {
        byId(record.id)?.let { return it }
        val cli = Cli.byId(record.cliId) ?: return null
        val account = Accounts.list.firstOrNull { it.id == record.accountId } ?: Settings.defaultAccount(cli) ?: return null
        val talk = Talk(record.id, record.title, account, Projects.byId(record.projectId), System.currentTimeMillis())
        load(ctx, talk)
        list.add(0, talk)
        return talk
    }

    fun rename(ctx: Context, talk: Talk, title: String) {
        if (title.isBlank()) return
        talk.title = title.trim()
        remember(ctx, talk)
    }

    fun close(ctx: Context, talk: Talk) {
        stop(talk)
        list.remove(talk)
        Attention.clear(ctx, talk.id)
        KeepAlive.update(ctx.applicationContext)
    }

    fun stop(talk: Talk) {
        talk.stopped = true
        talk.process?.destroy()
    }

    fun choose(ctx: Context, talk: Talk, choice: TalkChoice) {
        talk.choice = choice
        if (talk.account.cli == Cli.CLAUDE) Settings.talkModel.value = choice.model
        if (talk.account.cli == Cli.CLAUDE) Settings.talkEffort.value = choice.effort
        save(ctx.applicationContext, talk)
    }

    /** Answers one of [Talk.asks] with a line made by it. */
    fun answer(ctx: Context, talk: Talk, ask: TalkAsk, line: String, always: Boolean = false) {
        if (!talk.asks.remove(ask)) return
        if (always) talk.allowed += ask.rules
        talk.write?.invoke(line)
        // With another still waiting, the notification is about that one now.
        if (talk.asks.isEmpty()) Attention.clear(ctx, talk.id) else Attention.again(ctx, talk.id)
        KeepAlive.update(ctx.applicationContext)
    }

    /** The last message again, after a turn that failed or was cut short. */
    fun again(ctx: Context, talk: Talk) {
        val last = talk.messages.lastOrNull { it.role == Role.User } ?: return
        send(ctx, talk, last.text)
    }

    fun unqueue(ctx: Context, talk: Talk, index: Int) {
        if (index in talk.queue.indices) talk.queue.removeAt(index)
        save(ctx.applicationContext, talk)
    }

    /** Sends one message and reads the answer as it arrives. While another is being answered, it waits its turn. */
    fun send(ctx: Context, talk: Talk, text: String) {
        val prompt = text.trim()
        if (prompt.isEmpty()) return
        val app = ctx.applicationContext
        if (talk.busy) {
            talk.queue += prompt
            save(app, talk)
            return
        }
        Attention.clear(app, talk.id)
        talk.messages += Msg(Role.User, prompt)
        talk.busy = true
        talk.stopped = false
        KeepAlive.update(app)
        remember(app, talk)

        // Kept from the first moment: Android may end the app in the middle of the turn.
        save(app, talk)
        val resume = talk.started
        val choice = talk.choice

        thread(name = "chat-${talk.id.take(8)}") {
            var end = run(app, talk, prompt, choice, resume)
            if (end.refused && !talk.stopped) {
                // The CLI has the conversation after all, or has it no more: the other way, once.
                if (resume) Background.main { forgotten(talk) }
                end = run(app, talk, prompt, choice, !resume)
            }
            Background.main {
                talk.messages.forEach { it.live = false }
                talk.asks.clear()
                val answered = talk.messages.lastOrNull()?.role.let { it == Role.Assistant || it == Role.Error || it == Role.Note }
                if (end.code != 0 && !answered) {
                    talk.messages += Msg(Role.Error, end.stray.ifBlank { "exit ${end.code}" })
                }
                talk.busy = false
                save(app, talk)
                remember(app, talk)
                // What was written meanwhile goes now, unless this one did not end as it should.
                if (!talk.stopped && talk in list && talk.queue.isNotEmpty() && end.code == 0 && outcome(talk) != Attention.Why.Failed) {
                    return@main send(app, talk, talk.queue.removeAt(0))
                }
                KeepAlive.update(app)
                if (!talk.stopped && talk in list) Attention.raise(app, talk.id, talk.title, talk.detail, outcome(talk))
            }
        }
    }

    /** What the turn that just ended left the user to do. */
    internal fun outcome(talk: Talk): Attention.Why = when (talk.messages.lastOrNull()?.role) {
        Role.Error -> Attention.Why.Failed
        Role.Note -> Attention.Why.Denied
        else -> Attention.Why.Done
    }

    /** How a run of the CLI ended: its exit code, and the last it printed outside of its JSON. */
    private class End(val code: Int, val stray: String, val refused: Boolean)

    /** Runs the CLI once for [prompt], to its end. Off the main thread. */
    private fun run(app: Context, talk: Talk, prompt: String, choice: TalkChoice, resume: Boolean): End {
        val stray = ArrayDeque<String>()
        var code = -1
        var refused = false
        val codex = talk.account.cli == Cli.CODEX
        try {
            val guest = Guest(app)
            val cwd = Guest.quote(talk.project.path)
            val command = if (codex) CodexTurn.command(choice, talk.thread.takeIf { resume }) else TalkTurn.command(talk.id, choice, resume)
            val builder = ProcessBuilder(
                guest.argv("mkdir -p ${Guest.quote(talk.account.dir)} $cwd && cd $cwd && $command"),
            ).redirectErrorStream(true)
            builder.environment().apply {
                clear()
                putAll(guest.env(if (codex) talk.account.env else talk.account.env + Artifacts.ENV))
            }
            val process = builder.start()
            talk.process = process
            // Lines are written one after the other and off the main thread: a full pipe makes the writer wait.
            val pen = Executors.newSingleThreadExecutor()
            val input = process.outputStream.bufferedWriter()
            fun put(line: String) = pen.execute {
                try {
                    input.write(line + "\n")
                    input.flush()
                } catch (_: Exception) {
                    // The CLI is gone; how it ended says the rest.
                }
            }
            fun end() {
                if (pen.isShutdown) return
                pen.execute { runCatching { input.close() } }
                pen.shutdown()
            }
            talk.write = { if (!pen.isShutdown) put(it) }
            put(if (codex) prompt else TalkTurn.message(prompt))
            // Codex reads its input to the end before it begins.
            if (codex) end()
            process.inputStream.bufferedReader().forEachLine { line ->
                val event = TalkTurn.event(line)
                val ask = event?.let(TalkAsk::read)
                // The turn is over, and the CLI would wait for another message: it ends with its input.
                if (event?.optString("type") == "result") end()
                when {
                    codex && event != null -> Background.main {
                        CodexTurn.apply(talk, event)
                        saveNowAndThen(app, talk)
                    }
                    codex && CodexTurn.refused(line, null) -> {
                        refused = true
                        stray.addLast(line)
                    }
                    ask != null -> Background.main { asked(app, talk, ask, process) }
                    // Anything else it may want of its host is not known here, and must not leave it waiting.
                    event?.optString("type") == "control_request" -> put(TalkTurn.unknown(event))
                    TalkTurn.refused(line, event, resume) -> {
                        refused = true
                        if (event == null) stray.addLast(line)
                    }
                    event != null -> Background.main {
                        if (event.optString("type") == "rate_limit_event") Usage.heard(app, talk.account, event)
                        val waiting = talk.asks.size
                        apply(talk, event)
                        if (talk.asks.size < waiting) Attention.again(app, talk.id)
                        saveNowAndThen(app, talk)
                    }
                    line.isNotBlank() -> stray.addLast(line)
                }
                if (stray.size > 8) stray.removeFirst()
            }
            end()
            code = process.waitFor()
        } catch (e: Exception) {
            stray.addLast(e.toString())
        }
        talk.process = null
        talk.write = null
        return End(code, stray.joinToString("\n"), refused)
    }

    /** The CLI asks for something. What the user already allowed for the conversation is answered here. */
    private fun asked(app: Context, talk: Talk, ask: TalkAsk, from: Process) {
        if (talk.process !== from || talk.stopped) return
        if (ask.rules.isNotEmpty() && talk.allowed.containsAll(ask.rules)) {
            talk.write?.invoke(ask.allow())
            return
        }
        talk.asks += ask
        KeepAlive.update(app)
        Attention.raise(app, talk.id, talk.title, talk.detail, talk.asking)
    }

    /** The CLI no longer has a conversation the screen still shows: said, before it answers without it. */
    internal fun forgotten(talk: Talk) {
        talk.started = false
        talk.thread = null
        if (talk.messages.any { it.role == Role.Assistant }) talk.messages += Msg(Role.Fresh, "")
    }

    /** One line of the CLI's stream-json output, turned into what the screen shows. */
    internal fun apply(talk: Talk, event: JSONObject) {
        TalkAsk.withdrawn(event)?.let { id -> talk.asks.removeAll { it.id == id } }
        when (event.optString("type")) {
            // The CLI has begun, and from here on the conversation is one it knows.
            "system" -> if (event.optString("subtype") == "init") talk.started = true
            "stream_event" -> {
                val inner = event.optJSONObject("event") ?: return
                if (inner.optString("type") != "content_block_delta") return
                val delta = inner.optJSONObject("delta") ?: return
                if (delta.optString("type") != "text_delta") return
                val piece = delta.optString("text")
                val last = talk.messages.lastOrNull()
                if (last != null && last.live) {
                    last.text += piece
                } else {
                    talk.messages += Msg(Role.Assistant, piece).also { it.live = true }
                }
            }
            "assistant" -> {
                talk.started = true
                val content = event.optJSONObject("message")?.optJSONArray("content") ?: return
                for (i in 0 until content.length()) {
                    val block = content.optJSONObject(i) ?: continue
                    when (block.optString("type")) {
                        "text" -> {
                            val text = block.optString("text")
                            val last = talk.messages.lastOrNull()
                            if (last != null && last.live) {
                                // The whole text, after its pieces: it replaces them.
                                last.text = text
                                last.live = false
                            } else if (text.isNotBlank()) {
                                talk.messages += Msg(Role.Assistant, text)
                            }
                        }
                        "tool_use" -> {
                            talk.messages.lastOrNull()?.live = false
                            talk.messages += Msg(Role.Tool, toolLine(block))
                        }
                    }
                }
            }
            "result" -> {
                talk.messages.lastOrNull()?.live = false
                if (event.optBoolean("is_error")) {
                    val text = event.optString("result").ifBlank { event.optString("subtype") }
                    if (talk.messages.lastOrNull()?.text != text) talk.messages += Msg(Role.Error, text)
                }
                val denied = event.optJSONArray("permission_denials")?.length() ?: 0
                if (denied > 0) talk.messages += Msg(Role.Note, denied.toString())
            }
        }
    }

    /** "Read src/auth.ts": the tool and the one thing it was pointed at. */
    internal fun toolLine(block: JSONObject): String {
        val input = block.optJSONObject("input")
        val target = listOf("file_path", "path", "command", "pattern", "url", "query", "description")
            .firstNotNullOfOrNull { key -> input?.optString(key)?.takeIf { it.isNotBlank() } }
        return listOfNotNull(block.optString("name"), target?.lineSequence()?.first()?.take(120)).joinToString(" ")
    }

    private fun remember(ctx: Context, talk: Talk) {
        History.record(
            ctx,
            ChatRecord(talk.id, talk.title, talk.account.cli.id, talk.account.id, talk.project.id, System.currentTimeMillis(), chat = true),
        )
    }

    // What the screen showed, so that it can be shown again. The conversation itself is the CLI's.
    internal fun folder(ctx: Context) = File(ctx.filesDir, "chats").apply { mkdirs() }

    private fun file(ctx: Context, id: String) = File(folder(ctx), "$id.json")

    /** The files of the conversations, one thing at a time and in order, off the main thread. */
    private val disk = Executors.newSingleThreadExecutor()

    private const val SAVE_EVERY_MS = 2_000L

    /** While an answer arrives. The end of the turn saves whatever this leaves out. */
    private fun saveNowAndThen(ctx: Context, talk: Talk) {
        if (SystemClock.elapsedRealtime() - talk.savedAt >= SAVE_EVERY_MS) save(ctx, talk)
    }

    private fun save(ctx: Context, talk: Talk) {
        talk.savedAt = SystemClock.elapsedRealtime()
        val copy = TalkCopy(talk.started, talk.messages.map { it.role to it.text }, talk.choice, talk.queue.toList(), talk.thread)
        val target = file(ctx, talk.id)
        disk.execute {
            try {
                // Written aside and then put in place: an app ended here leaves the last whole copy.
                val aside = File(target.path + ".new")
                aside.writeText(copy.write())
                if (!aside.renameTo(target)) aside.delete()
            } catch (_: Exception) {
                // The conversation goes on; only the copy for the screen is missing.
            }
        }
    }

    /** The copy kept of a conversation, as it is on disk; null when there is none. */
    internal fun copy(ctx: Context, id: String): TalkCopy? = try {
        TalkCopy.read(file(ctx, id).readText())
    } catch (_: Exception) {
        null
    }

    private fun load(ctx: Context, talk: Talk) {
        val source = file(ctx, talk.id)
        try {
            val copy = disk.submit(Callable { TalkCopy.read(source.readText()) }).get()
            copy.messages.forEach { (role, text) -> talk.messages += Msg(role, text) }
            talk.started = copy.started
            talk.choice = copy.choice
            talk.thread = copy.thread
            talk.queue += copy.queue
        } catch (_: Exception) {
            // Nothing saved for this one.
        }
    }

    fun forget(ctx: Context, id: String) {
        val target = file(ctx, id)
        disk.execute { target.delete() }
    }
}
