package dev.argos.spike

/**
 * Reads what ssh itself says in a server's terminal: that it does not know the
 * server and wants a yes, and why it gave up. The words are those of OpenSSH,
 * which speaks English whatever the phone does.
 */
class SshWatch {
    class KeyQuestion(val host: String, val type: String, val fingerprint: String)

    enum class Problem {
        Name, Timeout, Refused, NoRoute, KeyChanged, NotTrusted, KeyDenied, PasswordDenied, TooMany, Dropped, TooOld, NoCli, Gateway,
    }

    private var tail = ""

    /** The key the server showed when it was not the known one. */
    var shownKey: String? = null
        private set

    @Synchronized
    fun output(text: String) {
        tail = SecretPrompt.strip(tail + text.takeLast(MAX)).takeLast(MAX)
        CHANGED_KEY.find(tail)?.let { shownKey = it.groupValues[1].trimEnd('.') }
    }

    /** The question ssh waits on, only while it is the last thing on the screen. */
    @Synchronized
    fun question(): KeyQuestion? {
        if (!ASKS.containsMatchIn(tail)) return null
        val key = KEY.findAll(tail).lastOrNull() ?: return null
        val host = HOST.findAll(tail).lastOrNull()?.groupValues?.get(1).orEmpty()
        return KeyQuestion(host, key.groupValues[1], key.groupValues[2].trimEnd('.'))
    }

    /** Why the program ended with [status], as far as it can be told; null when it ended as programs do. */
    @Synchronized
    fun problem(status: Int): Problem? {
        if (status == 127) return Problem.NoCli
        if (status != 255) return null
        // What was said last weighs most: a gateway's failure is followed by that of the way through it.
        val end = tail.takeLast(1200)
        return RULES.firstOrNull { it.first.containsMatchIn(end) }?.second
    }

    private companion object {
        const val MAX = 4000
        val ASKS = Regex("\\(yes/no(?:/\\[fingerprint])?\\)\\?\\s*$")
        val KEY = Regex("([A-Z0-9-]+) key fingerprint is:?\\s+(SHA256:[A-Za-z0-9+/]+)")
        val HOST = Regex("authenticity of host '([^']+)'")
        val CHANGED_KEY = Regex("fingerprint for the [A-Z0-9-]+ key sent by the remote host is\\s+(SHA256:[A-Za-z0-9+/]+)")
        val RULES = listOf(
            Regex("REMOTE HOST IDENTIFICATION HAS CHANGED") to Problem.KeyChanged,
            Regex("Host key verification failed") to Problem.NotTrusted,
            Regex("Too many authentication failures") to Problem.TooMany,
            // The list in brackets is what the server takes, not what was tried: a password was if one was refused before.
            Regex("please try again[\\s\\S]*Permission denied \\(") to Problem.PasswordDenied,
            Regex("Permission denied \\(") to Problem.KeyDenied,
            Regex("Could not resolve hostname|Name does not resolve") to Problem.Name,
            Regex("(?:Connection|Operation) timed out|Timeout, server") to Problem.Timeout,
            Regex("Connection refused") to Problem.Refused,
            Regex("No route to host|Network (?:is )?unreachable") to Problem.NoRoute,
            Regex("no matching (?:host key type|key exchange method|cipher|MAC)", RegexOption.IGNORE_CASE) to Problem.TooOld,
            Regex("administratively prohibited|stdio forwarding failed") to Problem.Gateway,
            Regex("Connection (?:closed|reset)|closed by remote host|Broken pipe") to Problem.Dropped,
        )
    }
}
