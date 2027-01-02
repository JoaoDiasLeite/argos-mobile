package dev.argos.spike

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PromptCursorTest {
    private val columns = 40
    private val rule = "─".repeat(columns)

    /** A row as the terminal holds it: filled up, with an empty text after each wide character. */
    private fun row(text: String): List<String> {
        val cells = text.flatMap { if (it in '一'..'鿿') listOf(it.toString(), "") else listOf(it.toString()) }
        return cells + List(columns - cells.size) { " " }
    }

    private val rows = listOf("said before", rule, "> first line", "", "  漢字 wide", "  last", rule, "? for shortcuts").map(::row)

    private fun screen(column: Int, row: Int, visible: Boolean = true) = ScreenText(rows, Cell(column, row), visible)

    private fun steps(from: Cell, column: Int, row: Int): Int {
        val prompt = Prompt.of(screen(from.column, from.row))!!
        return prompt.steps(prompt.place(column, row)!!)
    }

    @Test
    fun goesAlongTheRow() {
        assertEquals(-4, steps(Cell(12, 2), 8, 2))
        assertEquals(3, steps(Cell(2, 2), 5, 2))
        assertEquals(0, steps(Cell(5, 2), 5, 2))
    }

    @Test
    fun goesOverTheEndsOfRows() {
        // "first line", its end, the empty row's, seven characters and their end, then one of "last".
        assertEquals(10 + 1 + 1 + 7 + 1 + 1, steps(Cell(2, 2), 3, 5))
        assertEquals(-(10 + 1 + 1 + 7 + 1 + 1), steps(Cell(3, 5), 2, 2))
    }

    @Test
    fun staysInTheText() {
        assertEquals(4, steps(Cell(2, 5), 30, 5))
        assertEquals(-2, steps(Cell(4, 5), 0, 5))
        assertEquals(1, steps(Cell(12, 2), 20, 3))
    }

    @Test
    fun countsAWideCharacterOnce() {
        assertEquals(3, steps(Cell(2, 4), 7, 4))
        // Its second half is the same character.
        assertEquals(1, steps(Cell(2, 4), 5, 4))
    }

    @Test
    fun aTapOutsideOfTheBoxIsNobodys() {
        val prompt = Prompt.of(screen(4, 2))!!
        for (row in listOf(0, 1, 6, 7)) assertNull(prompt.place(4, row))
    }

    @Test
    fun aCursorElsewhereIsInNoBox() {
        assertNull(Prompt.of(screen(4, 7)))
        assertNull(Prompt.of(screen(4, 1)))
        assertNull(Prompt.of(screen(4, 2, visible = false)))
        assertNull(Prompt.of(ScreenText(listOf("> Yes", "  No").map(::row), Cell(2, 0), true)))
    }

    /** A program that holds the cursor in a text, and skips the presses listed. */
    private fun tap(from: Cell, column: Int, row: Int, skipped: Set<Int> = emptySet(), deaf: Boolean = false): Pair<Cell, Int> {
        val stops = rows.subList(2, 6).flatMapIndexed { at, cells ->
            val end = cells.indexOfLast { it != " " && it.isNotEmpty() } + 1
            (2..maxOf(2, end)).filter { cells[it].isNotEmpty() }.map { Cell(it, at + 2) }
        }
        var now = stops.indexOf(from)
        var presses = 0
        val prompt = Prompt.of(screen(from.column, from.row))!!
        runBlocking {
            moveCursor(prompt, prompt.place(column, row)!!, { screen(stops[now].column, stops[now].row) }) { right ->
                if (presses++ !in skipped && !deaf) now = (now + if (right) 1 else -1).coerceIn(stops.indices)
            }
        }
        return stops[now] to presses
    }

    @Test
    fun takesTheCursorThere() {
        assertEquals(Cell(4, 5) to 22, tap(Cell(2, 2), 4, 5))
        assertEquals(Cell(4, 2) to 20, tap(Cell(4, 5), 4, 2))
    }

    @Test
    fun putsRightWhatWentAstray() {
        assertEquals(Cell(4, 5), tap(Cell(2, 2), 4, 5, skipped = setOf(1, 2, 7)).first)
    }

    @Test
    fun givesUpOnAProgramThatDoesNotFollow() {
        val (at, presses) = tap(Cell(2, 2), 4, 5, deaf = true)
        assertEquals(Cell(2, 2), at)
        assertEquals(22, presses)
    }
}
