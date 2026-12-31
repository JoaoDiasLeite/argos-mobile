package dev.argos.spike

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PlainTextTest {
    @Test
    fun writesWhatWasNotChangedAsItWas() {
        listOf("", "a", "a\n", "a\r\nb\r\n", "a\r\nb", "\uFEFFa\r\nção\n", "\uFEFFx\r\n", "a\rb\n", "\n", "\r\n\r\n").forEach {
            val bytes = it.toByteArray()
            val file = PlainText.read(bytes)!!
            assertArrayEquals(it, bytes, file.bytes(file.text))
        }
    }

    @Test
    fun keepsTheLineEndsOfTheFile() {
        val file = PlainText.read("\uFEFFa\r\nb\r\n".toByteArray())!!
        assertEquals("a\nb\n", file.text)
        assertEquals("\uFEFFa\r\nc\r\nd\r\n", String(file.with("x").bytes("a\nc\r\nd\n")))
        assertEquals("a\r\nb\nc", PlainText.read("a\r\nb\nc".toByteArray())!!.text)
    }

    @Test
    fun leavesAloneWhatIsNotUtf8() {
        assertNull(PlainText.read(byteArrayOf('a'.code.toByte(), 0xE7.toByte(), 'b'.code.toByte())))
        assertNull(PlainText.read(byteArrayOf(1, 0, 2)))
    }

    @Test
    fun onlyReadsWhatIsLong() {
        assertTrue(PlainText("a\n".repeat(100)).editable)
        assertFalse(PlainText("a\n".repeat(PlainText.MOST_LINES)).editable)
        assertFalse(PlainText("a".repeat(PlainText.LONGEST_LINE + 1)).editable)
    }

    @Test
    fun findsWhateverTheCapitals() {
        assertEquals(listOf(0, 4), PlainText.find("Ab, aB", "ab"))
        assertEquals(listOf(0, 2), PlainText.find("aaaaa", "aa"))
        assertTrue(PlainText.find("a", "").isEmpty())
    }

    @Test
    fun knowsHowAFileIsIndented() {
        assertEquals("  ", PlainText.indent("a:\n  b: 1\n", 9))
        assertEquals("", PlainText.indent("a", 0))
        assertEquals("  ", PlainText.step("a:\n  b:\n    c: 1"))
        assertEquals("\t", PlainText.step("all:\n\techo"))
        assertEquals("    ", PlainText.step("a"))
        assertEquals(listOf(0, 2, 4, 4), (0..3).map { PlainText.lineStart("a\nb\nc", it) })
    }

    @Test
    fun savesOverTheFileThatWasOpenedAlone() {
        val folder = Files.createTempDirectory("argos").toFile()
        val file = File(folder, "run.sh").apply { writeText("a"); setExecutable(true) }
        val seen = GuestText.stamp("a".toByteArray())
        assertNotNull(GuestText.put(file, "b".toByteArray(), seen) as? TextSource.Saved.Done)
        assertEquals("b", file.readText())
        assertTrue(file.canExecute())

        assertEquals(TextSource.Saved.Changed, GuestText.put(file, "c".toByteArray(), seen))
        assertEquals("b", file.readText())
        assertNotNull(GuestText.put(file, "c".toByteArray(), null) as? TextSource.Saved.Done)
        assertEquals("c", file.readText())

        file.delete()
        assertEquals(TextSource.Saved.Changed, GuestText.put(file, "d".toByteArray(), seen))
        assertEquals(0, folder.list()!!.size)
        folder.deleteRecursively()
    }

    @Test
    fun knowsTheLanguageByTheName() {
        assertEquals(
            listOf("kt", "dockerfile", "ini", "ini", "js", "makefile", "sh"),
            listOf("build.gradle.kts", "Dockerfile", ".env.local", "app.conf", "x.mjs", "Makefile", ".bashrc").map(CodeColours::language),
        )
    }
}
