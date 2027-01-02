package dev.argos.spike

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.Reader
import java.time.Instant
import java.util.zip.GZIPInputStream

/**
 * The Claude Code conversations of a `.argos` file. The desktop keeps none of its own:
 * a conversation is the CLI's transcript, one file per session in the account's folder,
 * and to go on with it here the file has to be in the same place of the phone's account.
 * That is the one thing Argos writes in an account's folder, only when asked, only under
 * `projects/`, and never over a file that is there. What [Transcripts] reads there is another matter.
 */
object DesktopChats {
    /** A project of the desktop with Claude Code conversations. [index] is how its files name it. */
    class Origin(val index: Int, val name: String, val chats: Int)

    /** One conversation, ready to be written: what the CLI resumes, and what the screen shows. */
    class Read(val transcript: String, val messages: List<Pair<Role, String>>, val title: String, val lastUsed: Long)

    /** A transcript longer than this is left behind: it would not fit in the phone's memory while it is read. */
    private const val LINE_LIMIT = 24 * 1024 * 1024
    private const val SMALL_LIMIT = 8 * 1024 * 1024
    private const val SHOWN = 300
    private const val TITLE = 60
    private val FILE = Regex("^\\{\"type\":\"file\",\"project\":(\\d+),\"rel\":\"([^\"\\\\]*)\"")

    /** The lines of a file, one at a time, without ever holding one that is too long. */
    class Lines(private val reader: Reader) {
        private val buffer = CharArray(1 shl 16)
        private var at = 0
        private var end = 0

        /** The start of the line is passed to [limit], which says how much of it is wanted. Null at the end. */
        fun next(limit: (String) -> Int): String? {
            val out = StringBuilder()
            var most = -1
            var any = false
            while (true) {
                if (at == end) {
                    end = reader.read(buffer).coerceAtLeast(0)
                    at = 0
                    if (end == 0) return if (any) cut(out, most, limit) else null
                }
                any = true
                var stop = at
                while (stop < end && buffer[stop] != '\n') stop++
                // One character past the limit is enough to know that the line does not fit.
                val room = (if (most < 0) HEAD else most + 1) - out.length
                val taken = minOf(stop - at, room.coerceAtLeast(0))
                out.append(buffer, at, taken)
                if (most < 0 && (out.length >= HEAD || stop < end)) {
                    most = limit(out.toString())
                    out.append(buffer, at + taken, minOf(stop - at - taken, (most + 1 - out.length).coerceAtLeast(0)))
                }
                at = stop
                if (at < end) {
                    at++
                    return cut(out, most, limit)
                }
            }
        }

        /** An empty text stands for a line that was not wanted, or not whole. */
        private fun cut(out: StringBuilder, most: Int, limit: (String) -> Int): String =
            if (out.length > (if (most < 0) limit(out.toString()) else most)) "" else out.toString()

        private companion object {
            const val HEAD = 400
        }
    }

    /** The projects with conversations in what is left of the file, after its profile line. */
    fun origins(lines: Lines): List<Origin> {
        val out = mutableListOf<Origin>()
        while (true) {
            val line = lines.next { if (it.startsWith("{\"type\":\"project\"")) SMALL_LIMIT else 0 } ?: return out
            if (line.isNotEmpty()) origin(line)?.let { out += it }
        }
    }

    private fun origin(line: String): Origin? = try {
        val json = JSONObject(line)
        val name = json.optString("realPath").split('/', '\\').lastOrNull { it.isNotBlank() }.orEmpty()
            .filter { !it.isISOControl() }.trim().take(80)
        val count = json.optInt("transcripts")
        if (json.optString("provider") != "claude" || count <= 0 || name.isEmpty()) null else Origin(json.getInt("index"), name, count)
    } catch (_: JSONException) {
        null
    }

    /** The names the desktop gave its chats, by the session each one is. */
    private fun names(line: String, into: MutableMap<String, String>) {
        try {
            val record = JSONObject(line).optJSONObject("record") ?: return
            val name = record.optString("name").filter { !it.isISOControl() }.trim().take(TITLE)
            if (name.isEmpty()) return
            for (key in listOf("claudeSessionId", "terminalSessionId")) {
                record.optString(key).takeIf(BackupFile.CHAT_ID::matches)?.let { into[it] = name }
            }
        } catch (_: JSONException) {
        }
    }

    /** How Claude Code names the folder of a project, from its path. */
    fun folderName(path: String): String = path.replace(Regex("[^a-zA-Z0-9]"), "-")

    /**
     * A transcript of another computer, as this one's: only the entries that make up the
     * conversation, each saying it happened in [folder]. Paths inside what was said stay as
     * they were. Null when nothing was said in it.
     */
    fun read(text: String, folder: String): Read? {
        val out = StringBuilder(text.length)
        val messages = mutableListOf<Pair<Role, String>>()
        var title = ""
        var last = 0L
        for (line in text.lineSequence()) {
            if (line.isBlank()) continue
            val entry = try {
                JSONObject(line)
            } catch (_: JSONException) {
                continue
            }
            when (entry.optString("type")) {
                "custom-title" -> entry.optString("customTitle").takeIf { it.isNotBlank() }?.let { title = it }
                "ai-title" -> if (title.isEmpty()) title = entry.optString("aiTitle")
            }
            // What has no name in the chain is the CLI's own bookkeeping of the other computer.
            if (entry.optString("uuid").isEmpty()) continue
            if (entry.has("cwd")) entry.put("cwd", folder)
            out.append(plain(entry.toString())).append('\n')
            try {
                last = maxOf(last, Instant.parse(entry.optString("timestamp")).toEpochMilli())
            } catch (_: java.time.format.DateTimeParseException) {
            }
            if (!entry.optBoolean("isSidechain") && !entry.optBoolean("isMeta")) messages += said(entry)
        }
        if (messages.none { it.first == Role.User }) return null
        val first = messages.first { it.first == Role.User }.second.lineSequence().first { it.isNotBlank() }
        val name = title.ifBlank { first }.filter { !it.isISOControl() }.trim().take(TITLE)
        return Read(out.toString(), messages.takeLast(SHOWN), name, last)
    }

    /** Android writes "/" as "\/", which is as good JSON, but not how the CLI writes and may look for it. */
    internal fun plain(json: String): String {
        if ("\\/" !in json) return json
        val out = StringBuilder(json.length)
        var i = 0
        while (i < json.length) {
            if (json[i] == '\\' && i + 1 < json.length) {
                if (json[i + 1] != '/') out.append('\\')
                out.append(json[i + 1])
                i += 2
            } else {
                out.append(json[i++])
            }
        }
        return out.toString()
    }

    internal fun said(entry: JSONObject): List<Pair<Role, String>> {
        val type = entry.optString("type")
        if (type != "user" && type != "assistant") return emptyList()
        val content = entry.optJSONObject("message")?.opt("content")
        val role = if (type == "user") Role.User else Role.Assistant
        return when (content) {
            is String -> listOf(role to content)
            is JSONArray -> (0 until content.length()).mapNotNull(content::optJSONObject).mapNotNull { block ->
                when (block.optString("type")) {
                    "text" -> role to block.optString("text")
                    "tool_use" -> Role.Tool to Chats.toolLine(block)
                    else -> null
                }
            }
            else -> emptyList()
        }.filter { (who, text) ->
            // A user entry that opens with a mark is the CLI's: a slash command, its output, a reminder.
            text.isNotBlank() && !(who == Role.User && text.trimStart().startsWith("<"))
        }
    }

    class Brought(val chats: Int, val left: Int)

    /** Brings the conversations of the projects in [chosen] to [account]. Off the main thread; [then] on it. */
    fun bring(ctx: Context, open: () -> InputStream?, chosen: List<Origin>, account: Account): Brought {
        val projects = java.util.concurrent.FutureTask {
            chosen.associate { origin ->
                origin.index to (Projects.list.firstOrNull { it.name.equals(origin.name, ignoreCase = true) } ?: Projects.add(ctx, origin.name))
            }
        }
        Background.main { projects.run() }
        val places = projects.get()
        val root = File(ctx.filesDir, "rootfs").canonicalFile
        val names = mutableMapOf<String, String>()
        val records = mutableListOf<ChatRecord>()
        var left = 0
        val room = (History.LIMIT - History.list.size).coerceAtLeast(0)
        val stream = open() ?: throw java.io.IOException("no input")
        stream.use { raw ->
            val lines = Lines(GZIPInputStream(raw).reader(Charsets.UTF_8))
            while (true) {
                var wanted: Pair<Project, String>? = null
                val line = lines.next { head ->
                    val file = FILE.find(head)
                    val project = file?.let { places[it.groupValues[1].toIntOrNull()] }
                    val id = file?.groupValues?.get(2)?.removeSuffix(".jsonl")
                    when {
                        head.startsWith("{\"type\":\"chat\"") -> SMALL_LIMIT
                        // Only the conversations themselves: not what their helpers wrote, in folders of their own.
                        project == null || id == null || !file.groupValues[2].endsWith(".jsonl") || !BackupFile.CHAT_ID.matches(id) -> 0
                        else -> {
                            wanted = project to id.lowercase()
                            LINE_LIMIT
                        }
                    }
                } ?: break
                val (project, id) = wanted ?: run {
                    if (line.isNotEmpty()) names(line, names)
                    null
                } ?: continue
                val folder = File(root, "${account.dir}/projects/${folderName(project.path)}".trimStart('/'))
                val target = File(folder, "$id.jsonl")
                if (History.list.any { it.id == id }) continue
                val read = if (line.isEmpty() || records.size >= room) null else content(line)?.let { read(it, project.path) }
                if (read == null || !BackupFile.enter(root, folder) || !put(target, read.transcript)) {
                    left++
                    continue
                }
                File(Chats.folder(ctx), "$id.json").writeText(TalkCopy(true, read.messages).write())
                records += ChatRecord(
                    id, names[id] ?: read.title, account.cli.id, account.id, project.id,
                    if (read.lastUsed > 0) read.lastUsed else System.currentTimeMillis(), chat = true,
                )
            }
        }
        Background.main { History.restore(ctx, records) }
        return Brought(records.size, left)
    }

    private fun content(line: String): String? = try {
        JSONObject(line).takeIf { it.optString("encoding").isEmpty() }?.optString("text")
    } catch (_: JSONException) {
        null
    }

    /** False where something is there already, a link that leads nowhere included. */
    private fun put(target: File, text: String): Boolean = try {
        java.nio.file.Files.write(target.toPath(), text.toByteArray(), java.nio.file.StandardOpenOption.CREATE_NEW)
        true
    } catch (_: java.io.IOException) {
        false
    }
}
