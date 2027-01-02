package dev.argos.spike

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap

/**
 * The pages Claude Code published on claude.ai. Those made on this phone are read off the
 * CLI's own transcripts, which say the project and the chat; the rest of an account's are
 * asked of Claude Code itself, which costs one short message. No sign-in is read for this.
 *
 * A transcript and an answer are data: the only link that comes out of them is one of an
 * artifact on claude.ai, made again from its name.
 */
object Artifacts {
    const val GALLERY = "https://claude.ai/code/artifacts"

    /** Lets Claude Code publish when it is run once per message, where it does not by itself. Not in its documentation. */
    val ENV = mapOf("CLAUDE_CODE_ARTIFACT" to "1")

    data class Entry(
        /** "" when nothing ever named it. */
        val title: String,
        val url: String,
        /** When it was last written, in milliseconds; 0 when unknown. */
        val at: Long,
        /** Every name it goes by: the end of its link, and its id where that is another. */
        val ids: Set<String>,
        /** The conversation it was made in, and the CLI's name for the folder that ran in; null for one only the account knows of. */
        val session: String? = null,
        val folder: String? = null,
        val account: String? = null,
    )

    /** What an account answered, and when. */
    class Listing(val entries: List<Entry>, val at: Long)

    private val LINK = Regex("""https://claude\.ai/(code/)?artifact/([A-Za-z0-9_-]+)""")

    private fun JSONObject.text(key: String): String = opt(key) as? String ?: ""

    /** The link [value] is, whole; not one found inside something else. */
    private fun whole(value: String): MatchResult? =
        LINK.matchAt(value, 0)?.takeIf { it.range.last + 1 == value.length || value[it.range.last + 1] in "/?#" }

    private fun millis(text: String): Long = try {
        when {
            text.length == 10 -> LocalDate.parse(text).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            else -> OffsetDateTime.parse(text.replace(' ', 'T')).toInstant().toEpochMilli()
        }
    } catch (_: java.time.format.DateTimeParseException) {
        0
    }

    /** One of each, the newest first. What a newer one does not say is taken from the others. */
    fun merge(all: List<Entry>): List<Entry> {
        val rows = mutableListOf<Entry>()
        for (entry in all.sortedByDescending { it.at }) {
            val same = rows.filter { row -> row.ids.any { it in entry.ids } }
            val group = same + entry
            val made = group.firstOrNull { it.session != null }
            val one = group.first().copy(
                title = group.firstOrNull { it.title.isNotEmpty() }?.title.orEmpty(),
                ids = group.flatMap { it.ids }.toSet(),
                session = made?.session,
                folder = made?.folder,
                account = (made ?: group.first()).account,
            )
            val place = if (same.isEmpty()) rows.size else rows.indexOf(same.first())
            rows.removeAll(same)
            rows.add(place, one)
        }
        return rows
    }

    fun filter(all: List<Entry>, query: String, names: (Entry) -> List<String>): List<Entry> {
        val wanted = Search.plain(query.trim())
        return if (wanted.isEmpty()) all else all.filter { entry -> (names(entry) + entry.title).any { wanted in Search.plain(it) } }
    }

    // What was made on this phone.

    private val MCP_WRITES = Regex("""mcp__.*artifacts__(publish_version|publish_files|edit_version|create_from_type)""")

    /** Takes the entries of one transcript, in their order, and has what was published in them. */
    class Collector {
        /** The calls whose answer did not come yet, with the title each gave. */
        private val calls = mutableMapOf<String, String>()
        private val found = mutableListOf<Entry>()

        val entries: List<Entry> get() = merge(found)

        fun visit(entry: JSONObject) {
            val content = entry.optJSONObject("message")?.optJSONArray("content") ?: return
            for (i in 0 until content.length()) {
                val block = content.optJSONObject(i) ?: continue
                when (block.text("type")) {
                    "tool_use" -> {
                        val input = block.optJSONObject("input") ?: JSONObject()
                        if (writes(block.text("name"), input)) calls[block.text("id")] = input.text("title")
                    }
                    "tool_result" -> {
                        val title = calls.remove(block.text("tool_use_id")) ?: continue
                        if (block.opt("is_error") != true) record(entry, texts(block.opt("content")), title)
                    }
                }
            }
        }

        private fun writes(name: String, input: JSONObject): Boolean =
            if (name == "Artifact") input.text("action").let { it == "" || it == "publish" || it == "edit" } else MCP_WRITES.matches(name)

        private fun record(entry: JSONObject, texts: List<String>, title: String) {
            val meta = entry.optJSONObject("toolUseResult") ?: JSONObject()
            val json = texts.firstOrNull()?.let(::parse) as? JSONObject ?: JSONObject()
            // What the answer names as its link, before any other in it: one made from a type also links the type.
            val link = whole(meta.text("url")) ?: whole(json.text("url")) ?: texts.firstNotNullOfOrNull { LINK.find(it) } ?: return
            found += Entry(
                listOf(meta.text("title"), json.text("title"), title).firstOrNull { it.isNotBlank() }.orEmpty().trim(),
                link.value,
                millis(entry.text("timestamp")),
                setOf(link.groupValues[2], meta.text("artifact_id"), json.text("slug")) - "",
            )
        }
    }

    private fun parse(text: String): Any? = try {
        when (text.trimStart().firstOrNull()) {
            '{' -> JSONObject(text)
            '[' -> JSONArray(text)
            else -> null
        }
    } catch (_: JSONException) {
        null
    }

    private fun texts(content: Any?): List<String> = when (content) {
        is String -> listOf(content)
        is JSONArray -> (0 until content.length()).mapNotNull { content.optJSONObject(it) }.filter { it.text("type") == "text" }.map { it.text("text") }
        else -> emptyList()
    }

    private class Seen(val changed: Long, val size: Long, val entries: List<Entry>)

    /** What each transcript had, so that it is read again only once it grew. */
    private val seen = ConcurrentHashMap<String, Seen>()

    /** What the chats of this phone published: those of [project], or of every folder. Off the main thread. */
    fun made(ctx: Context, accounts: List<Account>, project: Project? = null): List<Entry> {
        // The last is where Claude Code keeps what it does when it is started by hand in a shell.
        val homes = accounts.filter { it.cli == Cli.CLAUDE }.map { it.id to it.dir } + (null to "/root/.claude")
        return merge(
            homes.flatMap { (account, dir) ->
                val root = GuestFiles.file(ctx, "$dir/projects")
                val folders = if (project != null) listOfNotNull(root?.let { File(it, DesktopChats.folderName(project.path)) }) else root?.listFiles().orEmpty().toList()
                folders.flatMap { folder ->
                    folder.listFiles().orEmpty().filter { it.name.endsWith(".jsonl") }.flatMap { read(it) }.map { it.copy(folder = folder.name, account = account) }
                }
            },
        )
    }

    private fun read(file: File): List<Entry> {
        val changed = file.lastModified()
        val size = file.length()
        seen[file.path]?.let { if (it.changed == changed && it.size == size) return it.entries }
        val collector = Collector()
        try {
            file.useLines { lines ->
                // Both the call and the link in its answer have the word; few other lines do.
                for (line in lines) {
                    if ("rtifact" in line) (parse(line) as? JSONObject)?.let(collector::visit)
                }
            }
        } catch (_: java.io.IOException) {
            return emptyList()
        }
        val session = file.name.removeSuffix(".jsonl")
        return collector.entries.map { it.copy(session = session) }.also { seen[file.path] = Seen(changed, size, it) }
    }

    // What the account has, wherever it was made.

    private const val MOST = 200

    /**
     * One message on the smallest model, which has this tool and no other and is ended after
     * it used it once. What is read is the tool's answer, not the model's.
     */
    internal const val COMMAND = "claude -p --model haiku --tools Artifact --max-turns 1 --strict-mcp-config --disable-slash-commands" +
        " --no-session-persistence --output-format stream-json --verbose --" +
        " 'Call the Artifact tool exactly once, with action \"list\", scope \"mine\" and limit $MOST. Do nothing else.'"

    sealed interface Answer {
        class Listed(val entries: List<Entry>) : Answer

        /** Claude Code has no such tool here: the plan, the organization or its version. */
        data object Unavailable : Answer

        class Failed(val why: String) : Answer
    }

    /** What the run of [COMMAND] came to. */
    fun answer(output: String): Answer {
        var said = ""
        for (line in output.lineSequence()) {
            val event = TalkTurn.event(line)
            if (event == null) {
                if (line.isNotBlank()) said = line.trim()
                continue
            }
            when (event.text("type")) {
                "system" -> {
                    val tools = event.optJSONArray("tools") ?: continue
                    if (event.text("subtype") == "init" && (0 until tools.length()).none { tools.opt(it) == "Artifact" }) return Answer.Unavailable
                }
                "user" -> {
                    val content = event.optJSONObject("message")?.optJSONArray("content") ?: continue
                    for (i in 0 until content.length()) {
                        val block = content.optJSONObject(i)?.takeIf { it.text("type") == "tool_result" } ?: continue
                        val texts = texts(block.opt("content"))
                        val whole = texts.joinToString("\n")
                        if (block.opt("is_error") == true) return Answer.Failed(whole.trim().take(SAID))
                        val entries = list(event.opt("tool_use_result"), texts)
                        // A list in a shape not known here is not the same as no artifacts.
                        return if (entries.isEmpty() && !NONE.containsMatchIn(whole)) Answer.Failed(whole.trim().take(SAID)) else Answer.Listed(entries)
                    }
                }
                "result" -> event.text("result").takeIf { it.isNotBlank() }?.let { said = it }
            }
        }
        return Answer.Failed(said.take(SAID))
    }

    private const val SAID = 300
    private val NONE = Regex("no artifacts|nothing", RegexOption.IGNORE_CASE)

    /** The tool's list, from its fields where it gives them and else from its lines. */
    internal fun list(fields: Any?, texts: List<String>): List<Entry> {
        val out = mutableListOf<Entry>()
        walk(fields, out)
        if (out.isEmpty()) texts.forEach { walk(parse(it), out) }
        if (out.isEmpty()) texts.forEach { lines(it, out) }
        return merge(out)
    }

    private fun walk(value: Any?, out: MutableList<Entry>) {
        when (value) {
            is JSONArray -> for (i in 0 until value.length()) walk(value.opt(i), out)
            is JSONObject -> {
                val link = whole(value.text("url"))
                if (link == null) {
                    value.keys().forEach { walk(value.opt(it), out) }
                    return
                }
                val at = value.keys().asSequence().filter { key -> WRITTEN.containsMatchIn(key) }.maxOfOrNull { key ->
                    when (val time = value.opt(key)) {
                        is String -> millis(time)
                        // Seconds or milliseconds: no artifact is from 1970.
                        is Number -> time.toLong().let { if (it < 100_000_000_000) it * 1000 else it }
                        else -> 0L
                    }
                } ?: 0
                out += Entry(
                    value.text("title").ifBlank { value.text("name") }.trim(), link.value, at,
                    setOf(link.groupValues[2], value.text("slug"), value.text("artifact_id")) - "",
                )
            }
        }
    }

    private val WRITTEN = Regex("updated|changed|modified", RegexOption.IGNORE_CASE)
    private const val DATE = """\d{4}-\d{2}-\d{2}(?:[T ]\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?(?:Z|[+-]\d{2}:\d{2}))?"""
    private val WHEN = Regex(DATE)
    private val ENDS_WITH_DATE = Regex("""[\s(\[,;·|–—-]*(?:last\s+)?(?:updated|changed|modified)?:?\s*$DATE[\s)\]]*$""", RegexOption.IGNORE_CASE)
    private val LABEL = Regex("(url|link)", RegexOption.IGNORE_CASE)
    private val MARKDOWN = Regex("""\[(.*)]\($""")
    private val BULLET = Regex("""^\s*(?:[-*•]|\d+[.)])\s+""")

    /** A row is a line with a link; its title is beside the link, or on the line over it. */
    private fun lines(text: String, out: MutableList<Entry>) {
        var over = ""
        for (line in text.lineSequence()) {
            val link = LINK.find(line)
            if (link == null) {
                if (line.isNotBlank()) over = line
                continue
            }
            val before = line.substring(0, link.range.first)
            val after = line.substring(link.range.last + 1)
            val beside = listOf(title(before, dated = WHEN.containsMatchIn(after)), title(after)).firstOrNull { it.isNotEmpty() }
            val row = if (beside != null) line else "$over $line"
            out += Entry(
                beside ?: title(over), link.value, WHEN.findAll(row).lastOrNull()?.let { millis(it.value) } ?: 0, setOf(link.groupValues[2]),
            )
            over = ""
        }
    }

    /** What is left of [text] without its marks and, unless the row is [dated] elsewhere, the date at its end. */
    private fun title(text: String, dated: Boolean = false): String {
        val bare = text.replace(BULLET, "").replace(MARKDOWN, "$1").let { if (dated) it else it.replace(ENDS_WITH_DATE, "") }
            .trim().trim(' ', '"', '*', '`', '|', '·', '–', '—', '-', ':', '(', '[', '<', '>')
            .removePrefix(")").trim()
        return if (LABEL.matches(bare)) "" else bare
    }

    private val listings = mutableStateMapOf<String, Listing>()
    private val asking = mutableStateListOf<String>()
    private val failures = mutableStateMapOf<String, Answer>()

    fun of(account: Account): Listing? = listings[account.id]

    fun reading(account: Account): Boolean = account.id in asking

    fun failure(account: Account): Answer? = failures[account.id]

    private const val DAY_MS = 24 * 3_600_000L

    /** Asks Claude Code for what [account] has; unless [force], only once a day, for it takes a little of the plan. Main thread. */
    fun ask(ctx: Context, account: Account, force: Boolean) {
        if (account.cli != Cli.CLAUDE || Accounts.auth[account.id] !is AuthState.SignedIn || account.id in asking) return
        if (!force && (account.id in failures || System.currentTimeMillis() - (listings[account.id]?.at ?: 0) < DAY_MS)) return
        val app = ctx.applicationContext
        asking += account.id
        Background.net.execute {
            val said = try {
                answer(Guest(app).run("mkdir -p /root/work && cd /root/work && $COMMAND", account.env + ENV, timeoutSec = 120).output)
            } catch (e: Exception) {
                Answer.Failed(e.toString())
            }
            Background.main {
                asking.remove(account.id)
                if (account !in Accounts.list || Accounts.auth[account.id] == AuthState.SignedOut) return@main
                if (said is Answer.Listed) {
                    failures.remove(account.id)
                    val listing = Listing(said.entries.map { it.copy(account = account.id) }, System.currentTimeMillis())
                    listings[account.id] = listing
                    prefs(app).edit().putString(account.id, write(listing)).apply()
                } else {
                    failures[account.id] = said
                }
            }
        }
    }

    fun load(ctx: Context) {
        prefs(ctx).all.forEach { (id, text) -> (text as? String)?.let { readListing(it, id) }?.let { listings[id] = it } }
    }

    fun forget(ctx: Context, account: Account) {
        listings.remove(account.id)
        failures.remove(account.id)
        prefs(ctx).edit().remove(account.id).apply()
    }

    internal fun write(listing: Listing): String {
        val list = JSONArray()
        listing.entries.forEach {
            list.put(JSONObject().put("title", it.title).put("url", it.url).put("at", it.at).put("ids", JSONArray(it.ids.toList())))
        }
        return JSONObject().put("at", listing.at).put("list", list).toString()
    }

    internal fun readListing(text: String, account: String): Listing? = try {
        val whole = JSONObject(text)
        val list = whole.getJSONArray("list")
        Listing(
            (0 until list.length()).mapNotNull { list.optJSONObject(it) }.mapNotNull { o ->
                val link = whole(o.text("url")) ?: return@mapNotNull null
                val ids = o.optJSONArray("ids")?.let { ids -> (0 until ids.length()).map(ids::optString) }.orEmpty()
                Entry(o.text("title"), link.value, o.optLong("at"), ids.toSet() + link.groupValues[2], account = account)
            },
            whole.optLong("at"),
        )
    } catch (_: JSONException) {
        null
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("artifacts", Context.MODE_PRIVATE)
}
