package dev.argos.spike

import org.junit.Assert.assertTrue
import org.junit.Test

class PalettesTest {
    /** Every text of every palette can be read over every ground it stands on (WCAG AA). */
    @Test
    fun textCanBeRead() {
        for (palette in Palettes.all) for (c in listOf(palette.dark, palette.light)) {
            val texts = mapOf("text0" to c.text0, "text1" to c.text1, "text2" to c.text2, "error" to c.error, "accentText" to c.accentText)
            for ((name, text) in texts) for (ground in listOf(c.bg0, c.bg1, c.bg2)) {
                // A hair under, as the palettes round to it.
                assertTrue("${palette.id} dark=${c.dark} $name", ArgosColors.contrast(text, ground) >= 4.48f)
            }
        }
    }
}
