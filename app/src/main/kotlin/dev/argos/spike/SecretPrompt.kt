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
    class Match(val kind: Kind, val ambiguous: Boolean)

    /** How much of the output is kept. A prompt is one short line. */
    const val TAIL_MAX = 300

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
) {
    enum class Outcome { Sent, NoSecret, NoPrompt, Ignored }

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

    private fun current(): SecretPrompt.Match? =
        SecretPrompt.match(tail, user, host)?.takeIf { !loginOnly || it.kind == SecretPrompt.Kind.Login }

    @Synchronized
    fun output(text: String) {
        tail = SecretPrompt.append(tail, text)
        if (!loginSpent && tail.contains("Permanently added")) newHost = true
        val match = current()
        if (match?.kind == SecretPrompt.Kind.Login && !loginSpent && !newHost && now() - startedAt <= LOGIN_WINDOW_MS) {
            val secret = source.login()
            if (secret != null) {
                loginSpent = true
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
            val secret = (if (match.kind == SecretPrompt.Kind.Login) source.login() else source.elevation())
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
    }
}
