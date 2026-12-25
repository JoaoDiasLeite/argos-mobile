package dev.argos.spike

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * The MCP servers of Claude Code, by its own commands: where they are written is in the
 * account's folder, which Argos does not open. Everything here is off the main thread.
 */
object Mcp {
    enum class State { Connected, Failed, SignIn, Approval, Other }

    /** [said] is the CLI's own word on it, for what this app has no word for. */
    class Entry(val name: String, val target: String, val state: State, val said: String)

    /** Every project of the account, or this one alone. As the CLI calls them. */
    enum class Scope(val flag: String) { Everywhere("user"), Here("local") }

    val NAME = Regex("[A-Za-z0-9_-]{1,64}")
    private val STATE = Regex("^(.*) - \\S+ ((?:Connected|Failed|Needs|Pending|Rejected|Disabled|Not checked).*)$")

    /** What `claude mcp list` prints: "name: address or command - mark state". */
    internal fun read(output: String): List<Entry> = output.lines().mapNotNull { line ->
        val at = line.indexOf(": ")
        if (at <= 0) return@mapNotNull null
        val found = STATE.find(line.substring(at + 2)) ?: return@mapNotNull null
        val said = found.groupValues[2]
        val state = when {
            said.startsWith("Connected") -> State.Connected
            said.startsWith("Failed") -> State.Failed
            said.startsWith("Needs") -> State.SignIn
            said.startsWith("Pending") -> State.Approval
            else -> State.Other
        }
        Entry(line.substring(0, at), found.groupValues[1], state, said)
    }

    /** What was typed, as words: apart at blanks, but for what is between quotes. */
    internal fun words(text: String): List<String> {
        val out = mutableListOf<String>()
        val word = StringBuilder()
        var open = false
        var quote: Char? = null
        for (char in text.trim()) {
            when {
                quote != null -> if (char == quote) quote = null else word.append(char)
                char == '"' || char == '\'' -> {
                    quote = char
                    open = true
                }
                char.isWhitespace() -> if (word.isNotEmpty() || open) {
                    out += word.toString()
                    word.setLength(0)
                    open = false
                }
                else -> word.append(char)
            }
        }
        if (word.isNotEmpty() || open) out += word.toString()
        return out
    }

    internal fun isAddress(target: String) = target.startsWith("https://") || target.startsWith("http://")

    /** The command that adds one: an address over HTTP, anything else a command to run on the phone. */
    internal fun addCommand(name: String, target: String, header: String, scope: Scope): String {
        val base = "claude mcp add -s ${scope.flag}"
        val clean = target.trim()
        if (!isAddress(clean)) return "$base ${Guest.quote(name)} -- " + words(clean).joinToString(" ", transform = Guest::quote)
        val with = if (header.isBlank()) "" else " -H " + Guest.quote(header.trim())
        return "$base -t http ${Guest.quote(name)} ${Guest.quote(clean)}$with"
    }

    private fun run(ctx: Context, account: Account, project: Project, command: String): Guest.Result {
        val folder = Guest.quote(project.path)
        return Guest(ctx).run("mkdir -p ${Guest.quote(account.dir)} $folder && cd $folder && $command", account.env, timeoutSec = 90)
    }

    /** Null when the CLI did not get to list them. It tries each one, which takes a while. */
    fun list(ctx: Context, account: Account, project: Project): List<Entry>? {
        val result = run(ctx, account, project, "claude mcp list")
        return if (result.code == 0) read(result.output) else null
    }

    /** What the CLI said against it, or null when it was added. */
    fun add(ctx: Context, account: Account, project: Project, name: String, target: String, header: String, scope: Scope): String? =
        failure(run(ctx, account, project, addCommand(name, target, header, scope)))

    fun remove(ctx: Context, account: Account, project: Project, name: String): String? =
        failure(run(ctx, account, project, "claude mcp remove " + Guest.quote(name)))

    private fun failure(result: Guest.Result): String? =
        if (result.code == 0) null else result.output.trim().lines().take(4).joinToString("\n").ifEmpty { "exit ${result.code}" }
}

/**
 * What Claude Code may do in a project without asking, and what it may not do at all: the
 * rules in the project's own `.claude` folder. Those of the account are its CLI's to show.
 */
object Rules {
    enum class Kind(val key: String) { Allow("allow"), Ask("ask"), Deny("deny") }

    /** [shared]: in the file that goes with the repository, and not in the one of this phone. */
    data class Rule(val kind: Kind, val text: String, val shared: Boolean)

    private const val MINE = "settings.local.json"
    private const val SHARED = "settings.json"
    private const val LIMIT = 1024L * 1024

    /** "Bash", "Bash(npm test *)", "WebFetch(domain:example.com)", "mcp__github". */
    private val SHAPE = Regex("[A-Za-z][A-Za-z0-9_*-]*(\\(.+\\))?")

    fun good(text: String) = SHAPE.matches(text.trim())

    private fun file(ctx: Context, project: Project, shared: Boolean): File? =
        GuestFiles.file(ctx, "${project.path}/.claude/" + if (shared) SHARED else MINE)

    internal fun read(text: String, shared: Boolean): List<Rule> {
        val all = JSONObject(text).optJSONObject("permissions") ?: return emptyList()
        return Kind.entries.flatMap { kind ->
            val list = all.optJSONArray(kind.key) ?: JSONArray()
            (0 until list.length()).map { list.optString(it) }.filter { it.isNotBlank() }.map { Rule(kind, it, shared) }
        }
    }

    /** The same file with [rule] in it, or out of it; everything else in it stays. */
    internal fun change(text: String, rule: Rule, there: Boolean): String {
        val json = if (text.isBlank()) JSONObject() else JSONObject(text)
        val all = json.optJSONObject("permissions") ?: JSONObject()
        val had = all.optJSONArray(rule.kind.key) ?: JSONArray()
        val kept = (0 until had.length()).map(had::get).filter { it != rule.text }
        all.put(rule.kind.key, JSONArray(if (there) kept + rule.text else kept))
        return json.put("permissions", all).toString(2).replace("\\/", "/") + "\n"
    }

    /** Null when a file is there and cannot be understood: it is then left alone. */
    fun list(ctx: Context, project: Project): List<Rule>? = try {
        listOf(false, true).flatMap { shared ->
            val file = file(ctx, project, shared)
            if (file == null || !file.isFile || file.length() > LIMIT) emptyList() else read(file.readText(), shared)
        }
    } catch (_: Exception) {
        null
    }

    fun set(ctx: Context, project: Project, rule: Rule, there: Boolean): Boolean = try {
        val file = file(ctx, project, rule.shared) ?: throw IOException("outside")
        val text = if (file.isFile) file.readText() else ""
        file.parentFile?.mkdirs()
        // Written beside it and then put in its place: Claude Code may be reading it.
        val fresh = File(file.path + ".new")
        fresh.writeText(change(text, rule, there))
        if (!fresh.renameTo(file)) throw IOException("rename")
        true
    } catch (_: Exception) {
        false
    }
}
