package dev.argos.spike

import dev.argos.spike.Limits.Level
import dev.argos.spike.Limits.Note
import dev.argos.spike.Limits.Summary
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cases of the desktop app's limits-pure.test.ts that hold here. */
class LimitsTest {
    private val now = 1_800_000_000_000L
    private val min = 60_000L

    /** A window with [gone] minutes behind it, of [minutes]. */
    private fun win(used: Int, gone: Int, minutes: Int = 300) = Usage.Window(minutes, used, now + (minutes - gone) * min)

    private fun reading(cli: Cli, vararg windows: Usage.Window, id: String = cli.id, default: Boolean = true, signedOut: Boolean = false) =
        Limits.Reading(Account(id, cli, id), Usage.Report(windows.toList(), now), default, signedOut)

    private fun level(w: Usage.Window, at: Long = now) = Limits.level(w, at, now)
    private fun note(w: Usage.Window, at: Long = now) = Limits.note(w, at, now)

    @Test
    fun seesWhatEndsBeforeItRenews() {
        val session = win(62, 100)
        assertEquals(1 / 3f, Limits.gone(session, now)!!, 0.001f)
        // 38% left at 0.62% a minute: about 61 minutes.
        assertEquals(61L, (Limits.pace(session, now, now)!!.endsAt!! - now) / min)
        assertEquals(Level.Warn, level(session))
        assertEquals(Note.Ends, note(session))
        assertEquals(now + 10 * 1440 * min, Limits.pace(win(50, 10 * 1440, 43200), now, now)!!.endsAt)
        assertEquals(Limits.Pace(null), Limits.pace(win(18, 195), now, now))
        assertEquals(Note.Lasts, note(win(18, 195)))
    }

    @Test
    fun saysNothingWithTooLittleToGoOn() {
        val unknown = listOf(win(0, 100), win(100, 100), win(40, 14), win(40, 9, 60), Usage.Window(0, 40, now + min), Usage.Window(300, 40, 0))
        unknown.forEach { assertNull(Limits.pace(it, now, now)) }
        assertNull(Limits.gone(Usage.Window(300, 40, 0), now))
        assertEquals(listOf(Note.Unused, Note.UsedUp, null), unknown.take(3).map { note(it) })
    }

    @Test
    fun warnsByWhatIsUsedAndByThePace() {
        assertEquals(listOf(Level.Ok, Level.Warn, Level.Warn, Level.High), listOf(69, 70, 89, 90).map { level(win(it, 299)) })
        assertEquals(listOf(Level.Ok, Level.Warn), listOf(24, 25).map { level(win(it, 30)) })
        assertEquals(listOf(Note.HighLasts, Note.NearLasts), listOf(70, 95).map { note(win(it, 299)) })
    }

    @Test
    fun anOldReadingKeepsItsWarningUntilItRenews() {
        val w = win(62, 100)
        val first = Limits.pace(w, now, now)
        listOf(30, 60, 190).forEach {
            assertEquals(first, Limits.pace(w, now + it * min, now))
            assertEquals(Level.Warn, level(w, now + it * min))
        }
        assertEquals(Note.MayBeOver, note(w, now + 90 * min))
        assertEquals(Note.Renewed, note(w, now + 201 * min))
        assertEquals(Level.Ok, level(w, now + 201 * min))
        assertEquals(Summary.Unknown, Limits.summarize(listOf(reading(Cli.CODEX, w)), now + 201 * min))
    }

    @Test
    fun putsFirstWhatNeedsAttention() {
        fun top(vararg readings: Limits.Reading) = Limits.summarize(readings.toList(), now) as Summary.Alert
        assertEquals(92, top(reading(Cli.CODEX, win(60, 100)), reading(Cli.CLAUDE, win(92, 299))).window.used)
        assertEquals(60, top(reading(Cli.CODEX, win(50, 100)), reading(Cli.CLAUDE, win(60, 100))).window.used)
        // One that will run out comes before one that will not, and one used up before both.
        assertEquals(60, top(reading(Cli.CODEX, win(80, 299), win(60, 100))).window.used)
        assertEquals(100, top(reading(Cli.CODEX, win(95, 100)), reading(Cli.CLAUDE, win(100, 100))).window.used)
        val other = reading(Cli.CODEX, win(75, 299), id = "b", default = false)
        val alert = top(reading(Cli.CLAUDE, win(5, 100)), reading(Cli.CODEX, win(5, 100)), other, reading(Cli.GEMINI, win(5, 100), signedOut = true))
        assertEquals("b", alert.reading.account.id)
        assertEquals(listOf(Cli.CLAUDE, Cli.CODEX), alert.room.map { it.cli })
    }

    @Test
    fun saysWhenNotAllIsKnown() {
        val good = reading(Cli.CODEX, win(5, 100))
        assertEquals(Summary.Calm(false), Limits.summarize(listOf(good), now))
        assertEquals(Summary.Calm(true), Limits.summarize(listOf(good, reading(Cli.CLAUDE)), now))
        assertEquals(Summary.Calm(false), Limits.summarize(listOf(good, reading(Cli.CODEX, id = "b", default = false, signedOut = true)), now))
        assertEquals(Summary.Unknown, Limits.summarize(emptyList(), now))
    }

    @Test
    fun aWindowKeepsWhenItWasTold() {
        val report = Usage.Report(listOf(Usage.Window(300, 10, now), Usage.Window(10080, 20, now, at = 5)), 9)
        val back = Usage.read(Usage.write(report))!!
        assertEquals(report, back)
        val r = Limits.Reading(Account("a", Cli.CLAUDE, "a"), back, true)
        assertEquals(listOf(9L, 5L), back.windows.map(r::readAt))
    }

    @Test
    fun aRoundedNumberIsNeitherNothingNorAll() {
        fun used(percent: Double) =
            Usage.codex(JSONObject("""{"result":{"rateLimits":{"primary":{"usedPercent":$percent,"windowDurationMins":300}}}}""")).single().used
        assertEquals(listOf(0, 1, 99, 100), listOf(0.0, 0.2, 99.7, 100.0).map(::used))
        assertTrue(Usage.antigravity("").isEmpty())
    }
}
