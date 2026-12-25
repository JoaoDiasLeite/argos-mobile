package dev.argos.spike

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val ID = "11111111-1111-4111-8111-111111111111"

// What Claude Code 2.1.358 prints, less the fields nothing here reads.
private const val IN_USE = "Error: Session ID $ID is already in use."
private const val NOT_FOUND = "No conversation found with session ID: $ID"
private const val NOT_FOUND_RESULT =
    """{"type":"result","subtype":"error_during_execution","is_error":true,"permission_denials":[],"errors":["$NOT_FOUND"]}"""
private const val INIT = """{"type":"system","subtype":"init","session_id":"$ID"}"""

class TalkTest {
    private fun talk() = Talk(ID, "t", Account("default", Cli.CLAUDE, "a"), Project("general", "g", "/root/work", 0), 0)

    private fun Talk.hears(vararg lines: String) = apply { lines.forEach { Chats.apply(this, JSONObject(it)) } }

    private fun Talk.shown() = messages.map { it.role to it.text }

    private fun delta(text: String) =
        """{"type":"stream_event","event":{"type":"content_block_delta","delta":{"type":"text_delta","text":"$text"}}}"""

    private fun assistant(block: String) = """{"type":"assistant","message":{"content":[$block]}}"""

    private fun refused(line: String, resume: Boolean) = TalkTurn.refused(line, TalkTurn.event(line), resume)

    @Test
    fun aMessageIsNeverAnOption() {
        val sent = JSONObject(TalkTurn.message("- corrige\n\"isto\""))
        assertEquals("- corrige\n\"isto\"", sent.getJSONObject("message").getString("content"))
        assertFalse('\n' in TalkTurn.message("a\nb"))
        assertEquals("claude --session-id $ID -- '--help'", Cli.CLAUDE.chatCommand("--help", ID))
        assertEquals("codex -- '- a'", Cli.CODEX.chatCommand(" - a", ID))
        assertEquals("codex", Cli.CODEX.chatCommand(" ", ID))
        assertEquals("agy", Cli.GEMINI.chatCommand("- a", ID))
    }

    @Test
    fun theCommandCarriesWhatWasChosen() {
        assertTrue(TalkTurn.command(ID, TalkChoice(), resume = false).endsWith(" --permission-mode default --session-id $ID"))
        assertTrue(
            TalkTurn.command(ID, TalkChoice(TalkMode.Plan, "opus", "xhigh"), resume = true)
                .endsWith(" --permission-mode plan --model opus --effort xhigh --resume $ID"),
        )
        // What a copy holds is not trusted to be a name of the CLI's.
        assertFalse("rm -rf" in TalkTurn.command(ID, TalkChoice(model = "x; rm -rf /", effort = "rm -rf"), resume = true))
        val copy = TalkCopy(true, emptyList(), TalkChoice(TalkMode.Edit, "haiku", "low"), listOf("a", "b"))
        val back = TalkCopy.read(copy.write())
        assertEquals(copy.choice, back.choice)
        assertEquals(copy.queue, back.queue)
    }

    @Test
    fun aMessageNamesItsFiles() {
        assertEquals("ver", Attachments.message(" ver ", emptyList()))
        assertEquals("ver\n\n/a/b.png\n/a/c.txt", Attachments.message("ver", listOf("/a/b.png", "/a/c.txt")))
        assertEquals("/a/b.png", Attachments.message(" ", listOf("/a/b.png")))
    }

    @Test
    fun knowsARefusalForWhatItIs() {
        assertTrue(refused(IN_USE, resume = false))
        assertTrue(refused(NOT_FOUND, resume = true))
        assertTrue(refused(NOT_FOUND_RESULT, resume = true))
        // Each belongs to one way of asking: the second attempt cannot call for a third.
        assertFalse(refused(IN_USE, resume = true))
        assertFalse(refused(NOT_FOUND_RESULT, resume = false))
    }

    @Test
    fun anAnswerOrAnotherErrorIsNoRefusal() {
        listOf(
            assistant("""{"type":"text","text":"$NOT_FOUND"}"""), delta(IN_USE),
            """{"type":"result","is_error":false,"result":"$NOT_FOUND"}""",
            """{"type":"result","is_error":true,"result":"Not logged in"}""", "error: unknown option '-x'", "",
        ).forEach { line -> listOf(true, false).forEach { assertFalse(line, refused(line, it)) } }
        assertNull(TalkTurn.event("{broken"))
        assertNull(TalkTurn.event("plain"))
    }

    @Test
    fun theWholeTextReplacesItsPieces() {
        val talk = talk().hears(INIT, delta("Ol"), delta("á"))
        assertEquals(listOf(Role.Assistant to "Olá"), talk.shown())
        assertTrue(talk.messages.last().live)
        talk.hears(
            assistant("""{"type":"text","text":"Olá!"}"""),
            assistant("""{"type":"tool_use","name":"Read","input":{"file_path":"src/a.kt"}}"""),
            delta("Pronto"), """{"type":"result","is_error":false,"result":"Pronto","permission_denials":[]}""",
        )
        assertEquals(listOf(Role.Assistant to "Olá!", Role.Tool to "Read src/a.kt", Role.Assistant to "Pronto"), talk.shown())
        assertFalse(talk.messages.any { it.live })
    }

    @Test
    fun errorsAndDeniedStepsAreShown() {
        val talk = talk().hears(
            """{"type":"result","is_error":true,"result":"Not logged in"}""",
            """{"type":"result","is_error":false,"permission_denials":[{},{}]}""",
        )
        assertEquals(listOf(Role.Error to "Not logged in", Role.Note to "2"), talk.shown())
    }

    @Test
    fun saysWhatATurnLeft() {
        val talk = talk().hears(assistant("""{"type":"text","text":"a"}"""))
        assertEquals(Attention.Why.Done, Chats.outcome(talk))
        assertEquals(Attention.Why.Denied, Chats.outcome(talk.hears("""{"type":"result","permission_denials":[{}]}""")))
        assertEquals(Attention.Why.Failed, Chats.outcome(talk.hears("""{"type":"result","is_error":true,"result":"x"}""")))
    }

    @Test
    fun aTurnCutShortIsResumed() {
        val talk = talk()
        assertFalse(talk.started)
        // Ended after the CLI began and before it said anything.
        assertTrue(talk.hears(INIT).started)
        assertTrue(TalkCopy.read(TalkCopy(talk.started, listOf(Role.User to "a")).write()).started)
    }

    @Test
    fun aLostConversationSaysSoOnlyWhereSomethingWasLost() {
        val empty = talk().hears(INIT).also { Chats.forgotten(it) }
        assertFalse(empty.started)
        assertTrue(empty.messages.isEmpty())
        val full = talk().hears(assistant("""{"type":"text","text":"a"}""")).also { Chats.forgotten(it) }
        assertEquals(listOf(Role.Assistant to "a", Role.Fresh to ""), full.shown())
    }

    @Test
    fun aCopyComesBackAsItWas() {
        val messages = Role.entries.map { it to "\"${it.name}\"\n- á" }
        val back = TalkCopy.read(TalkCopy(false, messages).write())
        assertEquals(messages, back.messages)
        assertFalse(back.started)
        val long = TalkCopy.read(TalkCopy(true, List(301) { Role.User to "$it" }).write()).messages
        assertEquals(300, long.size)
        assertEquals("300", long.last().second)
    }

    @Test
    fun readsTheCopiesOfEarlierVersions() {
        val old = TalkCopy.read("""[{"r":"User","t":"a"},{"r":"Gone","t":"x"},{"r":"Assistant","t":"b"}]""")
        assertEquals(listOf(Role.User to "a", Role.Assistant to "b"), old.messages)
        assertTrue(old.started)
        assertFalse(TalkCopy.read("""[{"r":"User","t":"a"}]""").started)
    }
}
