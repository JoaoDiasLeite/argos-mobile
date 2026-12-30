package dev.argos.spike

/**
 * Reads off a program's output whether it is at work or waits for the user.
 *
 * The three CLIs report it outright, with what they wait for ("OSC 7501", the program
 * status protocol). Codex does so by itself; Claude Code and Antigravity ask first whether
 * the terminal takes such reports, and are told that it does through [answer]. A version too
 * old for that is known by its title: Claude Code and Codex put a turning sign in front of it
 * while they work, another or none once they stop. What does neither can still ring the bell.
 * None of the CLIs' settings is touched. Used by one thread.
 */
class TerminalSignals(private val bell: Boolean, private val on: (Signal) -> Unit) {
    enum class Signal {
        Working,

        /** It stopped, and does not say why; or it waits for a sign-in. */
        Waiting,

        /** It wants a yes or a no before it goes on. */
        Permission,
        Question,
        Done,
        Failed,

        /** At rest, with nothing new to say: what it asked, if anything, was called off. */
        Idle,
    }

    private enum class State { Text, Escape, Command, CommandEscape, Other, OtherEscape }

    /** Says something back to the program, as a terminal answers what it is asked. */
    var answer: (String) -> Unit = {}

    private var state = State.Text
    private val command = java.io.ByteArrayOutputStream()
    private var working = false

    /** The last state reported, with what it waits for. Once there is one, titles and bells say nothing more. */
    private var reported: String? = null

    /**
     * Whether the last title says that the program waits, from its start on. Claude Code
     * keeps moving something on its screen while it waits, so its output alone would never
     * tell. Of a program known by its bell only, this is not known, and stays false.
     */
    @Volatile
    var still = false
        private set

    fun output(bytes: ByteArray, count: Int) {
        for (i in 0 until count) read(bytes[i].toInt() and 0xFF)
    }

    private fun read(byte: Int) {
        state = when (state) {
            State.Text -> when (byte) {
                ESC -> State.Escape
                BEL -> {
                    if (bell && reported == null) on(Signal.Waiting)
                    State.Text
                }
                else -> State.Text
            }
            State.Escape -> when (byte) {
                ']'.code -> {
                    command.reset()
                    State.Command
                }
                // Other strings with an end of their own: what is in them is not for here.
                'P'.code, '_'.code, '^'.code, 'X'.code -> State.Other
                ESC -> State.Escape
                else -> State.Text
            }
            // An operating system command ends with a bell or with "ESC \".
            State.Command -> when (byte) {
                BEL -> {
                    title()
                    State.Text
                }
                ESC -> State.CommandEscape
                CAN, SUB -> State.Text
                else -> {
                    if (command.size() < LIMIT) command.write(byte)
                    State.Command
                }
            }
            State.CommandEscape -> {
                title()
                if (byte == '\\'.code) State.Text else {
                    state = State.Escape
                    read(byte)
                    state
                }
            }
            State.Other -> when (byte) {
                ESC -> State.OtherEscape
                CAN, SUB -> State.Text
                else -> State.Other
            }
            State.OtherEscape -> if (byte == '\\'.code) State.Text else State.Other
        }
    }

    /** "0;title" and "2;title" name the window; every other command is left alone. */
    private fun title() {
        val text = command.toString("UTF-8")
        if (text == REPORT + "?") return answer(TAKES)
        if (text.startsWith(REPORT)) return report(text.drop(REPORT.length))
        if (reported != null) return
        if (!text.startsWith("0;") && !text.startsWith("2;")) return
        val first = text.drop(2).trimStart().firstOrNull()
        val now = first != null && (first in TURNING || first in BRAILLE)
        still = !bell && first != null && !now
        if (now == working) return
        working = now
        on(if (now) Signal.Working else Signal.Waiting)
    }

    /**
     * "state=blocked:kind=question:msg=…". What is said in it, which can be the question itself,
     * only serves to tell one report from the next.
     */
    private fun report(text: String) {
        val said = text.split(':').associate { it.substringBefore('=') to it.substringAfter('=', "") }
        val state = said["state"] ?: return
        // One with a name of its own is about a task inside the program: that ends without the turn ending.
        if ("id" in said && state != "blocked") return
        val signal = when (state) {
            "working" -> Signal.Working
            "blocked" -> when (said["kind"]) {
                "permission" -> Signal.Permission
                "question" -> Signal.Question
                else -> Signal.Waiting
            }
            "done" -> Signal.Done
            "error" -> Signal.Failed
            "idle", "clear" -> Signal.Idle
            else -> return
        }
        still = signal != Signal.Working
        val now = if (state == "blocked") listOf(state, said["kind"], said["msg"]).joinToString(":") else state
        if (now == reported) return
        reported = now
        on(signal)
    }

    private companion object {
        const val REPORT = "7501;"
        const val TAKES = "\u001B]7501;?:states=idle,working,done,blocked,error:kinds=permission,question,auth\u001B\\"
        const val ESC = 0x1B
        const val BEL = 0x07
        const val CAN = 0x18
        const val SUB = 0x1A
        const val LIMIT = 512
        const val TURNING = "◐◑◒◓"
        val BRAILLE = '\u2800'..'\u28FF'
    }
}
