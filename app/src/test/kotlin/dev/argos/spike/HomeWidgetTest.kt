package dev.argos.spike

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeWidgetTest {
    @Test
    fun whatWaitsComesFirstAndNothingTwice() {
        fun line(key: String, waits: Boolean = false) = HomeWidget.Line(key, key, waits)
        val lines = HomeWidget.lines(listOf(line("a", true)), listOf(line("a"), line("b")), listOf(line("b"), line("c"), line("d")))
        assertEquals(listOf(line("a", true), line("b"), line("c")), lines)
    }
}
