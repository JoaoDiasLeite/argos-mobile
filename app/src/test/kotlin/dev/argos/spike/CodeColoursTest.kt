package dev.argos.spike

import dev.argos.spike.CodeColours.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeColoursTest {
    private fun read(text: String, language: String) = CodeColours.marks(text, language).map { text.substring(it.from, it.to) to it.kind }

    @Test
    fun marksWhatLanguagesShare() {
        assertEquals(
            listOf("val" to Kind.Word, "\"a // b\"" to Kind.Text, "// c" to Kind.Comment, "12" to Kind.Number),
            read("val x = \"a // b\" // c\nf(12)", "kotlin"),
        )
        assertEquals(listOf("if" to Kind.Word, "'#'" to Kind.Text, "# no" to Kind.Comment), read("if '#' $# a#b # no", "sh"))
        assertEquals(listOf("SELECT" to Kind.Word, "-- x" to Kind.Comment), read("SELECT a -- x", "SQL"))
        // One that is still arriving has its end missing.
        assertEquals(listOf("/* a" to Kind.Comment), read("/* a", "js"))
    }

    @Test
    fun marksTheLinesOfADiff() {
        assertEquals(
            listOf("--- a" to Kind.Comment, "@@ 1" to Kind.Comment, "-x" to Kind.Removed, "+y" to Kind.Added),
            read("--- a\n@@ 1\n z\n-x\n+y", "diff"),
        )
    }

    @Test
    fun leavesTheRestInOneColour() {
        assertTrue(read("if 1", "text").isEmpty())
        assertTrue(read("if 1", "").isEmpty())
        assertTrue(read("x = 1\n".repeat(5000), "py").isEmpty())
    }
}
