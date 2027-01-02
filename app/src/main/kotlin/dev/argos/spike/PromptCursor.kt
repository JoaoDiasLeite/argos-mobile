package dev.argos.spike

import kotlin.math.abs
import kotlinx.coroutines.delay

/** A place on the terminal's screen, counted from 0. */
data class Cell(val column: Int, val row: Int)

/** The terminal's screen: a text per cell, empty for the second cell of a wide character. */
class ScreenText(val rows: List<List<String>>, val cursor: Cell, val cursorVisible: Boolean)

/**
 * The box Antigravity's message is written in, between two lines across the screen.
 *
 * In its usual way of drawing, Antigravity does not ask for the mouse, so a tap reaches
 * nobody. It does keep the terminal's cursor where its own is, and a tap can be turned into
 * the arrow keys that go there. Only left and right are used: they go over the ends of rows,
 * and do nothing at the ends of the message, where up and down would bring an earlier
 * message in place of this one. Checked with Antigravity 1.6.7.
 */
class Prompt private constructor(
    /** The row of the line over the message, and of the one under it. */
    val top: Int,
    val bottom: Int,
    val rows: List<List<String>>,
    /** Where the cursor is, its row counted from the first of [rows]. */
    val cursor: Cell,
) {
    /** The place of the message nearest to a cell of the screen, as [cursor] is counted; null outside of the box. */
    fun place(column: Int, row: Int): Cell? {
        if (row <= top || row >= bottom) return null
        val cells = rows[row - top - 1]
        var at = column.coerceIn(LEFT, end(cells))
        while (at > LEFT && at < cells.size && cells[at].isEmpty()) at--
        return Cell(at, row - top - 1)
    }

    /** Presses from the cursor to a place, to the right when positive. Where a row was folded it may be one off. */
    fun steps(to: Cell): Int = offset(to) - offset(cursor)

    private fun offset(at: Cell): Int =
        (0 until at.row).sumOf { characters(rows[it], end(rows[it])) + 1 } + characters(rows[at.row], at.column)

    private fun characters(cells: List<String>, until: Int) = (LEFT until until).count { cells[it].isNotEmpty() }

    /** The cell after the last character. */
    private fun end(cells: List<String>): Int = maxOf(LEFT, cells.indexOfLast { it.isNotEmpty() && it != " " }
        .let { last -> if (last >= 0 && cells.getOrNull(last + 1)?.isEmpty() == true) last + 2 else last + 1 })

    companion object {
        /** The message starts after "> ", and its other rows are set in as much. */
        private const val LEFT = 2
        private val line = Regex("─{20,} *")

        /** Null when the cursor is not in such a box: a menu, a question, or the shell once the CLI ended. */
        fun of(screen: ScreenText): Prompt? {
            val (column, row) = screen.cursor
            if (!screen.cursorVisible || column < LEFT || row !in screen.rows.indices) return null
            fun isLine(at: Int) = line.matches(screen.rows[at].joinToString(""))
            val top = (row downTo 0).firstOrNull(::isLine) ?: return null
            val bottom = (row until screen.rows.size).firstOrNull(::isLine) ?: return null
            if (top == bottom) return null
            return Prompt(top, bottom, screen.rows.subList(top + 1, bottom), Cell(column, row - top - 1))
        }
    }
}

/**
 * Takes the cursor of [prompt] to a place of it, and looks where it landed: a folded row, or a
 * character the two sides draw with different widths, leaves it a little off, which the next
 * round puts right. Ends by itself when the message changes, or when a round brings it no nearer.
 */
suspend fun moveCursor(prompt: Prompt, to: Cell, read: () -> ScreenText?, press: (right: Boolean) -> Unit) {
    fun now() = read()?.let(Prompt::of)?.takeIf { it.rows == prompt.rows }
    var left = Int.MAX_VALUE
    var at = prompt
    while (true) {
        val steps = at.steps(to)
        if (steps == 0 || abs(steps) >= left) return
        left = abs(steps)
        repeat(left) { press(steps > 0) }
        // On a server the answer takes its time: it is over once the cursor moved and then stood still.
        var last = at.cursor
        var waited = 0
        var still = -1
        while (true) {
            delay(TICK_MS)
            waited += TICK_MS.toInt()
            val cursor = now()?.cursor
            if (cursor == to) return
            if (cursor != null && cursor != last) {
                last = cursor
                still = 0
            } else if (still >= 0) {
                still += TICK_MS.toInt()
            }
            if (still >= SETTLED_MS) break
            if (waited >= GIVE_UP_MS) return
        }
        at = now() ?: return
    }
}

private const val TICK_MS = 30L
private const val SETTLED_MS = 210
private const val GIVE_UP_MS = 1500
