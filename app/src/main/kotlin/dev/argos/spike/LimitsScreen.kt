package dev.argos.spike

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The limits of every plan in one place: what needs attention, then each CLI with its accounts. */
@Composable
fun LimitsScreen() {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    val context = LocalContext.current
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            // Behind another app there is nobody to read for.
            if (Attention.front) Usage.renew(context, force = false)
            delay(60_000)
        }
    }
    val readings = limitReadings()

    TopBar(stringResource(R.string.limits_title), onBack = { Nav.pop() }) {
        val busy = readings.any { Usage.reading(it.account) }
        IconBtn(Icons.Refresh, stringResource(R.string.limits_refresh), tint = if (busy) c.text2 else c.text1) {
            now = System.currentTimeMillis()
            Usage.renew(context, force = true)
        }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = m.gutter, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SummaryBlock(Limits.summarize(readings, now), now)
        readings.groupBy { it.account.cli }.forEach { (cli, accounts) -> CliLimits(cli, accounts, now) }
        if (readings.any { it.windows.isNotEmpty() }) Helper(stringResource(R.string.limits_legend))
        Spacer(Modifier.height(12.dp))
    }
}

/** Every account of the CLIs that are on and installed, the default one of each first. */
fun limitReadings(): List<Limits.Reading> = ChatTarget.available().flatMap { cli ->
    val default = Settings.defaultAccount(cli)
    Accounts.list.filter { it.cli == cli }.sortedByDescending { it == default }.map {
        Limits.Reading(it, Usage.of(it), it == default, Accounts.auth[it.id] == AuthState.SignedOut)
    }
}

/** What the summary says in one line. */
@Composable
fun limitsLine(summary: Limits.Summary, now: Long): String = when (summary) {
    Limits.Summary.Unknown -> stringResource(R.string.limits_unknown)
    is Limits.Summary.Calm -> stringResource(if (summary.partial) R.string.limits_calm_partial else R.string.limits_calm)
    is Limits.Summary.Alert -> {
        val who = accountWithCli(summary.reading.account)
        val window = windowInline(summary.window)
        when {
            summary.window.used >= 100 -> stringResource(R.string.limits_alert_used_up, who, window)
            summary.endsAt == null -> stringResource(R.string.limits_alert_high, who, summary.window.used, window)
            summary.endsAt <= now -> stringResource(R.string.limits_alert_maybe, who, window)
            else -> stringResource(R.string.limits_alert_ends, who, window, moment(summary.endsAt, now))
        }
    }
}

@Composable
private fun SummaryBlock(summary: Limits.Summary, now: Long) {
    val c = LocalArgos.current
    val line = limitsLine(summary, now)
    if (summary !is Limits.Summary.Alert) {
        Text(line, color = c.text1, fontSize = 14.sp, lineHeight = 20.sp)
        return
    }
    val details = mutableListOf<String>()
    if (summary.window.resetsAt > now) details += stringResource(R.string.limits_renews, moment(summary.window.resetsAt, now)) + "."
    if (summary.room.isNotEmpty()) {
        val names = mutableListOf<String>()
        for (account in summary.room) names += accountWithCli(account)
        details += stringResource(R.string.limits_room, names.joinToString(", "))
    }
    Block(kind = if (summary.level == Limits.Level.High) BlockKind.Error else BlockKind.Warn) {
        Text(line, color = c.text0, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)
        if (details.isNotEmpty()) {
            Text(details.joinToString(" "), color = c.text1, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun CliLimits(cli: Cli, accounts: List<Limits.Reading>, now: Long) {
    val c = LocalArgos.current
    Column(
        Modifier.fillMaxWidth().background(c.bg1, SurfaceShape).border(1.dp, c.border, SurfaceShape).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.of(cli), null, tint = c.text1, modifier = Modifier.size(18.dp))
            Text(
                cli.label, color = c.text0, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 8.dp).semantics { heading() },
            )
        }
        accounts.forEachIndexed { index, reading ->
            if (index > 0) Hairline()
            AccountLimits(reading, named = accounts.size > 1, now)
        }
    }
}

@Composable
private fun AccountLimits(reading: Limits.Reading, named: Boolean, now: Long) {
    val c = LocalArgos.current
    val context = LocalContext.current
    val account = reading.account
    val auth = Accounts.auth[account.id]
    val plan = (auth as? AuthState.SignedIn)?.plan?.replaceFirstChar { it.uppercase() }
    if (named || plan != null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (named) Text(account.name, Modifier.weight(1f, fill = false), color = c.text0, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            if (plan != null) Chip(plan)
        }
    }

    reading.windows.groupBy { it.group }.forEach { (group, windows) ->
        if (group.isNotEmpty()) Text(group, color = c.text1, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        if (group.isNotEmpty() && windows.all { it.used <= 0 }) {
            Helper(stringResource(R.string.limits_unused))
        } else {
            windows.sortedBy { if (it.minutes > 0) it.minutes else Int.MAX_VALUE }.forEach { WindowBar(it, reading.readAt(it), now) }
        }
    }

    if (reading.signedOut) {
        val title = stringResource(R.string.acc_sign_in_title, account.cli.label)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Helper(stringResource(R.string.acc_signed_out), Modifier.weight(1f))
            GhostButton(stringResource(R.string.acc_sign_in)) { signIn(context, account, title) }
        }
    }
    val read = reading.windows.minOfOrNull { reading.readAt(it) }
    val foot = when {
        Usage.reading(account) || auth == AuthState.Checking && read == null -> stringResource(R.string.limits_reading)
        read != null && account.cli == Cli.CLAUDE -> stringResource(R.string.limits_from_answer, ago(read))
        read != null && !reading.signedOut && Usage.failed(account) -> stringResource(R.string.limits_failed_kept, ago(read))
        read != null -> stringResource(R.string.limits_read, ago(read))
        reading.signedOut -> return
        account.cli == Cli.CLAUDE -> stringResource(R.string.limits_claude_none)
        else -> stringResource(R.string.limits_none, account.cli.label)
    }
    Helper(foot)
}

@Composable
private fun WindowBar(w: Usage.Window, readAt: Long, now: Long) {
    val c = LocalArgos.current
    val old = Limits.renewed(w, now)
    val level = Limits.level(w, now, readAt)
    val tint = when {
        old -> c.text2
        level == Limits.Level.High -> c.error
        level == Limits.Level.Warn -> c.warn
        else -> c.success
    }
    val words = if (level == Limits.Level.Ok) c.text1 else tint
    val ends = Limits.pace(w, now, readAt)?.endsAt
    val note = when (Limits.note(w, now, readAt)) {
        Limits.Note.Renewed -> stringResource(R.string.limits_renewed)
        Limits.Note.UsedUp -> stringResource(R.string.limits_used_up)
        Limits.Note.Unused -> stringResource(R.string.limits_unused)
        Limits.Note.MayBeOver -> stringResource(R.string.limits_maybe_over)
        Limits.Note.Ends -> stringResource(R.string.limits_ends, moment(ends ?: now, now))
        Limits.Note.Near -> stringResource(R.string.limits_near)
        Limits.Note.NearLasts -> stringResource(R.string.limits_near_lasts)
        Limits.Note.High -> stringResource(R.string.limits_high)
        Limits.Note.HighLasts -> stringResource(R.string.limits_high_lasts)
        Limits.Note.Lasts -> stringResource(R.string.limits_lasts)
        null -> null
    }
    // One thing to a screen reader: the name, the number and what they mean.
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(windowTitle(w), Modifier.weight(1f), color = c.text0, fontSize = 14.sp)
            Text("${w.used}%", color = if (old) c.text2 else words, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(16.dp), contentAlignment = Alignment.CenterStart) {
            Box(Modifier.fillMaxWidth().height(8.dp).background(c.bg3, SurfaceShape))
            if (w.used > 0) Box(Modifier.fillMaxWidth(w.used.coerceAtMost(100) / 100f).height(8.dp).background(tint, SurfaceShape))
            Limits.gone(w, now)?.let { gone ->
                Box(Modifier.offset(x = (maxWidth - 2.dp) * gone).width(2.dp).fillMaxHeight().background(c.text0))
            }
        }
        if (note != null) SmallLine(note, words)
        if (w.resetsAt > now) SmallLine(stringResource(R.string.limits_renews, moment(w.resetsAt, now)), c.text2)
    }
}

@Composable
private fun SmallLine(text: String, color: Color) {
    Text(text, color = color, fontSize = 12.5.sp, lineHeight = 17.sp)
}

/** "Claude Code", or "Claude Code (Work)" where the CLI has several accounts. */
@Composable
private fun accountWithCli(account: Account): String =
    if (Accounts.list.count { it.cli == account.cli } > 1) "${account.cli.label} (${account.name})" else account.cli.label

private const val DAY = 1440
private val WEEK = 10_000..10_100

/** Named by its length: a window's place says nothing, and a free plan of Codex has one of 30 days. */
@Composable
private fun windowTitle(w: Usage.Window): String = when {
    w.minutes in WEEK -> stringResource(R.string.limits_week)
    w.minutes >= 2 * DAY -> stringResource(R.string.usage_days, w.minutes / DAY)
    w.minutes > 0 -> stringResource(R.string.limits_session, (w.minutes + 30) / 60)
    else -> stringResource(R.string.limits_other)
}

/** The same inside a sentence, with the models it is for. */
@Composable
private fun windowInline(w: Usage.Window): String {
    val name = when {
        w.minutes in WEEK -> stringResource(R.string.usage_week)
        w.minutes >= 2 * DAY -> stringResource(R.string.limits_in_days, w.minutes / DAY)
        w.minutes > 0 -> stringResource(R.string.limits_in_session, (w.minutes + 30) / 60)
        else -> stringResource(R.string.limits_in_other)
    }
    return if (w.group.isEmpty()) name else "$name (${w.group})"
}

/** "at 17:21", "Sat at 17:21" or "12 Jan at 17:21", as far as it is from [now]. */
@Composable
private fun moment(at: Long, now: Long): String {
    val locale = Locale.getDefault()
    val time = DateFormat.getTimeInstance(DateFormat.SHORT, locale).format(Date(at))
    val day = SimpleDateFormat("yyyyMMdd", Locale.ROOT)
    if (day.format(Date(at)) == day.format(Date(now))) return stringResource(R.string.limits_at, time)
    val near = at - now in -6 * 86_400_000L..6 * 86_400_000L
    return stringResource(R.string.limits_at_day, SimpleDateFormat(if (near) "EEE" else "d MMM", locale).format(Date(at)), time)
}
