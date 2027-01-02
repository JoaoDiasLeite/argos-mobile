package dev.argos.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private const val A = "8ff1a2dd-b3f3-499b-b19d-32c9fa2d4994"
private const val B = "01a2d6d0-5784-7a51-9d69-87ecd62bbc9f"
private const val C = "18cce8d0-5d85-434f-9c35-545b02edda1b"

class TranscriptsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val projects = listOf(
        Project(Projects.GENERAL_ID, "General", "/root/work", 0),
        Project("shop", "Shop", "/root/projects/shop", 0),
    )

    private fun put(path: String, text: String) = File(temp.root, path).apply {
        parentFile!!.mkdirs()
        writeText(text)
    }

    private fun home(cli: Cli) = Transcripts.Home(cli, "default", "/x", temp.root)

    // The entries as Claude Code 2.1.358 writes them, without what is not read.
    private fun claude(id: String = A, more: String = "") = put(
        "projects/-root-projects-shop/$id.jsonl",
        """
        {"type":"queue-operation","operation":"enqueue","timestamp":"2027-01-02T14:31:47.699Z","sessionId":"$id","content":"Onde está o \"pão\" a/b?"}
        {"parentUuid":null,"isSidechain":false,"type":"user","isMeta":true,"message":{"role":"user","content":"A reminder"},"uuid":"0","timestamp":"2027-01-02T14:31:47.700Z","cwd":"/root/projects/shop"}
        {"parentUuid":null,"isSidechain":false,"type":"user","message":{"role":"user","content":"Onde está o \"pão\" a/b?\nDiz"},"uuid":"a","timestamp":"2027-01-02T14:31:47.708Z","cwd":"/root/projects/shop"}
        {"parentUuid":"a","isSidechain":false,"message":{"role":"assistant","content":[{"type":"text","text":"Está na cozinha"},{"type":"tool_use","name":"Read","input":{"file_path":"kitchen.md"}}]},"type":"assistant","uuid":"b","timestamp":"2027-01-02T14:31:48.000Z"}
        {"parentUuid":"b","type":"user","message":{"role":"user","content":[{"type":"tool_result","content":"a secret pantry"}]},"uuid":"c","timestamp":"2027-01-02T14:31:49.000Z"}
        """.trimIndent() + "\n" + more,
    )

    // As Codex 0.180.0.
    private fun codex(id: String = B, source: String = "\"cli\"") = put(
        "sessions/2027/01/02/rollout-2027-01-02T14-31-47-$id.jsonl",
        """
        {"timestamp":"2027-01-02T14:31:47.855Z","type":"session_meta","payload":{"id":"$id","cwd":"/root/projects/shop","source":$source,"thread_source":"user"}}
        {"timestamp":"2027-01-02T14:31:47.867Z","type":"response_item","payload":{"type":"message","role":"developer","content":[{"type":"input_text","text":"Be kind"}]}}
        {"timestamp":"2027-01-02T14:31:47.867Z","type":"response_item","payload":{"type":"message","role":"user","content":[{"type":"input_text","text":"<environment_context>\n  <cwd>/x</cwd>\n</environment_context>"}]}}
        {"timestamp":"2027-01-02T14:31:47.872Z","type":"response_item","payload":{"type":"message","role":"user","content":[{"type":"input_text","text":"Mede o <b>forno</b>"}]}}
        {"timestamp":"2027-01-02T14:31:47.886Z","type":"response_item","payload":{"type":"message","role":"assistant","content":[{"type":"output_text","text":"Tem 60 cm"}]}}
        """.trimIndent() + "\n",
    )

    private fun all(source: Transcripts.Source) = mutableListOf<Pair<Role, String>>().also { out ->
        Transcripts.read(source) { role, text -> out.add(role to text) }
    }

    @Test
    fun readsAConversationOfClaudeCode() {
        claude()
        put("projects/-root-projects-shop/$A/subagents/agent-1.jsonl", "{}")
        put("projects/-root-projects-shop/notes.jsonl", "{}")
        val one = Transcripts.of(home(Cli.CLAUDE)).single()
        assertEquals(A, one.id)
        assertEquals("/root/projects/shop", one.folder)
        assertEquals("Onde está o \"pão\" a/b?", one.title)
        assertEquals(java.time.Instant.parse("2027-01-02T14:31:49Z").toEpochMilli().coerceAtMost(one.written), one.lastUsed)
        assertEquals(
            listOf(Role.User to "Onde está o \"pão\" a/b?\nDiz", Role.Assistant to "Está na cozinha", Role.Tool to "Read kitchen.md"),
            all(one.source),
        )
    }

    @Test
    fun theNameTheUserGaveStands() {
        claude(more = "{\"type\":\"custom-title\",\"customTitle\":\"The bread\"}\n{\"type\":\"ai-title\",\"aiTitle\":\"Finding bread\"}\n{\"type\":\"us")
        assertEquals("The bread", Transcripts.of(home(Cli.CLAUDE)).single().title)
    }

    @Test
    fun aConversationWithNothingSaidIsNone() {
        put("projects/-root-work/$A.jsonl", "{\"type\":\"system\",\"cwd\":\"/root/work\"}\n")
        assertTrue(Transcripts.of(home(Cli.CLAUDE)).isEmpty())
        assertTrue(Transcripts.of(home(Cli.CODEX)).isEmpty())
        assertTrue(Transcripts.of(home(Cli.GEMINI)).isEmpty())
    }

    @Test
    fun readsAConversationOfCodex() {
        codex()
        codex(A, "{\"subagent\":\"review\"}")
        val one = Transcripts.of(home(Cli.CODEX)).single()
        assertEquals(B, one.id)
        assertEquals("Mede o <b>forno</b>", one.title)
        assertEquals(listOf(Role.User to "Mede o <b>forno</b>", Role.Assistant to "Tem 60 cm"), all(one.source))
        put("session_index.jsonl", "{\"id\":\"$B\",\"thread_name\":\"Old\"}\n{\"id\":\"$B\",\"thread_name\":\"The oven\"}\n")
        assertEquals("The oven", Transcripts.of(home(Cli.CODEX)).single().title)
    }

    @Test
    fun placesTheConversationsOfAntigravity() {
        put("brain/$C/.system_generated/logs/transcript.jsonl", "{\"step_index\":0,\"type\":\"USER_INPUT\",\"created_at\":\"2026-12-02T20:15:39Z\"}\n")
        put("brain/$A/.system_generated/logs/transcript.jsonl", "{\"step_index\":0,\"type\":\"USER_INPUT\",\"created_at\":\"2026-12-02T22:15:39Z\"}\n")
        val start = java.time.Instant.parse("2026-12-02T20:15:39Z").toEpochMilli()
        put(
            "history.jsonl",
            "{\"display\":\"fix the build\",\"timestamp\":${start + 885},\"workspace\":\"/root/projects/shop\"}\n" +
                "{\"display\":\"and the tests\",\"timestamp\":${start + 90_000},\"workspace\":\"/root/projects/shop\",\"conversationId\":\"$C\"}\n",
        )
        val one = Transcripts.of(home(Cli.GEMINI)).single()
        assertEquals(listOf(C, "/root/projects/shop", "fix the build", start + 90_000), listOf(one.id, one.folder, one.title, one.lastUsed))
        assertEquals(listOf("fix the build", "and the tests"), all(one.source).map { it.second })
    }

    @Test
    fun searchesWhatWasSaid() {
        claude()
        val source = Transcripts.of(home(Cli.CLAUDE)).single().source
        fun find(words: String) = Search.said(source, Search.plain(words)) { true }
        assertEquals("Está na cozinha", find("ESTA NA COZ"))
        assertEquals("Onde está o \"pão\" a/b? Diz", find("\"pao\" a/b"))
        // What a tool answered is not what was said.
        assertNull(find("pantry"))
        assertNull(find("queue-operation"))
    }

    @Test
    fun hasAgreesWithPlain() {
        for (text in listOf("", "a", "Pão de Ló", "ÇEDILHA", "日本語 İ ß")) {
            for (words in listOf("a", "pao", "lo", "cedilha", "ss", "本", "i")) {
                assertEquals("$words in $text", words in Search.plain(text), Search.has(text, words))
            }
        }
        assertFalse(Search.has("pa", "pao"))
    }

    private fun found(id: String, cli: Cli = Cli.CLAUDE, folder: String = "/root/projects/shop", at: Long = 100, title: String = "New", account: String = "default") =
        Transcripts.Found(id, cli, account, folder, title, title, at, at, Transcripts.Source(cli, null))

    private fun merge(
        records: List<ChatRecord>,
        found: List<Transcripts.Found>,
        gone: Set<String> = emptySet(),
        claimed: Set<String> = emptySet(),
        live: List<Transcripts.Live> = emptyList(),
        limit: Int = 400,
    ) = Transcripts.merge(records, found, gone, claimed, live, projects, limit)

    private val old = ChatRecord("r", "Mine", "claude", "default", "shop", 50, chat = true, tags = listOf("work"))

    @Test
    fun addsWhatIsNotThere() {
        val out = merge(listOf(old, ChatRecord(A, "Known", "claude", "default", "shop", 40)), listOf(found(A, at = 90), found(B), found(C, folder = "/root/projects/shop/api", at = 60)))
        assertEquals(listOf(B, C, "r", A), out.map { it.id })
        assertEquals("Known", out.last().title)
        assertNull(out[0].folder)
        assertEquals("shop" to "/root/projects/shop/api", out[1].projectId to out[1].folder)
        assertEquals(Projects.GENERAL_ID, merge(emptyList(), listOf(found(A, folder = "/root/projects/shopping"))).single().projectId)
    }

    @Test
    fun whatWasGoneOnWithByHandMovesUp() {
        assertEquals(90_000L, merge(listOf(ChatRecord(A, "Known", "claude", "default", "shop", 40)), listOf(found(A, at = 90_000))).single().lastUsed)
    }

    @Test
    fun leavesOutWhatWasRemovedIsClaimedOrHasNoRoom() {
        val one = listOf(found(A, Cli.CODEX))
        assertTrue(merge(emptyList(), one, gone = setOf(A)).isEmpty())
        assertTrue(merge(emptyList(), one, claimed = setOf(A)).isEmpty())
        assertEquals(listOf(old), merge(listOf(old), one, limit = 1))
    }

    @Test
    fun whatATerminalIsWritingIsItsOwn() {
        fun live(folder: String?, since: Long) = listOf(Transcripts.Live("default", Cli.CLAUDE, folder, since))
        val one = listOf(found(A))
        assertTrue(merge(emptyList(), one, live = live(null, 100)).isEmpty())
        assertTrue(merge(emptyList(), one, live = live("/root/projects/shop", 90)).isEmpty())
        assertEquals(1, merge(emptyList(), one, live = live("/root/projects/shop", 101)).size)
        assertEquals(1, merge(emptyList(), one, live = live("/root/work", 90)).size)
    }

    @Test
    fun aChatOfCodexLearnsItsName() {
        val chat = ChatRecord("r", "Mede o forno", "codex", "default", "shop", 50)
        val out = merge(listOf(chat), listOf(found(B, Cli.CODEX, title = "Mede o forno"), found(C, Cli.CODEX, title = "Outra")))
        assertEquals(mapOf("r" to B, C to C), out.associate { it.id to it.conversation })
        assertEquals("codex resume '$B'", Cli.CODEX.resumeCommandFor("r", out.first { it.id == "r" }.conversation))
    }

    @Test
    fun theOnesByHandKeepTheirOwnPlace() {
        assertEquals("/root/.claude", Accounts.byHand(Cli.CLAUDE).dir)
        assertFalse("CLAUDE_CONFIG_DIR" in Accounts.byHand(Cli.CLAUDE).env)
        assertEquals("/root/.codex", Conversations.path(Accounts.byHand(Cli.CODEX)))
        assertEquals("/root/.claude-spike", Account(Accounts.DEFAULT_ID, Cli.CLAUDE, "x").dir)
        assertEquals(listOf("~", "~/work", "/rooted"), listOf("/root", "/root/work", "/rooted").map(::shortPath))
    }
}
