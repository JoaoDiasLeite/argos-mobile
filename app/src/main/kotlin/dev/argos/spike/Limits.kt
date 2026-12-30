package dev.argos.spike

/**
 * What the limits page says about a plan's window: how far into its time it is, whether it
 * lasts until it renews at the pace so far, and which one needs attention. The same rules as
 * the desktop app's (limits-pure.ts). Every function takes the clock, so that a reading ages
 * on screen as it should.
 */
object Limits {
    private const val MIN = 60_000L

    enum class Level { Ok, Warn, High }

    /** [endsAt] is null when the window lasts until it renews. */
    data class Pace(val endsAt: Long?)

    enum class Note { Renewed, UsedUp, Unused, MayBeOver, Ends, Near, NearLasts, High, HighLasts, Lasts }

    /** One account and what is known of its plan. */
    data class Reading(val account: Account, val report: Usage.Report?, val default: Boolean, val signedOut: Boolean = false) {
        val windows: List<Usage.Window> get() = report?.windows.orEmpty()

        fun readAt(window: Usage.Window): Long = if (window.at > 0) window.at else report?.at ?: 0
    }

    sealed interface Summary {
        /** [room] are the default accounts with nothing close to its end. */
        data class Alert(val level: Level, val reading: Reading, val window: Usage.Window, val endsAt: Long?, val room: List<Account>) : Summary

        /** [partial]: a limit that may matter is not known. */
        data class Calm(val partial: Boolean) : Summary
        data object Unknown : Summary
    }

    /** It began anew after it was read: its number no longer holds. */
    fun renewed(w: Usage.Window, now: Long): Boolean = w.resetsAt in 1..now

    private fun elapsed(w: Usage.Window, at: Long): Long? =
        if (w.resetsAt <= at || w.minutes <= 0) null else (w.minutes * MIN - (w.resetsAt - at)).coerceAtLeast(0)

    /** How much of the window's time is gone, 0 to 1; null when it is not known. */
    fun gone(w: Usage.Window, now: Long): Float? = elapsed(w, now)?.let { it.toFloat() / (w.minutes * MIN) }

    /**
     * Null with too little to go on: nothing used, or under 5% (or ten minutes) of its time gone.
     * The rate is the one when it was read: measured up to now, an old reading would seem to
     * slow down and drop its own warning. So the end can be in the past.
     */
    fun pace(w: Usage.Window, now: Long, readAt: Long): Pace? {
        if (renewed(w, now) || w.used <= 0 || w.used >= 100) return null
        val at = minOf(readAt, now)
        val elapsed = elapsed(w, at) ?: return null
        if (elapsed < maxOf(10 * MIN, w.minutes * MIN / 20)) return null
        val end = at + (100 - w.used) * elapsed / w.used
        return Pace(end.takeIf { it < w.resetsAt })
    }

    fun level(w: Usage.Window, now: Long, readAt: Long): Level = when {
        renewed(w, now) -> Level.Ok
        w.used >= 90 -> Level.High
        w.used >= 70 -> Level.Warn
        // The floor keeps a short burst at the start of a window from raising a warning.
        w.used >= 25 && pace(w, now, readAt)?.endsAt != null -> Level.Warn
        else -> Level.Ok
    }

    /** What is said under the bar. Whatever [level] colours is said here in words too. */
    fun note(w: Usage.Window, now: Long, readAt: Long): Note? {
        if (renewed(w, now)) return Note.Renewed
        if (w.used >= 100) return Note.UsedUp
        if (w.used <= 0) return Note.Unused
        val pace = pace(w, now, readAt)
        if (pace?.endsAt != null) return if (pace.endsAt <= now) Note.MayBeOver else Note.Ends
        return when (level(w, now, readAt)) {
            Level.High -> if (pace != null) Note.NearLasts else Note.Near
            Level.Warn -> if (pace != null) Note.HighLasts else Note.High
            Level.Ok -> if (pace != null) Note.Lasts else null
        }
    }

    /** The one limit that needs attention: the highest level, then the earliest end, then the fullest. */
    fun summarize(readings: List<Reading>, now: Long): Summary {
        val live = readings.flatMap { r -> r.windows.filter { !renewed(it, now) }.map { r to it } }
        if (live.isEmpty()) return Summary.Unknown
        val room = readings.filter { r ->
            r.default && !r.signedOut && r.windows.isNotEmpty() &&
                r.windows.all { !renewed(it, now) && level(it, now, r.readAt(it)) == Level.Ok }
        }.map { it.account }
        return live
            .map { (r, w) -> Summary.Alert(level(w, now, r.readAt(w)), r, w, pace(w, now, r.readAt(w))?.endsAt, room) }
            .filter { it.level != Level.Ok }
            .minWithOrNull(
                compareByDescending<Summary.Alert> { it.level }
                    .thenBy { if (it.window.used >= 100) 0L else it.endsAt ?: Long.MAX_VALUE }
                    .thenByDescending { it.window.used },
            )
            ?: Summary.Calm(readings.any { unread(it, now) })
    }

    /** It has no number that holds now. A second account that is signed out has no limit to miss. */
    private fun unread(r: Reading, now: Long): Boolean =
        if (r.windows.isEmpty()) r.default || !r.signedOut else r.windows.all { renewed(it, now) }
}
