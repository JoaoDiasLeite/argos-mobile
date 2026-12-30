package dev.argos.spike

import dev.argos.spike.TerminalSignals.Signal
import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalSignalsTest {
    private val heard = mutableListOf<Signal>()

    private fun read(text: String, bell: Boolean = false, piece: Int = Int.MAX_VALUE): List<Signal> {
        heard.clear()
        val signals = TerminalSignals(bell) { heard += it }
        text.toByteArray().toList().chunked(piece).forEach { signals.output(it.toByteArray(), it.size) }
        return heard.toList()
    }

    private fun title(text: String) = "\u001B]0;$text\u0007"

    @Test
    fun followsATurnOfClaudeCode() {
        // As recorded: named, still, at work, at work under a new name, and still again.
        val turn = title("Claude Code") + title("✳ Claude Code") + "\u001B]8;;\u0007" + title("◐ Claude Code") +
            "text \u001B[1m" + title("◐ Novo") + title("◑ Novo") + title("✳ Novo") + title("✳ Outro")
        assertEquals(listOf(Signal.Working, Signal.Waiting), read(turn))
        // The same however the output is cut, in the middle of a letter too.
        for (piece in 1..7) assertEquals(listOf(Signal.Working, Signal.Waiting), read(turn, piece = piece))
    }

    @Test
    fun followsATurnOfCodex() {
        val turn = title("argos") + title("⠋ argos") + title("⠙ argos") + title("[ ! ] Action Required") +
            title("[ . ] Action Required") + title("⠹ argos") + title("argos")
        assertEquals(listOf(Signal.Working, Signal.Waiting, Signal.Working, Signal.Waiting), read(turn))
    }

    @Test
    fun takesTheOtherEndOfACommand() {
        assertEquals(listOf(Signal.Working, Signal.Waiting), read("\u001B]2;◐ a\u001B\\x\u001B]2;a\u001B\\"))
        // Cut short by the start of another.
        assertEquals(listOf(Signal.Working), read("\u001B]0;◐ a" + "\u001B]8;;\u0007"))
    }

    @Test
    fun aBellCountsOnlyWhereAskedForAndOnlyAlone() {
        assertEquals(listOf(Signal.Waiting), read("a\u0007b", bell = true))
        assertEquals(emptyList<Signal>(), read("a\u0007b"))
        assertEquals(emptyList<Signal>(), read(title("a") + "\u001BPx\u0007y\u001B\\" + "\u001B]9;4;1\u0007", bell = true))
    }

    private fun report(text: String) = "\u001B]7501;$text\u0007"

    @Test
    fun readsWhatAntigravityReports() {
        // The first one as recorded from 1.6.6.
        assertEquals(
            listOf(Signal.Waiting),
            read(report("state=blocked:kind=auth:app=antigravity:msg=U2lnbiBpbiByZXF1aXJlZA=="), bell = true),
        )
        val turn = report("state=idle:app=antigravity") + report("state=working:app=antigravity") +
            report("state=working:app=antigravity:title=YQ==") + report("state=blocked:kind=question:msg=YQ==") + "\u0007" +
            report("state=blocked:kind=question:msg=YQ==:title=Yg==") + report("state=blocked:kind=question:msg=Yg==") +
            report("state=working") + report("state=blocked:kind=permission:msg=YQ==") + report("state=working") +
            title("⠋ a") + title("a") + report("state=done:id=a/b") + report("state=done:msg=YQ==") + report("state=idle") +
            report("state=working") + report("state=error")
        val told = listOf(
            Signal.Idle, Signal.Working, Signal.Question, Signal.Question, Signal.Working, Signal.Permission, Signal.Working,
            Signal.Done, Signal.Idle, Signal.Working, Signal.Failed,
        )
        for (piece in listOf(1, 5, Int.MAX_VALUE)) assertEquals(told, read(turn, bell = true, piece = piece))
        // Longer than what is kept of a command: the state comes first.
        assertEquals(listOf(Signal.Question), read(report("state=blocked:kind=question:msg=" + "YWFh".repeat(600))))
    }

    @Test
    fun readsWhatClaudeCodeReportsOnceAnswered() {
        val said = mutableListOf<String>()
        val told = mutableListOf<Signal>()
        val signals = TerminalSignals(bell = false) { told += it }.apply { answer = { said += it } }
        fun hear(text: String) = text.toByteArray().let { signals.output(it, it.size) }
        // As recorded from 2.1.358: the title first, then the question whether reports are taken.
        hear(title("Claude Code") + title("✳ Claude Code") + report("?"))
        assertEquals(listOf("\u001B]7501;?:states=idle,working,done,blocked,error:kinds=permission,question,auth\u001B\\"), said)
        assertEquals(emptyList<Signal>(), told)
        hear(report("state=idle:app=claude-code") + title("Claude Code") + report("state=working:app=claude-code"))
        hear(report("state=blocked:app=claude-code:kind=permission:msg=YXBwcm92ZSBCYXNoOiB0b3VjaCAvdG1wL3g="))
        hear(report("state=working:app=claude-code") + report("state=done:app=claude-code"))
        assertEquals(listOf(Signal.Idle, Signal.Working, Signal.Permission, Signal.Working, Signal.Done), told)
        assertEquals(1, said.size)
    }

    @Test
    fun readsWhatCodexReportsAmongItsTitles() {
        // As recorded from 0.180.0, which goes on turning the title for a moment after it asks.
        fun report(text: String) = "\u001B]7501;$text\u001B\\"
        val turn = title("w") + report("state=idle:app=codex") + title("⠋ w") + title("w") +
            report("state=working:app=codex") + title("⠦ w") + report("state=blocked:app=codex:kind=permission") +
            title("⠧ w") + title("[ ! ] Action Required | w") + title("[ . ] Action Required | w") + title("⠴ w") +
            report("state=working:app=codex") + title("w") + report("state=idle:app=codex")
        assertEquals(listOf(Signal.Idle, Signal.Working, Signal.Permission, Signal.Working, Signal.Idle), read(turn))
    }

    @Test
    fun leavesOtherTextAlone() {
        assertEquals(emptyList<Signal>(), read("◐ working ✳ \u001B[0m]0;◐ a\r\n" + title("") + title("vim ◐")))
    }

    @Test
    fun knowsWhoIsStill() {
        fun still(text: String, bell: Boolean = false) =
            TerminalSignals(bell) {}.also { s -> text.toByteArray().let { s.output(it, it.size) } }.still
        assertEquals(false, still("a"))
        assertEquals(true, still(title("✳ Claude Code") + "⠂"))
        assertEquals(false, still(title("✳ a") + title("◐ a")))
        assertEquals(true, still(title("◐ a") + title("✳ a")))
        assertEquals(false, still(title("a") + title("")))
        assertEquals(false, still(title("a"), bell = true))
        assertEquals(true, still(report("state=working") + report("state=done"), bell = true))
        assertEquals(false, still(report("state=done") + report("state=working"), bell = true))
    }
}
