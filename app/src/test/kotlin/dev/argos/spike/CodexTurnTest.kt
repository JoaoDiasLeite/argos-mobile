package dev.argos.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The lines are those of Codex 0.180.0. */
class CodexTurnTest {
    private val thread = "01a2aaa5-dd22-7332-9e0b-972a7df504d1"

    private fun talk(vararg lines: String): Talk {
        val talk = Talk("a", "t", Account("x", Cli.CODEX, "Main"), Project("p", "P", "/root/work", 0), 0)
        lines.forEach { CodexTurn.apply(talk, TalkTurn.event(it)!!) }
        return talk
    }

    @Test
    fun onlyReadsUnlessToldOtherwise() {
        TalkMode.entries.filter { it != TalkMode.All }.forEach { assertTrue(CodexTurn.command(TalkChoice(it), null).endsWith("--sandbox read-only -")) }
        assertTrue(CodexTurn.command(TalkChoice(TalkMode.All), thread).endsWith("--sandbox danger-full-access resume $thread -"))
        // A name read back from a file is not put on a command line unless it is one.
        assertFalse("resume" in CodexTurn.command(TalkChoice(), "x; rm -rf /"))
    }

    @Test
    fun readsATurn() {
        val talk = talk(
            """{"type":"thread.started","thread_id":"$thread"}""",
            """{"type":"item.completed","item":{"id":"item_0","type":"error","message":"Model metadata not found.","severity":"warning"}}""",
            """{"type":"turn.started"}""",
            """{"type":"item.started","item":{"id":"item_1","type":"command_execution","command":"/bin/bash -lc 'echo hi > f.txt; ls'","status":"in_progress"}}""",
            """{"type":"item.completed","item":{"id":"item_1","type":"command_execution","command":"/bin/bash -lc 'echo hi > f.txt; ls'","exit_code":0,"status":"completed"}}""",
            """{"type":"item.completed","item":{"id":"item_2","type":"agent_message","text":"Olá **mundo**"}}""",
            """{"type":"turn.completed","usage":{}}""",
        )
        assertEquals(thread, talk.thread)
        assertEquals(listOf(Role.Tool to "Bash echo hi > f.txt; ls", Role.Assistant to "Olá **mundo**"), talk.messages.map { it.role to it.text })
        assertEquals(thread, TalkCopy.read(TalkCopy(true, emptyList(), thread = talk.thread).write()).thread)
        assertNull(TalkCopy.read(TalkCopy(true, emptyList()).write()).thread)
    }

    @Test
    fun tellsTheEndFromAnotherTry() {
        val talk = talk("""{"type":"error","message":"Reconnecting... 1/5"}""", """{"type":"turn.failed","error":{"message":"no network"}}""")
        assertEquals(listOf(Role.Error to "no network"), talk.messages.map { it.role to it.text })
        assertTrue(CodexTurn.refused("Error: thread/resume: thread/resume failed: no rollout found for thread id $thread (code -32600)", null))
    }
}
