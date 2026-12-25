package dev.argos.spike

import android.content.Context
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.time.Instant
import java.util.Date
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * How much of an account's plan is spent, as its own CLI tells it. Codex and
 * Antigravity are asked with a command of theirs that spends nothing. Claude
 * Code has none; it says it along with an answer, so what is shown of it is
 * from the last conversation. No sign-in is read for this.
 */
object Usage {
    /** [minutes] is how long the window is, 0 when the CLI does not say; [resetsAt] is in milliseconds, 0 when unknown. */
    data class Window(val minutes: Int, val used: Int, val resetsAt: Long, val group: String = "")

    data class Report(val windows: List<Window>, val at: Long) {
        /** Those not begun anew since they were read. */
        fun live(now: Long): List<Window> = windows.filter { it.resetsAt == 0L || it.resetsAt > now }

        fun fullest(now: Long): Window? = live(now).maxByOrNull { it.used }
    }

    const val HIGH = 85
    const val FULL = 95

    /** The least time between two questions to the same CLI. */
    private const val EVERY_MS = 5 * 60_000L

    private val reports = mutableStateMapOf<String, Report>()
    private val asked = mutableMapOf<String, Long>()

    fun of(account: Account): Report? = reports[account.id]

    fun load(ctx: Context) {
        prefs(ctx).all.forEach { (id, text) -> read(text as? String)?.let { reports[id] = it } }
    }

    fun forget(ctx: Context, account: Account) {
        reports.remove(account.id)
        asked.remove(account.id)
        prefs(ctx).edit().remove(account.id).apply()
    }

    private fun keep(ctx: Context, account: Account, windows: List<Window>) {
        if (windows.isEmpty() || account !in Accounts.list) return
        val report = Report(windows, System.currentTimeMillis())
        reports[account.id] = report
        prefs(ctx).edit().putString(account.id, write(report)).apply()
    }

    /** What came with an answer of Claude Code. Main thread. */
    fun heard(ctx: Context, account: Account, event: JSONObject) {
        val said = claude(event)
        if (said.isEmpty()) return
        // A line may tell of one window alone: the others stay as they were last told.
        val before = of(account)?.windows.orEmpty().filter { old -> said.none { it.minutes == old.minutes } }
        keep(ctx, account, (said + before).sortedBy { it.minutes })
    }

    /** What `agy usage --json`, run anyway to know who is signed in, answered. Any thread. */
    fun heard(ctx: Context, account: Account, output: String) {
        val said = antigravity(output)
        Background.main { keep(ctx, account, said) }
    }

    /** Asks Codex, for each account signed in and not asked in a while. Main thread. */
    fun refresh(ctx: Context) {
        val app = ctx.applicationContext
        val now = System.currentTimeMillis()
        Accounts.list.filter { it.cli == Cli.CODEX && Accounts.auth[it.id] is AuthState.SignedIn }.forEach { account ->
            if (now - (asked[account.id] ?: 0) < EVERY_MS) return@forEach
            asked[account.id] = now
            Background.io.execute {
                val said = askCodex(Guest(app), account)
                Background.main { keep(app, account, said) }
            }
        }
    }

    internal val CODEX_LINES = listOf(
        """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"clientInfo":{"name":"argos","title":"Argos","version":"1"}}}""",
        """{"jsonrpc":"2.0","method":"initialized"}""",
        """{"jsonrpc":"2.0","id":2,"method":"account/rateLimits/read","params":{}}""",
    )

    /** `codex app-server` speaks in lines for as long as it is let; it is ended with its answer. */
    private fun askCodex(guest: Guest, account: Account): List<Window> {
        var said = emptyList<Window>()
        try {
            val builder = ProcessBuilder(guest.argv("codex app-server 2>/dev/null"))
            builder.environment().apply {
                clear()
                putAll(guest.env(account.env))
            }
            val process = builder.start()
            val reader = thread(name = "codex-usage") {
                try {
                    process.inputStream.bufferedReader().useLines { lines ->
                        val answer = lines.mapNotNull(TalkTurn::event).firstOrNull { it.optInt("id") == 2 }
                        if (answer != null) said = codex(answer)
                    }
                } catch (_: Exception) {
                    // Ended meanwhile: nothing was said.
                }
                process.destroy()
            }
            runCatching {
                process.outputStream.bufferedWriter().apply {
                    CODEX_LINES.forEach { write(it + "\n") }
                    flush()
                }
            }
            if (!process.waitFor(20, TimeUnit.SECONDS)) process.destroy()
            reader.join(2_000)
        } catch (_: Exception) {
            // No limits to show; the account works the same.
        }
        return said
    }

    private const val HOURS_5 = 300
    private const val WEEK = 7 * 24 * 60

    /** A `rate_limit_event` line of Claude Code 2.1.358. */
    internal fun claude(event: JSONObject): List<Window> {
        val all = event.optJSONObject("rate_limit_info")?.optJSONObject("unifiedWindows") ?: return emptyList()
        return listOf("five_hour" to HOURS_5, "seven_day" to WEEK).mapNotNull { (name, minutes) ->
            val one = all.optJSONObject(name) ?: return@mapNotNull null
            val used = one.optDouble("utilization")
            if (used.isNaN()) null else Window(minutes, percent(used * 100), one.optLong("resetsAt") * 1000)
        }
    }

    /** The answer of Codex's `account/rateLimits/read`. */
    internal fun codex(answer: JSONObject): List<Window> {
        val limits = answer.optJSONObject("result")?.optJSONObject("rateLimits") ?: return emptyList()
        return listOf("primary", "secondary").mapNotNull { name ->
            val one = limits.optJSONObject(name) ?: return@mapNotNull null
            val used = one.optDouble("usedPercent")
            if (used.isNaN()) null else Window(one.optInt("windowDurationMins"), percent(used), one.optLong("resetsAt") * 1000)
        }
    }

    /** What `agy usage --json` prints. */
    internal fun antigravity(output: String): List<Window> {
        val at = output.indexOf('{')
        val groups = try {
            if (at < 0) null else JSONObject(output.substring(at)).optJSONObject("command")?.optJSONObject("data")?.optJSONArray("groups")
        } catch (_: Exception) {
            null
        } ?: return emptyList()
        return (0 until groups.length()).mapNotNull { groups.optJSONObject(it) }.flatMap { group ->
            val buckets = group.optJSONArray("buckets") ?: JSONArray()
            (0 until buckets.length()).mapNotNull { buckets.optJSONObject(it) }.mapNotNull { bucket ->
                val left = bucket.optDouble("remaining_fraction")
                if (left.isNaN()) return@mapNotNull null
                val minutes = when (bucket.optString("window")) {
                    "5h" -> HOURS_5
                    "weekly" -> WEEK
                    else -> 0
                }
                // One never used carries the year 1970, which is no time at all.
                val reset = runCatching { Instant.parse(bucket.optString("reset_time")).toEpochMilli() }.getOrDefault(0)
                Window(minutes, percent((1 - left) * 100), if (reset > 86_400_000L) reset else 0, group.optString("name"))
            }
        }
    }

    private fun percent(value: Double) = Math.round(value).toInt().coerceIn(0, 100)

    internal fun write(report: Report): String = JSONObject().put("at", report.at).put(
        "windows",
        JSONArray().apply {
            report.windows.forEach {
                put(JSONObject().put("minutes", it.minutes).put("used", it.used).put("resetsAt", it.resetsAt).put("group", it.group))
            }
        },
    ).toString()

    internal fun read(text: String?): Report? = try {
        val whole = JSONObject(text!!)
        val all = whole.getJSONArray("windows")
        Report(
            (0 until all.length()).map { all.getJSONObject(it) }
                .map { Window(it.getInt("minutes"), it.getInt("used"), it.getLong("resetsAt"), it.optString("group")) },
            whole.getLong("at"),
        )
    } catch (_: Exception) {
        null
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("usage", Context.MODE_PRIVATE)
}

@Composable
fun windowName(window: Usage.Window): String {
    val name = when {
        window.minutes in 1..1439 -> stringResource(R.string.usage_hours, (window.minutes + 30) / 60)
        window.minutes in 10_000..10_100 -> stringResource(R.string.usage_week)
        window.minutes > 0 -> stringResource(R.string.usage_days, window.minutes / 1440)
        else -> stringResource(R.string.usage_plan)
    }
    return if (window.group.isEmpty()) name else window.group + ", " + name
}

/** "5 hours 42% · week 13%", or null when nothing is known. */
@Composable
fun usageLine(account: Account): String? {
    val live = Usage.of(account)?.live(System.currentTimeMillis()).orEmpty()
    if (live.isEmpty()) return null
    val parts = mutableListOf<String>()
    for (window in live) parts += windowName(window) + " " + window.used + "%"
    return parts.joinToString(" · ")
}

/** Said when the plan of [account] is close to spent, with when it begins again. Nothing before that. */
@Composable
fun UsageNotice(account: Account, modifier: Modifier = Modifier) {
    val c = LocalArgos.current
    val window = Usage.of(account)?.fullest(System.currentTimeMillis())?.takeIf { it.used >= Usage.HIGH } ?: return
    val name = windowName(window)
    val text = if (window.resetsAt == 0L) {
        stringResource(R.string.usage_high, window.used, name)
    } else {
        // The day too when it is not within the next one.
        val soon = window.resetsAt - System.currentTimeMillis() < 86_400_000L
        val format = if (soon) DateFormat.getTimeInstance(DateFormat.SHORT) else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        stringResource(R.string.usage_high_until, window.used, name, format.format(Date(window.resetsAt)))
    }
    Text(text, modifier.padding(vertical = 4.dp), color = if (window.used >= Usage.FULL) c.error else c.warn, fontSize = 12.5.sp, lineHeight = 17.sp)
}
