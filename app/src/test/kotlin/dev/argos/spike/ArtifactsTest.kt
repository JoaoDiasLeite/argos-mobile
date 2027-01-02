package dev.argos.spike

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** The cases of the desktop app's session-artifacts-pure.test.ts that hold here, and the list of an account. */
class ArtifactsTest {
    private val code = "https://claude.ai/code/artifact/"

    private fun millis(text: String) = Instant.parse(text).toEpochMilli()

    private fun call(id: String, name: String = "Artifact", input: JSONObject = JSONObject()) = JSONObject().put("type", "assistant").put(
        "message",
        JSONObject().put("content", JSONArray().put(JSONObject().put("type", "tool_use").put("id", id).put("name", name).put("input", input))),
    )

    private fun result(id: String, content: Any, at: String = "2026-05-01T10:00:00.000Z", meta: Any? = null, error: Boolean = false) =
        JSONObject().put("type", "user").put("timestamp", at).put("toolUseResult", meta).put(
            "message",
            JSONObject().put("content", JSONArray().put(JSONObject().put("type", "tool_result").put("tool_use_id", id).put("content", content).put("is_error", error))),
        )

    private fun texts(vararg all: String) = JSONArray(all.map { JSONObject().put("type", "text").put("text", it) })

    private fun collect(vararg entries: JSONObject) = Artifacts.Collector().also { all -> entries.forEach(all::visit) }.entries

    @Test
    fun readsAPublishByItsFields() {
        val one = collect(call("a"), result("a", "Published", meta = JSONObject().put("url", code + "u-1").put("title", "Report").put("artifact_id", "id-1"))).single()
        assertEquals("Report", one.title)
        assertEquals(code + "u-1", one.url)
        assertEquals(setOf("u-1", "id-1"), one.ids)
        assertEquals(millis("2026-05-01T10:00:00Z"), one.at)
    }

    @Test
    fun readsAPublishByItsWords() {
        val one = collect(call("a", input = JSONObject().put("title", "Plan")), result("a", "Updated the Artifact at https://claude.ai/artifact/AbC123 now")).single()
        assertEquals("https://claude.ai/artifact/AbC123", one.url)
        assertEquals("Plan", one.title)
    }

    @Test
    fun takesTheLinkTheAnswerNamesAndNotItsType() {
        val made = JSONObject().put("url", "https://claude.ai/artifact/mine").put("slug", "s-1").put("title", "Deck")
        val all = collect(
            call("a", "mcp__claude-artifacts__create_from_type"),
            result("a", texts(made.toString(), "The type is https://claude.ai/artifact/type")),
        )
        assertEquals(listOf("https://claude.ai/artifact/mine"), all.map { it.url })
    }

    @Test
    fun keepsOneOfEachWithTheLastTitle() {
        val all = collect(
            call("a"), result("a", code + "one", meta = JSONObject().put("url", code + "one").put("title", "First").put("artifact_id", "id-1")),
            call("b"), result("b", code + "one", "2026-05-02T10:00:00.000Z"),
            call("c"), result("c", code + "two", "2026-05-01T12:00:00.000Z", JSONObject().put("url", code + "two").put("title", "Second")),
        )
        assertEquals(listOf("First", "Second"), all.map { it.title })
        assertEquals(millis("2026-05-02T10:00:00Z"), all.first().at)
    }

    @Test
    fun leavesOutWhatWasNotPublished() {
        assertEquals(0, collect(call("a", input = JSONObject().put("action", "list")), result("a", code + "x")).size)
        assertEquals(0, collect(call("a", "mcp__claude-artifacts__read_artifact"), result("a", code + "x")).size)
        assertEquals(0, collect(call("a"), result("a", code + "x", error = true)).size)
        assertEquals(0, collect(call("a"), result("a", "http://claude.ai/artifact/x https://claude.ai.evil.com/artifact/x")).size)
        assertEquals(0, collect(result("a", code + "x")).size)
        assertEquals(0, collect(JSONObject(), JSONObject().put("message", "text"), JSONObject().put("message", JSONObject().put("content", JSONArray().put("x").put(JSONObject.NULL)))).size)
    }

    @Test
    fun joinsTheAccountsListToWhatIsHere() {
        val here = Artifacts.Entry("Old name", code + "one", 10, setOf("one", "id-1"), session = "s", folder = "-root-work", account = "a")
        val there = Artifacts.Entry("New name", "https://claude.ai/artifact/short", 20, setOf("short", "id-1"), account = "b")
        val other = Artifacts.Entry("", code + "two", 15, setOf("two"), account = "b")
        val all = Artifacts.merge(listOf(here, there, other))
        assertEquals(listOf("New name", ""), all.map { it.title })
        assertEquals("s", all.first().session)
        assertEquals("a", all.first().account)
        // A third that goes by the names of two makes them one.
        assertEquals(1, Artifacts.merge(listOf(there.copy(ids = setOf("short")), here.copy(ids = setOf("one")), other.copy(at = 1, ids = setOf("short", "one")))).size)
    }

    @Test
    fun readsAListByItsFields() {
        val rows = JSONObject().put(
            "artifacts",
            JSONArray()
                .put(JSONObject().put("title", "A").put("url", code + "a").put("updated_at", "2026-05-01T10:00:00Z"))
                .put(JSONObject().put("title", "B").put("url", code + "b").put("updatedAt", 1_800_000_000L)),
        )
        val all = Artifacts.list(rows, listOf("x"))
        assertEquals(listOf("B", "A"), all.map { it.title })
        assertEquals(1_800_000_000_000L, all.first().at)
        assertEquals(all, Artifacts.list(null, listOf(rows.toString())))
    }

    @Test
    fun readsAListByItsLines() {
        fun only(text: String) = Artifacts.list(null, listOf(text)).single()
        val at = millis("2026-05-01T10:00:00Z")
        for (row in listOf(
            "- Sales (draft) — ${code}a (updated 2026-05-01T10:00:00Z)",
            "1. \"Sales (draft)\" (updated 2026-05-01T10:00:00.000Z) ${code}a",
            "- [Sales (draft)](${code}a) 2026-05-01 10:00:00Z",
            "- ${code}a — Sales (draft) · last updated 2026-05-01T10:00Z",
            "Your artifacts:\n\n- **Sales (draft)** (2026-05-01T10:00:00Z)\n  url: ${code}a",
            "- Sales (draft)\n  ${code}a\n",
        )) {
            assertEquals(row, "Sales (draft)", only(row).title)
            if ("2026" in row) assertEquals(row, at, only(row).at)
        }
        assertEquals("Week of 2026-04-01", only("- Week of 2026-04-01: ${code}a (2026-05-01T10:00:00Z)").title)
    }

    private fun run(vararg lines: JSONObject) = Artifacts.answer(lines.joinToString("\n"))

    private val init = JSONObject().put("type", "system").put("subtype", "init").put("tools", JSONArray().put("Artifact"))

    @Test
    fun tellsAListFromAFailure() {
        fun said(text: String, error: Boolean = false) = run(init, call("a"), result("a", text, error = error))
        assertEquals(1, (said("- A ${code}a") as Artifacts.Answer.Listed).entries.size)
        assertEquals(0, (said("No artifacts yet.") as Artifacts.Answer.Listed).entries.size)
        assertEquals("Another shape", (said("Another shape") as Artifacts.Answer.Failed).why)
        assertEquals("No access", (said("No access", error = true) as Artifacts.Answer.Failed).why)
        assertTrue(run(JSONObject(init.toString()).put("tools", JSONArray())) is Artifacts.Answer.Unavailable)
        assertEquals("Not signed in", (run(init, JSONObject().put("type", "result").put("result", "Not signed in")) as Artifacts.Answer.Failed).why)
        assertEquals("sh: claude: not found", (Artifacts.answer("sh: claude: not found\n") as Artifacts.Answer.Failed).why)
    }

    @Test
    fun keepsAListing() {
        val listing = Artifacts.Listing(listOf(Artifacts.Entry("A", code + "a", 5, setOf("a", "id"), account = "x")), 7)
        val back = Artifacts.readListing(Artifacts.write(listing), "x")!!
        assertEquals(listing.entries, back.entries)
        assertEquals(7L, back.at)
        assertEquals(0, Artifacts.readListing("""{"at":1,"list":[{"url":"https://example.com/"}]}""", "x")!!.entries.size)
    }
}
