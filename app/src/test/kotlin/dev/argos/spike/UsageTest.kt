package dev.argos.spike

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths

class UsageTest {
    @Test
    fun readsWhatEachCliSays() {
        val claude = JSONObject(
            """{"type":"rate_limit_event","rate_limit_info":{"unifiedWindows":{"five_hour":{"utilization":0.864,"resetsAt":1790000000,"status":"allowed"},
            "seven_day":{"utilization":0.13,"resetsAt":1790500000}}}}""",
        )
        assertEquals(listOf(Usage.Window(300, 86, 1790000000000), Usage.Window(10080, 13, 1790500000000)), Usage.claude(claude))
        assertEquals(emptyList<Usage.Window>(), Usage.claude(JSONObject("""{"rate_limit_info":{"status":"allowed"}}""")))

        val codex = JSONObject("""{"id":2,"result":{"rateLimits":{"primary":{"usedPercent":41.6,"windowDurationMins":300,"resetsAt":1790000000},"secondary":null,"planType":"plus"}}}""")
        assertEquals(listOf(Usage.Window(300, 42, 1790000000000)), Usage.codex(codex))
        assertEquals(emptyList<Usage.Window>(), Usage.codex(JSONObject("""{"id":2,"error":{"code":-32600,"message":"no"}}""")))

        val agy = """noise {"status":"SUCCESS","command":{"name":"usage","data":{"groups":[{"name":"Gemini Models","buckets":[
            {"id":"gemini-weekly","window":"weekly","remaining_fraction":0.949,"reset_time":"2026-12-09T20:15:40Z"},
            {"id":"gemini-5h","window":"5h","remaining_fraction":1,"reset_time":"1970-01-01T00:00:00Z"}]}]}}}"""
        assertEquals(listOf(5, 0), Usage.antigravity(agy).map { it.used })
        assertEquals(listOf(1796847340000, 0L), Usage.antigravity(agy).map { it.resetsAt })
        assertTrue(Usage.antigravity("not signed in").isEmpty())
        Usage.CODEX_LINES.forEach { JSONObject(it) }
    }

    @Test
    fun aWindowThatBeganAnewSaysNothing() {
        val report = Usage.Report(listOf(Usage.Window(300, 97, 1000), Usage.Window(10080, 20, 9000)), 0)
        assertEquals(97, report.fullest(500)?.used)
        assertEquals(20, report.fullest(2000)?.used)
        assertNull(report.fullest(9500))
        assertEquals(report.windows, Usage.read(Usage.write(report))?.windows)
        assertNull(Usage.read("x"))
    }

    @Test
    fun findsWordsWithoutTheirAccents() {
        assertEquals("a Ação é simples", Search.around("a Ação é simples", Search.plain("ACAO")))
        assertNull(Search.around("outra coisa", "acao"))
        assertEquals("…" + "x".repeat(30) + "alvo" + "y".repeat(70) + "…", Search.around("x".repeat(50) + "alvo" + "y".repeat(90), "alvo"))
    }

    @Test
    fun countsWithoutFollowingLinksAndKeepsOneVersionBack() {
        val root = Files.createTempDirectory("storage").toFile()
        try {
            listOf("2.1.9", "2.1.10", "2.1.358").forEach { File(root, it).mkdirs() }
            File(root, "2.1.9/claude").writeText("12345")
            Files.createSymbolicLink(File(root, "current").toPath(), Paths.get("2.1.358"))
            Files.createSymbolicLink(File(root, "2.1.10/round").toPath(), root.toPath())
            assertEquals(5L, Storage.size(root))
            assertEquals(listOf("2.1.9"), Storage.leftovers(root).map { it.name })
            // The link goes, and not what it leads to.
            Storage.wipe(File(root, "2.1.10"))
            assertEquals(5L, Storage.size(root))
            assertEquals(false, File(root, "2.1.10").exists())
        } finally {
            root.deleteRecursively()
        }
    }
}
