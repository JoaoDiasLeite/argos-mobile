package dev.argos.spike

import org.connectbot.terminal.VTermKey

/** One press sent to the terminal: a character or, without one, a key that is not a character. */
data class Stroke(val modifiers: Int, val char: Char? = null, val key: Int = 0)

/** What can stand in the key row of a chat, before the arrows. */
sealed interface RowKey {
    /** A shortcut of the CLI, called by what it does. */
    data class Action(
        /** The text on the key, as a string resource. */
        val name: Int,
        /** The shortcut as the CLI writes it, for who hears the screen. */
        val shortcut: String,
        val strokes: List<Stroke>,
        /** Sends the message being written, which then names a chat that has no name. */
        val sends: Boolean = false,
    ) : RowKey

    data class Symbol(val char: Char) : RowKey

    data object Ctrl : RowKey
    data object Alt : RowKey
    data object Esc : RowKey
    data object Tab : RowKey
    data object Attach : RowKey
    data object Paste : RowKey
}

/**
 * The keys each CLI is used with, the most used first: about four fit beside the
 * arrows and the rest is reached by scrolling. Read off the CLIs' own lists of
 * shortcuts (Claude Code 2.1.358, Codex 0.180.0, Antigravity 1.6.6); a CLI that
 * changes one needs it changed here.
 */
object AgentKeys {
    private val mode = RowKey.Action(R.string.agent_mode, "shift+tab", listOf(Stroke(MODIFIER_SHIFT, key = VTermKey.TAB)))

    private fun ctrl(name: Int, letter: Char) =
        RowKey.Action(name, "ctrl+$letter", listOf(Stroke(MODIFIER_CTRL, letter)))

    private val claude = listOf(
        // Its ctrl+enter reaches it as a plain enter from many terminals; this one always arrives.
        RowKey.Action(
            R.string.agent_send_now, "ctrl+x ctrl+s",
            listOf(Stroke(MODIFIER_CTRL, 'x'), Stroke(MODIFIER_CTRL, 's')), sends = true,
        ),
        RowKey.Esc,
        mode,
        RowKey.Ctrl,
        RowKey.Symbol('/'),
        RowKey.Attach,
        RowKey.Paste,
        ctrl(R.string.agent_details, 'o'),
        ctrl(R.string.agent_background, 'b'),
        RowKey.Action(R.string.agent_model, "alt+p", listOf(Stroke(MODIFIER_ALT, 'p'))),
        RowKey.Alt,
        RowKey.Tab,
        RowKey.Symbol('-'),
    )

    // Its enter already goes into the turn under way, and esc sends what waits at once: what
    // it lacks is the key that keeps a message for the next turn. That key also completes a
    // name being written, so it is not taken for the end of the message.
    private val codex = listOf(
        RowKey.Action(R.string.agent_queue, "tab", listOf(Stroke(0, key = VTermKey.TAB))),
        RowKey.Esc,
        mode,
        RowKey.Ctrl,
        RowKey.Symbol('/'),
        RowKey.Attach,
        RowKey.Paste,
        RowKey.Action(R.string.agent_edit_queued, "alt+up", listOf(Stroke(MODIFIER_ALT, key = VTermKey.UP))),
        ctrl(R.string.agent_history, 't'),
        RowKey.Alt,
        RowKey.Symbol('-'),
    )

    private val antigravity = listOf(
        // The opposite of its "Queued Messages" setting, which queues unless the user changed it.
        RowKey.Action(R.string.agent_send_now, "alt+m", listOf(Stroke(MODIFIER_ALT, 'm')), sends = true),
        RowKey.Esc,
        mode,
        RowKey.Alt,
        RowKey.Ctrl,
        RowKey.Symbol('/'),
        RowKey.Attach,
        RowKey.Paste,
        ctrl(R.string.agent_details, 'o'),
        ctrl(R.string.agent_review, 'r'),
        RowKey.Tab,
        RowKey.Symbol('-'),
    )

    fun of(cli: Cli): List<RowKey> = when (cli) {
        Cli.CLAUDE -> claude
        Cli.CODEX -> codex
        Cli.GEMINI -> antigravity
    }
}
