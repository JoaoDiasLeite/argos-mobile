package dev.argos.spike

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

/**
 * Reads when a task is for in what was written, in Portuguese or English:
 * "ligar ao João amanhã às 9h30", "deploy on friday 5pm", "daqui a 20 minutos".
 */
object When {
    enum class Repeat { None, Daily, Weekdays, Weekly }

    /** [text] is what was written without the part that said when. */
    data class Found(val at: LocalDateTime, val repeat: Repeat, val text: String)

    /** A day without an hour is for the morning. */
    private val MORNING = LocalTime.of(9, 0)

    private val DAYS = listOf(
        DayOfWeek.MONDAY to "segunda(?:-feira)?|monday", DayOfWeek.TUESDAY to "terca(?:-feira)?|tuesday",
        DayOfWeek.WEDNESDAY to "quarta(?:-feira)?|wednesday", DayOfWeek.THURSDAY to "quinta(?:-feira)?|thursday",
        DayOfWeek.FRIDAY to "sexta(?:-feira)?|friday", DayOfWeek.SATURDAY to "sabado|saturday", DayOfWeek.SUNDAY to "domingo|sunday",
    )
    private val NAMES = DAYS.joinToString("|") { it.second }

    // Each is matched on the text without accents or capitals, which keeps every letter in its place.
    private val AFTER = Regex("\\b(?:daqui a|dentro de|in) (\\d{1,3}|uma?|an?) ?(minutos?|min|minutes?|horas?|h|hours?|dias?|days?|semanas?|weeks?)\\b")
    private val EVERY = Regex("\\b(?:(todos os dias|every ?day|daily)|(dias uteis|every weekday|weekdays)|(?:todas as|todos os|every) ($NAMES)s?)\\b")
    private val DATE = Regex("\\b(?:(?:no )?dia |on )?(\\d{1,2})/(\\d{1,2})(?:/(\\d{4}))?\\b")
    private val DAY = Regex("\\b(?:(depois de amanha|day after tomorrow)|(amanha|tomorrow)|(hoje|today)|(esta noite|logo a noite|tonight)|(?:(?:na |no |on |this |next |proxima |proximo )?($NAMES)))\\b")
    private val HOUR = Regex(
        "\\b(?:as |a |pelas |at )?(?:(\\d{1,2})[:h](\\d{2})\\b|(\\d{1,2}) ?(am|pm|h)\\b|(?<=as |pelas |at )(\\d{1,2})\\b(?![/:]))( ?(?:am|pm)\\b)?",
    )
    private val NOON = Regex("\\b(?:ao |at )?(?:(meio[- ]dia|noon)|(?:a )?(meia[- ]noite|midnight))\\b")
    private val PART = Regex("\\b(?:(?:de|da|na|in the|this|a) )?(?:(manha|morning)|(tarde|afternoon)|(noite|evening))\\b")

    fun read(text: String, now: LocalDateTime): Found? {
        val plain = Search.plain(text)
        val taken = mutableListOf<IntRange>()
        fun find(rule: Regex): MatchResult? =
            rule.findAll(plain).firstOrNull { m -> taken.none { m.range.first <= it.last && it.first <= m.range.last } }?.also { taken += it.range }

        find(AFTER)?.let { m ->
            val n = m.groupValues[1].toLongOrNull() ?: 1
            val unit = m.groupValues[2]
            val at = when {
                unit.startsWith("m") -> now.plusMinutes(n)
                unit.startsWith("h") -> now.plusHours(n)
                unit.startsWith("d") -> now.plusDays(n)
                else -> now.plusWeeks(n)
            }
            return Found(at.withSecond(0).withNano(0), Repeat.None, without(text, taken))
        }

        var repeat = Repeat.None
        var day: LocalDate? = null
        var evening = false
        find(EVERY)?.let { m ->
            repeat = if (m.groupValues[1].isNotEmpty()) Repeat.Daily else if (m.groupValues[2].isNotEmpty()) Repeat.Weekdays else Repeat.Weekly
            if (repeat == Repeat.Weekly) day = next(m.groupValues[3], now.toLocalDate(), today = true)
        }
        if (repeat == Repeat.None) {
            find(DATE)?.let { m ->
                val year = m.groupValues[3].toIntOrNull()
                val date = runCatching { LocalDate.of(year ?: now.year, m.groupValues[2].toInt(), m.groupValues[1].toInt()) }.getOrNull()
                if (date == null) taken.removeAt(taken.lastIndex)
                // Without a year it is the next one there is.
                day = if (date != null && year == null && date < now.toLocalDate()) date.plusYears(1) else date
            }
            if (day == null) {
                find(DAY)?.let { m ->
                    val g = m.groupValues
                    evening = g[4].isNotEmpty()
                    day = when {
                        g[1].isNotEmpty() -> now.toLocalDate().plusDays(2)
                        g[2].isNotEmpty() -> now.toLocalDate().plusDays(1)
                        g[3].isNotEmpty() || evening -> now.toLocalDate()
                        else -> next(g[5], now.toLocalDate(), today = false)
                    }
                }
            }
        }

        var time: LocalTime? = null
        find(NOON)?.let { m -> time = if (m.groupValues[1].isNotEmpty()) LocalTime.NOON else LocalTime.MIDNIGHT }
        if (time == null) {
            find(HOUR)?.let { m ->
                val g = m.groupValues
                var hour = listOf(g[1], g[3], g[5]).first { it.isNotEmpty() }.toInt()
                val half = g[4].takeIf { it == "am" || it == "pm" } ?: g[6].trim()
                if (half == "pm" && hour < 12) hour += 12
                if (half == "am" && hour == 12) hour = 0
                time = runCatching { LocalTime.of(hour, g[2].toIntOrNull() ?: 0) }.getOrNull()
                if (time == null) taken.removeAt(taken.lastIndex)
            }
        }
        // "de manhã", "in the afternoon": alone they say an hour, beside one they say which half of the day.
        if (day != null || time != null) {
            find(PART)?.let { m ->
                val g = m.groupValues
                val given = time
                time = when {
                    given != null -> if (g[1].isEmpty() && given.hour in 1..11) given.plusHours(12) else given
                    g[1].isNotEmpty() -> MORNING
                    g[2].isNotEmpty() -> LocalTime.of(15, 0)
                    else -> LocalTime.of(21, 0)
                }
            }
        }
        if (evening) time = time?.let { if (it.hour in 1..11) it.plusHours(12) else it } ?: LocalTime.of(21, 0)
        if (day == null && time == null && repeat == Repeat.None) return null

        var at = LocalDateTime.of(day ?: now.toLocalDate(), time ?: MORNING)
        if (repeat != Repeat.None) {
            at = following(at, repeat, now)
        } else if (at <= now) {
            // An hour that has gone by is tomorrow's; "today", with no hour, is for within the hour.
            at = if (day == null) at.plusDays(1) else if (time == null) now.plusHours(1).withSecond(0).withNano(0) else at
        }
        return Found(at, repeat, without(text, taken))
    }

    /** [at], moved on until it is after [now] and on a day of the repetition. */
    fun following(at: LocalDateTime, repeat: Repeat, now: LocalDateTime): LocalDateTime {
        if (repeat == Repeat.None) return at
        var next = at
        // Straight to about now: it may have been a long time.
        if (next < now) {
            val days = java.time.temporal.ChronoUnit.DAYS.between(next, now)
            next = next.plusDays(if (repeat == Repeat.Weekly) days / 7 * 7 else days)
        }
        while (next <= now || (repeat == Repeat.Weekdays && next.dayOfWeek >= DayOfWeek.SATURDAY)) {
            next = next.plusDays(if (repeat == Repeat.Weekly) 7 else 1)
        }
        return next
    }

    private fun next(name: String, from: LocalDate, today: Boolean): LocalDate {
        val day = DAYS.first { Regex(it.second).matches(name) }.first
        return from.with(if (today) TemporalAdjusters.nextOrSame(day) else TemporalAdjusters.next(day))
    }

    private fun without(text: String, taken: List<IntRange>): String {
        val left = StringBuilder(text)
        taken.sortedByDescending { it.first }.forEach { left.replace(it.first, it.last + 1, "") }
        // What was only a when keeps its words: a task needs some.
        return left.toString().replace(Regex("[ \\t]{2,}"), " ").trim(' ', ',', '-', '\n').ifEmpty { text.trim() }
    }
}
