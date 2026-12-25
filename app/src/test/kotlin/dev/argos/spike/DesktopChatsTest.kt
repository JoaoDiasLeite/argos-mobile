package dev.argos.spike

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

private const val SESSION = "11111111-1111-4111-8111-111111111111"

class DesktopChatsTest {
    private fun lines(text: String) = DesktopChats.Lines(text.reader())

    @Test
    fun aLineThatIsNotWantedCostsNothingAndTheNextIsWhole() {
        for (length in listOf(1, 399, 400, 401, 65_535, 65_536, 65_537, 200_000)) {
            val long = "x".repeat(length)
            val all = lines("a\n$long\nb\n\nlast")
            val read = generateSequence { all.next { if (it.startsWith("x")) 0 else 10 } }.toList()
            assertEquals("$length", listOf("a", "", "b", "", "last"), read)
            val kept = lines("$long\n$long")
            assertEquals("$length", listOf(long, long), generateSequence { kept.next { length } }.toList())
            val short = lines("$long\nz")
            assertEquals("$length", listOf("", "z"), generateSequence { short.next { if (it.startsWith("x")) length - 1 else 9 } }.toList())
        }
        assertNull(lines("").next { 9 })
    }

    @Test
    fun findsTheProjectsWithClaudeConversations() {
        fun project(index: Int, provider: String, path: String, count: Int) = JSONObject()
            .put("index", index).put("provider", provider).put("realPath", path).put("transcripts", count).toString()
            .replaceFirst("{", "{\"type\":\"project\",")
        val file = "{\"type\":\"chat\",\"record\":{}}\n" + project(0, "claude", "C:\\Users\\eu\\Loja", 2) + "\n{\"type\":\"file\",\"project\":0}\n" +
            project(1, "codex", "/home/eu/x", 3) + "\n" + project(2, "claude", "/home/eu/vazio/", 0) + "\n" + project(3, "claude", "/home/eu/site/", 1)
        assertEquals(listOf("0 Loja 2", "3 site 1"), DesktopChats.origins(lines(file)).map { "${it.index} ${it.name} ${it.chats}" })
    }

    @Test
    fun aTranscriptBecomesThisPhones() {
        val text = """
            {"type":"api-request","sessionId":"$SESSION","cwd":"C:\\x"}
            {"type":"ai-title","aiTitle":"The login","sessionId":"$SESSION"}
            {"type":"user","uuid":"a","parentUuid":null,"cwd":"C:\\Users\\eu\\Loja","timestamp":"2026-05-01T10:00:00.000Z","message":{"role":"user","content":"See C:\\Users/x"}}
            {"type":"attachment","uuid":"b","parentUuid":"a","cwd":"C:\\Users\\eu\\Loja"}
            {"type":"assistant","uuid":"c","parentUuid":"b","timestamp":"2026-05-01T10:00:05.000Z","message":{"role":"assistant","content":[{"type":"text","text":"It is late"},{"type":"tool_use","name":"Read","input":{"file_path":"a.ts"}}]}}
            {"type":"user","uuid":"d","parentUuid":"c","message":{"role":"user","content":[{"type":"tool_result","content":"x"}]}}
            {"type":"user","uuid":"e","parentUuid":"d","message":{"role":"user","content":"<command-name>/clear</command-name>"}}
            {"type":"user","uuid":"f","parentUuid":"e","isMeta":true,"message":{"role":"user","content":"meta"}}
            {"type":"assistant","uuid":"g","isSidechain":true,"message":{"role":"assistant","content":[{"type":"text","text":"helper"}]}}
            not json
        """.trimIndent()
        val read = DesktopChats.read(text, "/root/projects/loja")!!
        assertEquals("The login", read.title)
        assertEquals(1777629605000, read.lastUsed)
        assertEquals(listOf(Role.User to "See C:\\Users/x", Role.Assistant to "It is late", Role.Tool to "Read a.ts"), read.messages)
        val out = read.transcript.trimEnd().lines().map(::JSONObject)
        // The chain of entries is whole, and only it.
        assertEquals("abcdefg", out.joinToString("") { it.getString("uuid") })
        assertEquals("/root/projects/loja", out[0].getString("cwd"))
        assertEquals("/root/projects/loja", out[1].getString("cwd"))
        assertFalse(out[2].has("cwd"))
        assertNull(DesktopChats.read("{\"type\":\"summary\"}", "/x"))
    }

    @Test
    fun writesSlashesAsTheCliDoes() {
        assertEquals("""{"a":"/b\\/c\n\"/"}""", DesktopChats.plain("""{"a":"\/b\\\/c\n\"\/"}"""))
        assertEquals("-root-projects-loja-2", DesktopChats.folderName("/root/projects/loja-2"))
    }
}
