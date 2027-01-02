package dev.argos.spike

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.LinkOption
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.concurrent.ConcurrentHashMap

/**
 * The conversations the CLIs keep of their own, whoever started them: a chat of Argos, or
 * a CLI started by hand. Each CLI writes what was said in a file per conversation, in the
 * folder of its account; those files are read here and nothing else in that folder is,
 * the sign-in least of all. Nothing is written.
 *
 * Checked with Claude Code 2.1.358 and Codex 0.180.0 against a made-up model. What is known
 * of Antigravity's files comes from the desktop Argos, and not from a run of it here.
 */
object Transcripts {
    /** A folder where a CLI keeps conversations: [dir] on the phone, [path] in the guest. */
    class Home(val cli: Cli, val accountId: String, val path: String, val dir: File)

    /** One conversation. [id] is the CLI's own name for it, which it is resumed by. */
    class Found(
        val id: String,
        val cli: Cli,
        val accountId: String,
        /** The folder it ran in, in the guest. */
        val folder: String,
        val title: String,
        /** The first line the user wrote: what Argos calls a chat that got no other name. */
        val opening: String,
        val lastUsed: Long,
        /** When its file was last written to. */
        val written: Long,
        val source: Source,
    )

    /** Where what was said is read from. */
    class Source(val cli: Cli, val file: File?, val prompts: List<String> = emptyList())

    /** A terminal at work: what it writes meanwhile is its own, and not a conversation to open twice. */
    class Live(val accountId: String, val cli: Cli, val folder: String?, val since: Long)

    private const val LINE = 2 * 1024 * 1024
    private const val TAIL = 128 * 1024
    private const val TITLE = 60

    /** How far into a file a title is looked for, once the first message was found. */
    private const val TITLE_WITHIN = 80
    private val ROLLOUT = Regex("^rollout-\\d{4}-\\d{2}-\\d{2}T\\d{2}-\\d{2}-\\d{2}-([0-9a-fA-F-]{36})\\.jsonl$")
    private val STAMP = Regex("\"timestamp\":\"([^\"\\\\]{10,40})\"")
    private val INJECTED = Regex("^\\s*<([a-zA-Z][a-zA-Z0-9_ -]*)>[\\s\\S]*?</\\1>\\s*")

    private class Facts(val folder: String, val title: String, val opening: String, val lastUsed: Long)
    private class Kept(val written: Long, val size: Long, val facts: Facts?)

    /** What was read of each file, for as long as the file stays as it was. */
    private val known = ConcurrentHashMap<String, Kept>()

    /** The conversations of [home]. Off the main thread. */
    fun of(home: Home): List<Found> = when (home.cli) {
        Cli.CLAUDE -> folders(File(home.dir, "projects")).flatMap(::files).mapNotNull { file ->
            val id = file.name.removeSuffix(".jsonl")
            if (!file.name.endsWith(".jsonl") || !BackupFile.CHAT_ID.matches(id)) null else found(home, id, file)
        }
        Cli.CODEX -> {
            val names = names(File(home.dir, "session_index.jsonl"))
            rollouts(home.dir).mapNotNull { (id, file) -> found(home, id, file, names[id]) }
        }
        Cli.GEMINI -> antigravity(home)
    }

    /** Codex's files with the name each gives its conversation. They are in a folder per day. */
    fun rollouts(dir: File): List<Pair<String, File>> = folders(File(dir, "sessions")).flatMap(::folders).flatMap(::folders).flatMap(::files)
        .mapNotNull { file -> ROLLOUT.find(file.name)?.let { it.groupValues[1] to file } }

    // A link is never followed: what it leads to is not the CLI's own.
    private fun folders(dir: File): List<File> = dir.listFiles().orEmpty().filter { Files.isDirectory(it.toPath(), LinkOption.NOFOLLOW_LINKS) }
    private fun files(dir: File): List<File> = dir.listFiles().orEmpty().filter { Files.isRegularFile(it.toPath(), LinkOption.NOFOLLOW_LINKS) }

    private fun found(home: Home, id: String, file: File, name: String? = null): Found? {
        val facts = facts(home.cli, file) ?: return null
        return Found(id, home.cli, home.accountId, facts.folder, title(name.orEmpty()).ifEmpty { facts.title }, facts.opening, facts.lastUsed, file.lastModified(), Source(home.cli, file))
    }

    /** The names given to Codex's conversations, a line each time one is given: the last stands. */
    private fun names(file: File): Map<String, String> {
        val out = mutableMapOf<String, String>()
        try {
            if (file.isFile) {
                file.forEachLine { line ->
                    val entry = json(line)
                    val name = entry?.optString("thread_name").orEmpty()
                    if (entry != null && name.isNotBlank()) out[entry.optString("id")] = name
                }
            }
        } catch (_: java.io.IOException) {
            // Without them a conversation goes by its first words.
        }
        return out
    }

    /** The folder and the first line of a Codex conversation: enough to tell whose it is. */
    fun beginning(file: File): Pair<String, String>? = facts(Cli.CODEX, file)?.let { it.folder to it.opening }

    private fun facts(cli: Cli, file: File): Facts? {
        val written = file.lastModified()
        val size = file.length()
        known[file.path]?.let { if (it.written == written && it.size == size) return it.facts }
        val facts = try {
            read(cli, file, written)
        } catch (_: java.io.IOException) {
            return null
        }
        known[file.path] = Kept(written, size, facts)
        return facts
    }

    /** Null when nothing was said, or when another conversation started this one. */
    private fun read(cli: Cli, file: File, written: Long): Facts? {
        var folder = ""
        val title = Name()
        var opening = ""
        file.reader().use { reader ->
            val lines = DesktopChats.Lines(reader)
            var after = 0
            while (true) {
                val line = lines.next { LINE } ?: break
                if (opening.isNotEmpty() && (title.any || cli != Cli.CLAUDE || ++after > TITLE_WITHIN)) break
                val entry = json(line) ?: continue
                if (folder.isEmpty()) {
                    val meta = if (cli == Cli.CODEX) entry.optJSONObject("payload") else entry
                    if (cli == Cli.CODEX && entry.optString("type") == "session_meta" && helper(meta)) return null
                    folder = meta?.optString("cwd").orEmpty()
                }
                title.hear(entry)
                if (opening.isEmpty()) {
                    opening = said(cli, entry).firstOrNull { it.first == Role.User }?.second?.let(::firstLine).orEmpty()
                }
            }
        }
        if (opening.isEmpty() || !folder.startsWith("/")) return null
        val tail = tail(file)
        // The name given last is the one that stands.
        tail.forEach { line -> if ("-title\"" in line) json(line)?.let(title::hear) }
        val last = tail.asReversed().firstNotNullOfOrNull { line -> STAMP.findAll(line).lastOrNull()?.let { time(it.groupValues[1]) } }
        return Facts(folder, title(title.best).ifEmpty { title(opening) }, opening, (last ?: written).coerceAtMost(written))
    }

    /** A conversation that Codex started by itself, to help in another. */
    private fun helper(meta: JSONObject?): Boolean = meta?.optJSONObject("source") != null || meta?.optString("thread_source") == "subagent"

    /** What Claude Code calls a conversation: the name the user gave it stands before its own. */
    private class Name {
        private var given = ""
        private var made = ""
        val best: String get() = given.ifBlank { made }
        val any: Boolean get() = best.isNotBlank()

        fun hear(entry: JSONObject) {
            when (entry.optString("type")) {
                "custom-title" -> given = entry.optString("customTitle")
                "ai-title" -> made = entry.optString("aiTitle")
            }
        }
    }

    /** The whole lines in the last part of the file. */
    private fun tail(file: File): List<String> = RandomAccessFile(file, "r").use { input ->
        val from = (input.length() - TAIL).coerceAtLeast(0)
        input.seek(from)
        val bytes = ByteArray((input.length() - from).toInt())
        input.readFully(bytes)
        String(bytes, Charsets.UTF_8).lines().drop(if (from > 0) 1 else 0)
    }

    private fun time(text: String): Long? = try {
        Instant.parse(text).toEpochMilli()
    } catch (_: DateTimeParseException) {
        null
    }

    private fun json(line: String): JSONObject? = if (line.isBlank()) {
        null
    } else {
        try {
            JSONObject(line)
        } catch (_: JSONException) {
            // The last line of a conversation that is being written may be half of one.
            null
        }
    }

    private fun firstLine(text: String): String = text.trim().lineSequence().first()

    private fun title(text: String): String = text.filter { !it.isISOControl() }.trim().take(TITLE).trim()

    /** What one entry of a file says, in the words of the two who talk. */
    internal fun said(cli: Cli, entry: JSONObject): List<Pair<Role, String>> = when (cli) {
        Cli.CLAUDE -> if (entry.optBoolean("isSidechain") || entry.optBoolean("isMeta")) emptyList() else DesktopChats.said(entry)
        Cli.CODEX -> codex(entry)
        Cli.GEMINI -> {
            val text = entry.optString("content")
            when (entry.optString("type")) {
                "USER_INPUT" -> listOf(Role.User to text.substringAfter("<USER_REQUEST>").substringBefore("</USER_REQUEST>").trim())
                "PLANNER_RESPONSE" -> listOf(Role.Assistant to text.trim())
                else -> emptyList()
            }.filter { it.second.isNotEmpty() }
        }
    }

    private fun codex(entry: JSONObject): List<Pair<Role, String>> {
        val message = entry.optJSONObject("payload")?.takeIf { entry.optString("type") == "response_item" && it.optString("type") == "message" }
        val role = when (message?.optString("role")) {
            "user" -> Role.User
            "assistant" -> Role.Assistant
            else -> return emptyList()
        }
        val blocks = message.optJSONArray("content") ?: JSONArray()
        return (0 until blocks.length()).mapNotNull(blocks::optJSONObject).map { it.optString("text") }
            .map { if (role == Role.User) typed(it) else it.trim() }
            .filter { it.isNotEmpty() }.map { role to it }
    }

    /** Codex puts its own context in the user's mouth, each piece between marks of its name. */
    private fun typed(text: String): String {
        if (text.startsWith("# AGENTS.md instructions")) return ""
        var left = text
        while (true) {
            val mark = INJECTED.find(left) ?: return left.trim()
            left = left.substring(mark.range.last + 1)
        }
    }

    /** What may be the same text written in another way in the file, where a line can only be told by reading it. */
    private val ESCAPED = charArrayOf('"', '\\', '<', '>', '&', '\'')

    /**
     * Gives [each] what was said, from the start, until it answers false. With [wanted], in the
     * plain letters of [Search], only the entries that may have it are looked at: most of a
     * file is what the tools answered. Off the main thread.
     */
    fun read(source: Source, wanted: String? = null, each: (Role, String) -> Boolean) {
        var any = false
        val filter = wanted?.takeIf { it.indexOfAny(ESCAPED) < 0 }
        try {
            source.file?.reader()?.use { reader ->
                val lines = DesktopChats.Lines(reader)
                while (true) {
                    val line = lines.next { LINE } ?: break
                    if (filter != null && !Search.has(line, filter)) {
                        // An empty stop, so that a long file can be left between two lines.
                        if (!each(Role.Note, "")) return
                        continue
                    }
                    val entry = json(line) ?: continue
                    for ((role, text) in said(source.cli, entry)) {
                        any = true
                        if (!each(role, text)) return
                    }
                }
            }
        } catch (_: java.io.IOException) {
            // Gone meanwhile, with its account perhaps.
        }
        if (!any) source.prompts.forEach { if (!each(Role.User, it)) return }
    }

    private class Prompt(val folder: String, val at: Long, val conversation: String, val text: String)

    /** How far the first prompt may be from the first second of its conversation, which says only the second. */
    private const val NEAR_MS = 2_000L

    /**
     * Antigravity says in no one place which folder a conversation ran in. Its list of prompts
     * has the folder and, from the second prompt on, the conversation; the first one belongs to
     * the conversation that began in that same second.
     */
    private fun antigravity(home: Home): List<Found> {
        val prompts = mutableListOf<Prompt>()
        try {
            val file = File(home.dir, "history.jsonl")
            if (!file.isFile) return emptyList()
            file.reader().use { reader ->
                val lines = DesktopChats.Lines(reader)
                while (true) {
                    val entry = json(lines.next { LINE } ?: break) ?: continue
                    val at = entry.optLong("timestamp")
                    val folder = entry.optString("workspace")
                    if (at > 0 && folder.startsWith("/")) prompts += Prompt(folder, at, entry.optString("conversationId"), entry.optString("display"))
                }
            }
        } catch (_: java.io.IOException) {
            return emptyList()
        }
        val loose = prompts.filter { it.conversation.isEmpty() }.toMutableList()
        return folders(File(home.dir, "brain")).filter { BackupFile.CHAT_ID.matches(it.name) }.map { brain ->
            val log = File(brain, ".system_generated/logs/transcript.jsonl").takeIf { Files.isRegularFile(it.toPath(), LinkOption.NOFOLLOW_LINKS) }
            Triple(brain, log, log?.let(::began))
        }.sortedBy { it.third ?: Long.MAX_VALUE }.mapNotNull { (brain, log, began) ->
            val first = began?.let { at -> loose.filter { kotlin.math.abs(it.at - at) <= NEAR_MS }.minByOrNull { kotlin.math.abs(it.at - at) } }
            if (first != null) loose -= first
            val own = (listOfNotNull(first) + prompts.filter { it.conversation == brain.name }).sortedBy { it.at }
            val opening = own.firstOrNull { it.text.isNotBlank() }?.text?.let(::firstLine) ?: return@mapNotNull null
            // A prompt that names the conversation is the better witness of its folder.
            val folder = own.firstOrNull { it.conversation.isNotEmpty() }?.folder ?: own.first().folder
            Found(
                brain.name, home.cli, home.accountId, folder, title(opening), opening, own.last().at,
                maxOf(own.last().at, log?.lastModified() ?: 0), Source(home.cli, log, own.map { it.text }),
            )
        }
    }

    private fun began(log: File): Long? = try {
        log.reader().use { reader -> DesktopChats.Lines(reader).next { LINE } }?.let(::json)?.optString("created_at")?.let(::time)
    } catch (_: java.io.IOException) {
        null
    }

    /**
     * [records] with the conversations of [found] that are not among them, the newest first and
     * no more than [limit] in all. One that Argos started without learning its name is known by
     * its first words, and learns it. [gone] are those the user took off the list.
     */
    fun merge(
        records: List<ChatRecord>,
        found: List<Found>,
        gone: Set<String>,
        claimed: Set<String>,
        live: List<Live>,
        projects: List<Project>,
        limit: Int,
    ): List<ChatRecord> {
        val out = records.toMutableList()
        val have = (records.map { it.id } + records.mapNotNull { it.conversation } + claimed).toMutableSet()
        val byId = records.indices.associateBy { records[it].conversation ?: records[it].id }
        for (one in found.sortedByDescending { it.lastUsed }) {
            val at = byId[one.id]
            if (at != null) {
                // Gone on with by hand since.
                if (one.lastUsed > out[at].lastUsed + 60_000) out[at] = out[at].copy(lastUsed = one.lastUsed)
                continue
            }
            if (one.id in have || one.id in gone) continue
            val held = live.any { it.accountId == one.accountId && it.cli == one.cli && (it.folder == null || it.folder == one.folder) && one.written >= it.since }
            if (held) continue
            val project = place(one.folder, projects)
            val nameless = if (one.cli == Cli.CLAUDE) {
                -1
            } else {
                out.indices.filter { i ->
                    val record = out[i]
                    record.conversation == null && !record.chat && record.cliId == one.cli.id && record.accountId == one.accountId &&
                        record.projectId == project.id && one.folder == (record.folder ?: project.path) && record.title == one.opening.take(48)
                }.minByOrNull { kotlin.math.abs(out[it].lastUsed - one.lastUsed) } ?: -1
            }
            have += one.id
            if (nameless >= 0) {
                out[nameless] = out[nameless].copy(conversation = one.id)
            } else if (out.size < limit) {
                out += ChatRecord(
                    one.id, one.title, one.cli.id, one.accountId, project.id, one.lastUsed,
                    conversation = one.id.takeIf { one.cli != Cli.CLAUDE },
                    folder = one.folder.takeIf { it != project.path },
                )
            }
        }
        return out.sortedByDescending { it.lastUsed }
    }

    /** The project whose folder holds [folder], the closest one; the one for everything else when none does. */
    internal fun place(folder: String, projects: List<Project>): Project =
        projects.filter { folder == it.path || folder.startsWith(it.path.trimEnd('/') + "/") }.maxByOrNull { it.path.length }
            ?: projects.firstOrNull { it.id == Projects.GENERAL_ID } ?: projects.first()
}
