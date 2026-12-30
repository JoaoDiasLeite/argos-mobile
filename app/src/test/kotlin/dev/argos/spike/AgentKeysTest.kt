package dev.argos.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentKeysTest {
    private fun first(cli: Cli) = AgentKeys.of(cli).first() as RowKey.Action

    @Test
    fun startsWithTheKeyForAMessageWhileItWorks() {
        assertEquals(listOf(Stroke(MODIFIER_ALT, 'm')), first(Cli.GEMINI).strokes)
        assertEquals(listOf(Stroke(MODIFIER_CTRL, 'x'), Stroke(MODIFIER_CTRL, 's')), first(Cli.CLAUDE).strokes)
        assertEquals("tab", first(Cli.CODEX).shortcut)
    }

    @Test
    fun everyCliHasTheKeysHeldForTheNextLetter() {
        Cli.entries.forEach { cli ->
            val keys = AgentKeys.of(cli)
            assertTrue(cli.label, keys.containsAll(listOf(RowKey.Ctrl, RowKey.Alt, RowKey.Esc, RowKey.Attach, RowKey.Paste)))
            assertEquals(cli.label, keys.size, keys.distinct().size)
        }
    }
}
