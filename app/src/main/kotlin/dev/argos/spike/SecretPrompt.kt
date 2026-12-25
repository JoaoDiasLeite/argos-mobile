package dev.argos.spike

/**
 * Which password a server's terminal is asking for, read off the end of what it
 * printed. The rules are those of the desktop Argos (`secret-prompt-pure.ts`).
 *
 * The text comes from the far side, so it is never enough on its own to hand a
 * password over: a file that ends in "[sudo] password for joao:" looks the same
 * as sudo does. It lights a button, or answers the one prompt a tap provoked.
 */
object SecretPrompt {
    enum class Kind { Login, Sudo }

    /** [ambiguous]: a bare "Password:", which says neither who asks nor for what. */
    class Match(val kind: Kind, val ambiguous: Boolean, val gateway: Boolean = false)

    /** How much of the output is kept. A prompt is one short line. */
    const val TAIL_MAX = 300

    private const val MAX_COLUMN = 1000

    /** The row the cursor was on before a [redraw]. */
    const val HERE = 1_000_000

    // OSC, CSI, the string escapes, then any other escape. An unfinished one at the
    // end of a read is left alone, and goes once the next read completes it.
    private val ESCAPES = Regex(
        "\\x1b\\][^\\x07\\x1b]*(?:\\x07|\\x1b\\\\)" +
            "|\\x1b\\[[0-?]*[ -/]*[@-~]" +
            "|\\x1b[PX^_][\\s\\S]*?\\x1b\\\\" +
            "|\\x1b[ -/]*[0-OQ-WYZ\\\\`a-~]",
    )

    // The other controls, but for tab, line feed, carriage return and escape.
    private val CONTROLS = Regex("[\\x00-\\x08\\x0b\\x0c\\x0e-\\x1a\\x1c-\\x1f\\x7f]")

    // Each is a whole line, so "New password:" and "(current) UNIX password:" are not prompts here.
    private val SUDO = Regex("^\\[sudo\\] (?:password for|palavra-passe para|senha para) [^\\s:]+:$", RegexOption.IGNORE_CASE)
    private val LOGIN = Regex("^([^\\s@']+)@([^\\s@']+)'s password:$", RegexOption.IGNORE_CASE)
    private val LOGIN_ASKED = Regex("^\\(([^\\s@'()]+)@([^\\s@'()]+)\\) (?:password|palavra-passe|senha):$", RegexOption.IGNORE_CASE)
    private val BARE = Regex("^(?:password|palavra-passe|senha):$", RegexOption.IGNORE_CASE)
    private val REFUSED = Regex("permission denied|try again|tente novamente|tente de novo", RegexOption.IGNORE_CASE)

    fun strip(text: String): String = text.replace(ESCAPES, "").replace(CONTROLS, "")

    /** The tail once [chunk] arrived. Only the end of a large chunk is looked at. */
    fun append(tail: String, chunk: String): String {
        val window = TAIL_MAX * 4
        return strip(if (chunk.length > window) chunk.takeLast(window) else tail + chunk).takeLast(TAIL_MAX)
    }

    /** The line the cursor is on, as the screen shows it. */
    fun lastLine(tail: String): String =
        tail.substringAfterLast('\n').substringBefore('\u001B').split('\r').lastOrNull { it.isNotBlank() }.orEmpty()

    /** Where a [redraw] left the cursor: what it wrote before it on that row, and the [rows] it wrote on. */
    class Redraw(val text: String, val column: Int, val row: Int, val rows: Set<Int>)

    /**
     * Reads [chunk] as a program that paints the screen by position, as tmux does, or
     * null when it is not one. tmux paints its status line, and at times every line,
     * under a prompt that is still waiting, and then puts the cursor back: what was
     * written last is not what the cursor is on. Anything not known here gives null.
     *
     * It may start by moving from where the cursor was, at column [from]: that row's
     * number is not known, so it and those under it count from [HERE].
     */
    fun redraw(chunk: String, from: Int = 1): Redraw? {
        val rows = HashMap<Int, StringBuilder>()
        var row = HERE
        var column = from
        fun line() = rows.getOrPut(row) { StringBuilder() }
        fun put(at: Int, char: Char) {
            val line = line()
            while (line.length < at) line.append(' ')
            line.setCharAt(at - 1, char)
        }
        var i = 0
        while (i < chunk.length) {
            val char = chunk[i]
            if (char != '\u001B') {
                i++
                when {
                    char == '\r' -> column = 1
                    char == '\n' -> row++
                    char == '\b' -> column = maxOf(1, column - 1)
                    char == '\t' -> return null
                    char < ' ' || char == '\u007F' -> Unit
                    column > MAX_COLUMN -> return null
                    else -> put(column++, char)
                }
                continue
            }
            val escape = ESCAPES.find(chunk, i)?.takeIf { it.range.first == i }?.value ?: return null
            i += escape.length
            if (!escape.startsWith("\u001B[")) {
                if (escape[1] in "()]P=>") continue else return null
            }
            val body = escape.substring(2, escape.length - 1)
            val numbers = body.split(';').map { it.toIntOrNull() ?: 0 }
            val first = numbers[0]
            when (escape.last()) {
                'H', 'f' -> {
                    row = maxOf(1, first)
                    column = maxOf(1, numbers.getOrElse(1) { 1 })
                }
                'd' -> row = maxOf(1, first)
                'G' -> column = maxOf(1, first)
                'C' -> column += maxOf(1, first)
                'D' -> column = maxOf(1, column - maxOf(1, first))
                // Setting the scrolling region sends the cursor home.
                'r' -> {
                    row = 1
                    column = 1
                }
                'K' -> {
                    if (column > MAX_COLUMN) return null
                    if (first != 1) line().setLength(minOf(line().length, column - 1))
                    if (first != 0) for (at in 1..column) put(at, ' ')
                }
                'X' -> {
                    if (column + first > MAX_COLUMN) return null
                    for (at in column until column + maxOf(1, first)) put(at, ' ')
                }
                'm', 'h', 'l', 'q' -> Unit
                else -> return null
            }
        }
        if (row >= HERE) return null
        return Redraw(rows[row]?.toString().orEmpty().take(column - 1), column, row, rows.keys)
    }

    /**
     * The prompt [tail] ends on, or null. A login prompt counts only when it names
     * [user] and [host]: one from an ssh to another machine, made inside this
     * session, must not be offered this server's password.
     */
    fun match(tail: String, user: String, host: String): Match? {
        val line = lastLine(tail).trim()
        if (!line.endsWith(':')) return null
        if (SUDO.matches(line)) return Match(Kind.Sudo, ambiguous = false)
        (LOGIN.find(line) ?: LOGIN_ASKED.find(line))?.let { found ->
            val mine = found.groupValues[1].equals(user, ignoreCase = true) && bare(found.groupValues[2]) == bare(host)
            return if (mine) Match(Kind.Login, ambiguous = false) else null
        }
        return if (BARE.matches(line)) Match(Kind.Sudo, ambiguous = true) else null
    }

    /** Whether the far side said no to what it was last given. */
    fun refused(tail: String): Boolean = REFUSED.containsMatchIn(tail)

    /** "[::1]:2222", as ssh writes some addresses, down to the address. */
    private fun bare(host: String): String =
        (if (host.startsWith("[")) host.drop(1).substringBefore(']') else host).lowercase()
}

/** What is saved for a server. Read when a prompt needs it, and not held on to. */
interface SecretSource {
    fun login(): String?
    fun elevation(): String?
    fun elevateCommand(): String
}

/**
 * Types the saved passwords of one server into its terminal:
 *  - the login, by itself, once, in the first minute, and only on a server whose
 *    key ssh already knew: on the first connection nothing says who is asking;
 *  - what the Password button asks for ([send]);
 *  - the password sudo asks for right after the Elevate button ([elevate]), once.
 *
 * Output arrives on the reader's thread and taps on the main one.
 */
class SecretResponder(
    private val user: String,
    private val host: String,
    /** The terminal runs a CLI on the server: only the login is answered, nothing after it. */
    private val loginOnly: Boolean,
    private val source: SecretSource,
    private val write: (String) -> Unit,
    private val onHint: (SecretPrompt.Kind?) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
    /** The server this one is reached through, which may ask for a password of its own first. */
    private val gateway: Gateway? = null,
) {
    enum class Outcome { Sent, NoSecret, NoPrompt, Ignored }

    class Gateway(val user: String, val host: String, val login: () -> String?)

    private var gatewaySpent = false

    private val startedAt = now()
    private var tail = ""
    private var hint: SecretPrompt.Kind? = null
    private var loginSpent = false
    private var newHost = false
    private var elevateUntil = 0L
    private var lastWrite: Long? = null
    private var noPromptAt: Long? = null

    /** Something saved was typed here: a prompt that follows a refusal means it is wrong. */
    private var savedTyped = false

    /** The start of a redraw that has not all arrived, with the cursor still hidden. */
    private var held = ""
    private var heldAt = 0L

    private fun matched(): SecretPrompt.Match? = SecretPrompt.match(tail, user, host)
        ?: gateway?.let { SecretPrompt.match(tail, it.user, it.host) }
            ?.takeIf { it.kind == SecretPrompt.Kind.Login }
            ?.let { SecretPrompt.Match(it.kind, it.ambiguous, gateway = true) }

    /** The login password [match] asks for: the gateway's never goes to the server, nor the other way round. */
    private fun loginFor(match: SecretPrompt.Match): String? = if (match.gateway) gateway?.login?.invoke() else source.login()

    private fun current(): SecretPrompt.Match? =
        matched()?.takeIf { held.isEmpty() || now() - heldAt < HOLD_MS }?.takeIf { !loginOnly || it.kind == SecretPrompt.Kind.Login }

    @Synchronized
    fun output(text: String) {
        val all = held + text
        held = ""
        // A redraw hides the cursor first. What came before it is read on its own.
        val hidden = all.lastIndexOf(HIDE_CURSOR)
        if (hidden > 0) read(all.substring(0, hidden))
        val rest = if (hidden > 0) all.substring(hidden) else all
        if (hidden >= 0 && !ended(rest) && rest.length < HOLD_MAX && current() != null) {
            if (all.length == text.length) heldAt = now()
            held = rest
            return
        }
        read(rest)
    }

    /** Whether a redraw is whole: the cursor shown again, and put in its place. */
    private fun ended(redraw: String): Boolean {
        val shown = redraw.lastIndexOf(SHOW_CURSOR)
        return shown >= 0 && !UNFINISHED.matches(redraw.substring(shown + SHOW_CURSOR.length))
    }

    private fun read(text: String) {
        val column = SecretPrompt.lastLine(tail).length + 1
        val redraw = SecretPrompt.redraw(text, column)
        if (redraw == null) {
            tail = SecretPrompt.append(tail, text)
        } else {
            // Written elsewhere, on one line at most, and the cursor put back after the prompt.
            val aside = redraw.row !in redraw.rows && SecretPrompt.HERE !in redraw.rows &&
                redraw.rows.size <= 1 && redraw.column == column
            if (aside && current() != null) return
            // Right after an answer the prompt still on the screen is the old one.
            tail = SecretPrompt.append(tail, text + "\n" + if (tooSoon()) "" else redraw.text)
        }
        if (!loginSpent && tail.contains("Permanently added")) newHost = true
        val match = current()
        val spent = if (match?.gateway == true) gatewaySpent else loginSpent
        if (match?.kind == SecretPrompt.Kind.Login && !spent && !newHost && now() - startedAt <= LOGIN_WINDOW_MS) {
            val secret = loginFor(match)
            if (secret != null) {
                if (match.gateway) gatewaySpent = true else loginSpent = true
                return put(secret + "\r", saved = true)
            }
        }
        if (match?.kind == SecretPrompt.Kind.Sudo && now() < elevateUntil) {
            elevateUntil = 0
            val secret = source.elevation()
            if (secret != null) return put(secret + "\r", saved = true)
        }
        light(match?.takeIf { !it.ambiguous }?.kind)
    }

    /**
     * The Password button. With no clear prompt it answers [Outcome.NoPrompt], and
     * [force] is taken only shortly after that, once the user said yes. What is
     * forced goes without Enter: at a shell it can still be erased, and is not run.
     */
    @Synchronized
    fun send(force: Boolean = false): Outcome {
        if (tooSoon()) return Outcome.Ignored
        val match = current()
        if (match != null && !match.ambiguous) {
            if (savedTyped && SecretPrompt.refused(tail)) return Outcome.NoSecret
            val secret = (if (match.kind == SecretPrompt.Kind.Login) loginFor(match) else source.elevation())
                ?: return Outcome.NoSecret
            put(secret + "\r", saved = true)
            return Outcome.Sent
        }
        if (loginOnly) return Outcome.Ignored
        val secret = source.elevation() ?: source.login() ?: return Outcome.NoSecret
        val asked = noPromptAt
        if (!force || asked == null || now() - asked > FORCE_WINDOW_MS) {
            noPromptAt = if (force) null else now()
            return Outcome.NoPrompt
        }
        put(secret, saved = true)
        return Outcome.Sent
    }

    /** A password the user just wrote in the sheet. Enter follows only at a clear prompt. */
    @Synchronized
    fun sendTyped(text: String) {
        if (text.isEmpty()) return
        val match = current()
        put(if (match != null && !match.ambiguous) text + "\r" else text, saved = false)
    }

    /** What the terminal clearly asks for now, or null. */
    @Synchronized
    fun asking(): SecretPrompt.Kind? = current()?.takeIf { !it.ambiguous }?.kind

    /** Whether it is the gateway that asks, and not the server. */
    @Synchronized
    fun gatewayAsks(): Boolean = current()?.gateway == true

    /** The Elevate button: types the server's command and answers the prompt it brings. */
    @Synchronized
    fun elevate(): Outcome {
        // At a password prompt the command would be taken for the password.
        if (loginOnly || tooSoon() || current() != null) return Outcome.Ignored
        put(source.elevateCommand() + "\r", saved = false)
        if (source.elevation() != null) elevateUntil = now() + ELEVATE_WINDOW_MS
        return Outcome.Sent
    }

    /** The user took over: nothing is answered without a tap from here on. */
    @Synchronized
    fun userTyped() {
        loginSpent = true
        gatewaySpent = true
        elevateUntil = 0
    }

    private fun tooSoon(): Boolean = lastWrite?.let { now() - it < MIN_INTERVAL_MS } ?: false

    /** Writes, and forgets the prompt: the next answer needs a new one. */
    private fun put(text: String, saved: Boolean) {
        write(text)
        lastWrite = now()
        noPromptAt = null
        savedTyped = saved
        tail = ""
        light(null)
    }

    private fun light(kind: SecretPrompt.Kind?) {
        if (hint == kind) return
        hint = kind
        onHint(kind)
    }

    companion object {
        const val LOGIN_WINDOW_MS = 60_000L
        const val ELEVATE_WINDOW_MS = 8_000L
        const val FORCE_WINDOW_MS = 15_000L
        const val MIN_INTERVAL_MS = 1_000L

        private const val HIDE_CURSOR = "\u001B[?25l"
        private const val SHOW_CURSOR = "\u001B[?25h"
        private val UNFINISHED = Regex("(?:\\x1b(?:\\[[0-9;]*)?)?")
        private const val HOLD_MS = 1_000L
        private const val HOLD_MAX = 32_768
    }
}
