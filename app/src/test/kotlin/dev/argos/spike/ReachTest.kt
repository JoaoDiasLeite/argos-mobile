package dev.argos.spike

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReachTest {
    @Test
    fun readsTheListOfServers() {
        // As Claude Code 2.1.358 prints it.
        val list = Mcp.read(
            """
            Checking MCP server health…

            web2: http://127.0.0.1:9/mcp (HTTP) - × Failed to connect — ECONNREFUSED: Unable to connect.
            echo1: npx a - b --flag - - Not checked (folder not trusted; run `claude` here)
            files: touch /tmp/ran - ⏸ Pending approval (run `claude` here and approve when asked)
            plugin:x:y: https://a.pt/mcp (HTTP) - ! Needs authentication
            ok: cat - ✔ Connected
            """.trimIndent(),
        )
        assertEquals(listOf("web2", "echo1", "files", "plugin:x:y", "ok"), list.map { it.name })
        assertEquals(listOf(Mcp.State.Failed, Mcp.State.Other, Mcp.State.Approval, Mcp.State.SignIn, Mcp.State.Connected), list.map { it.state })
        assertEquals("npx a - b --flag", list[1].target)
        assertEquals(0, Mcp.read("No MCP servers configured. Use `claude mcp add` to add a server.").size)
    }

    @Test
    fun whatIsTypedStaysWithinItsWord() {
        assertEquals(listOf("npx", "-y", "a b", "", "c'd"), Mcp.words(" npx  -y 'a b' \"\" \"c'd\" "))
        assertEquals("claude mcp add -s local 'x' -- 'npx' 'a;b' '\$(id)'", Mcp.addCommand("x", "npx a;b \$(id)", "ignored", Mcp.Scope.Here))
        assertEquals(
            "claude mcp add -s user -t http 'x' 'https://a.pt/mcp' -H 'A: b c'",
            Mcp.addCommand("x", " https://a.pt/mcp ", "A: b c", Mcp.Scope.Everywhere),
        )
    }

    @Test
    fun aRuleGoesInAndOutAndLeavesTheRest() {
        val rule = Rules.Rule(Rules.Kind.Allow, "Edit(src/**)", false)
        val before = """{"model":"opus","permissions":{"defaultMode":"plan","allow":["Bash"],"deny":["WebFetch"]}}"""
        val after = Rules.change(before, rule, there = true)
        assertEquals(listOf("Bash", "Edit(src/**)", "WebFetch"), Rules.read(after, false).map { it.text })
        assertEquals("opus", JSONObject(after).getString("model"))
        assertEquals("plan", JSONObject(after).getJSONObject("permissions").getString("defaultMode"))
        assertEquals(after, Rules.change(after, rule, there = true))
        val back = Rules.change(after, rule, there = false)
        assertEquals(Rules.read(before, false), Rules.read(back, false))
        assertEquals("opus", JSONObject(back).getString("model"))
        assertEquals(listOf(rule), Rules.read(Rules.change("", rule, there = true), false))
        assertTrue(Rules.good("mcp__github") && Rules.good("Bash(npm test *)"))
        assertFalse(Rules.good("") || Rules.good("npm test") || Rules.good("Bash("))
    }
}
