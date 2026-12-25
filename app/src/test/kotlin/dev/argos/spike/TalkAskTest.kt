package dev.argos.spike

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The lines are those Claude Code 2.1.358 wrote, less the fields nothing here reads. */
class TalkAskTest {
    private fun ask(tool: String, input: String, more: String = "") = TalkAsk.read(
        JSONObject("""{"type":"control_request","request_id":"r1","request":{"subtype":"can_use_tool","tool_name":"$tool","input":$input$more}}"""),
    )!!

    private fun answer(line: String): JSONObject {
        val whole = JSONObject(line)
        assertEquals("control_response", whole.getString("type"))
        assertEquals("r1", whole.getJSONObject("response").getString("request_id"))
        return whole.getJSONObject("response").getJSONObject("response")
    }

    @Test
    fun aCommandIsShownWholeAndGoesBackAsItCame() {
        val ask = ask(
            "Bash", """{"command":"touch made.txt","description":"make"}""",
            ""","description":"make","permission_suggestions":[{"type":"addRules","rules":[{"toolName":"Bash","ruleContent":"touch made.txt"}],"behavior":"allow","destination":"localSettings"},{"type":"setMode","mode":"acceptEdits","destination":"session"}]""",
        )
        assertEquals(TalkAsk.Kind.Command, ask.kind)
        assertEquals("touch made.txt", ask.detail)
        assertEquals("make", ask.about)
        assertEquals(listOf("Bash(touch made.txt)"), ask.rules)
        val yes = answer(ask.allow())
        assertEquals("allow", yes.getString("behavior"))
        assertEquals("touch made.txt", yes.getJSONObject("updatedInput").getString("command"))
        val no = answer(ask.refuse(""))
        assertEquals("deny", no.getString("behavior"))
        assertTrue(no.getString("message").isNotBlank())
    }

    @Test
    fun aChangeShowsWhatGoesAndWhatComes() {
        val ask = ask("Edit", """{"file_path":"/p/a.kt","old_string":"a\nb","new_string":"c"}""")
        assertEquals("/p/a.kt\n\n- a\n- b\n+ c", ask.detail)
        assertEquals("acceptEdits", answer(ask.allow(mode = TalkMode.Edit)).getJSONArray("updatedPermissions").getJSONObject(0).getString("mode"))
        assertEquals("/p/x\n\n+ hi", ask("Write", """{"file_path":"/p/x","content":"hi"}""").detail)
        assertTrue(ask("Write", """{"file_path":"/p/x","content":"hi"}""").rules.isEmpty())
    }

    @Test
    fun aQuestionIsAnsweredByItsText() {
        val ask = ask(
            "AskUserQuestion",
            """{"questions":[{"question":"Which one?","header":"Pick","options":[{"label":"A","description":"a"},{"label":"B","description":"b"}],"multiSelect":false}]}""",
        )
        assertEquals(listOf("A", "B"), ask.questions.single().choices.map { it.label })
        val with = answer(ask.allow(mapOf("Which one?" to "B"))).getJSONObject("updatedInput")
        assertEquals("B", with.getJSONObject("answers").getString("Which one?"))
        assertEquals(1, with.getJSONArray("questions").length())
    }

    @Test
    fun otherLinesAreNoQuestion() {
        assertNull(TalkAsk.read(JSONObject("""{"type":"assistant"}""")))
        assertNull(TalkAsk.read(JSONObject("""{"type":"control_request","request_id":"a","request":{"subtype":"hook_callback"}}""")))
        assertEquals("r1", TalkAsk.withdrawn(JSONObject("""{"type":"control_cancel_request","request_id":"r1"}""")))
        assertEquals(TalkAsk.Kind.Plan, ask("ExitPlanMode", "{}").kind)
        assertEquals("url: x", ask("WebFetch", """{"url":"x"}""").detail)
    }
}
