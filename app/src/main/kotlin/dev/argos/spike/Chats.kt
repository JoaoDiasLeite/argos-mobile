package dev.argos.spike

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.concurrent.thread

enum class Role { User, Assistant, Tool, Note, Error }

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

    /** Off: it only talks and reads. On: it may also change files in the project. */
    var canEdit by mutableStateOf(false)

    /** Whether the CLI already has this conversation, so the next message resumes it. */
    internal var started = false

    @Volatile
    internal var process: Process? = null

    val detail: String get() = listOf(account.cli.label, account.name, project.name).joinToString(" · ")
}

object Chats {
    val list = mutableStateListOf<Talk>()

    val busyCount: Int get() = list.count { it.busy }

    /** Which CLIs can be talked to this way. The others open in their terminal. */
    fun supports(cli: Cli) = cli == Cli.CLAUDE

    fun byId(id: String?): Talk? = list.firstOrNull { it.id == id }

    fun open(ctx: Context, account: Account, project: Project, prompt: String, title: String): Talk {
        val talk = Talk(UUID.randomUUID().toString(), title, account, project, System.currentTimeMillis())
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
        talk.started = talk.messages.any { it.role == Role.Assistant }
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
        KeepAlive.update(ctx.applicationContext)
    }

    fun stop(talk: Talk) {
        talk.process?.destroy()
    }

    /** Sends one message and reads the answer as it arrives. */
    fun send(ctx: Context, talk: Talk, text: String) {
        val prompt = text.trim()
        if (prompt.isEmpty() || talk.busy) return
        val app = ctx.applicationContext
        talk.messages += Msg(Role.User, prompt)
        talk.busy = true
        KeepAlive.update(app)
        remember(app, talk)

        val command = buildString {
            append("claude -p --output-format stream-json --verbose --include-partial-messages")
            append(" --permission-mode ").append(if (talk.canEdit) "acceptEdits" else "default")
            append(if (talk.started) " --resume " else " --session-id ").append(talk.id)
            append(' ').append(Guest.quote(prompt))
        }
        val guest = Guest(app)
        val cwd = Guest.quote(talk.project.path)
        val argv = guest.argv("mkdir -p ${Guest.quote(talk.account.dir)} $cwd && cd $cwd && $command")
        val env = guest.env(talk.account.env)

        thread(name = "chat-${talk.id.take(8)}") {
            val stray = ArrayDeque<String>()
            var code = -1
            try {
                val builder = ProcessBuilder(argv).redirectErrorStream(true)
                builder.environment().apply {
                    clear()
                    putAll(env)
                }
                val process = builder.start()
                talk.process = process
                process.outputStream.close()
                process.inputStream.bufferedReader().forEachLine { line ->
                    val event = if (line.startsWith("{")) {
                        try {
                            JSONObject(line)
                        } catch (_: Exception) {
                            null
                        }
                    } else {
                        null
                    }
                    if (event == null) {
                        if (line.isNotBlank()) {
                            stray.addLast(line)
                            if (stray.size > 8) stray.removeFirst()
                        }
                    } else {
                        Background.main { apply(talk, event) }
                    }
                }
                code = process.waitFor()
            } catch (e: Exception) {
                stray.addLast(e.toString())
            }
            talk.process = null
            Background.main {
                talk.messages.forEach { it.live = false }
                val answered = talk.messages.lastOrNull()?.role.let { it == Role.Assistant || it == Role.Error || it == Role.Note }
                if (code != 0 && !answered) {
                    talk.messages += Msg(Role.Error, stray.joinToString("\n").ifBlank { "exit $code" })
                }
                talk.busy = false
                save(app, talk)
                remember(app, talk)
                KeepAlive.update(app)
            }
        }
    }

    /** One line of the CLI's stream-json output, turned into what the screen shows. */
    private fun apply(talk: Talk, event: JSONObject) {
        when (event.optString("type")) {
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
    private fun toolLine(block: JSONObject): String {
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
    private fun file(ctx: Context, talk: Talk) = File(File(ctx.filesDir, "chats").apply { mkdirs() }, "${talk.id}.json")

    private fun save(ctx: Context, talk: Talk) {
        val array = JSONArray()
        talk.messages.takeLast(300).forEach { array.put(JSONObject().put("r", it.role.name).put("t", it.text)) }
        try {
            file(ctx, talk).writeText(array.toString())
        } catch (_: Exception) {
            // The conversation goes on; only the copy for the screen is missing.
        }
    }

    private fun load(ctx: Context, talk: Talk) {
        try {
            val array = JSONArray(file(ctx, talk).readText())
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                val role = Role.entries.firstOrNull { it.name == o.optString("r") } ?: continue
                talk.messages += Msg(role, o.optString("t"))
            }
        } catch (_: Exception) {
            // Nothing saved for this one.
        }
    }

    fun forget(ctx: Context, id: String) {
        File(File(ctx.filesDir, "chats"), "$id.json").delete()
    }
}
