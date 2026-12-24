package dev.argos.spike

/**
 * Reads off a program's output whether it is at work or waits for the user.
 *
 * Claude Code and Codex say so in the title they give the terminal: a turning sign in
 * front of it while they work, another sign or none once they stop, be it because
 * the turn is over, to ask for a permission or to ask a question. A program that does
 * not do this can still ring the bell. Nothing is asked of the CLIs and none of their
 * settings is touched. Used by one thread.
 */
class TerminalSignals(private val bell: Boolean, private val on: (Signal) -> Unit) {
    enum class Signal { Working, Waiting }

    private enum class State { Text, Escape, Command, CommandEscape, Other, OtherEscape }

    private var state = State.Text
    private val command = java.io.ByteArrayOutputStream()
    private var working = false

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
                    if (bell) on(Signal.Waiting)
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
        if (!text.startsWith("0;") && !text.startsWith("2;")) return
        val first = text.drop(2).trimStart().firstOrNull()
        val now = first != null && (first in TURNING || first in BRAILLE)
        still = !bell && first != null && !now
        if (now == working) return
        working = now
        on(if (now) Signal.Working else Signal.Waiting)
    }

    private companion object {
        const val ESC = 0x1B
        const val BEL = 0x07
        const val CAN = 0x18
        const val SUB = 0x1A
        const val LIMIT = 512
        const val TURNING = "◐◑◒◓"
        val BRAILLE = '\u2800'..'\u28FF'
    }
}
