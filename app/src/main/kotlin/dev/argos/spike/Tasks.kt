package dev.argos.spike

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID

/** Something to do, or to remember. [dueAt] is 0 for one with no reminder. */
data class Task(
    val id: String,
    val text: String,
    val dueAt: Long = 0,
    val repeat: When.Repeat = When.Repeat.None,
    val doneAt: Long = 0,
) {
    val done: Boolean get() = doneAt > 0
}

/** The user's tasks. They stay on the phone; the reminder of each is an alarm of Android's. */
object Tasks {
    val list = mutableStateListOf<Task>()

    private const val CHANNEL = "tasks"
    private const val ID = 3

    /** Tasks done are kept for a while, in case the tap was a mistake. */
    private const val KEEP_DONE = 30

    private val open get() = list.filter { !it.done }

    val pending: List<Task> get() = open.sortedWith(compareBy({ it.dueAt == 0L }, { it.dueAt }))
    val done: List<Task> get() = list.filter { it.done }.sortedByDescending { it.doneAt }

    fun load(ctx: Context) {
        if (list.isNotEmpty()) return
        list += read(prefs(ctx).getString("list", null))
    }

    fun now(): LocalDateTime = LocalDateTime.now()

    fun millis(at: LocalDateTime): Long = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun local(millis: Long): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault())

    /** Adds what was written, with the time it says if it says one. */
    fun add(ctx: Context, text: String) {
        if (text.isBlank()) return
        val found = When.read(text, now())
        put(ctx, Task(UUID.randomUUID().toString(), (found?.text ?: text).trim(), found?.let { millis(it.at) } ?: 0, found?.repeat ?: When.Repeat.None))
    }

    /** Adds [task], or takes the place of the one with its id. */
    fun put(ctx: Context, task: Task) {
        val at = list.indexOfFirst { it.id == task.id }
        if (at >= 0) list[at] = task else list.add(0, task)
        done.drop(KEEP_DONE).forEach { old -> list.removeAll { it.id == old.id } }
        store(ctx)
        plan(ctx, task)
        manager(ctx).cancel(task.id, ID)
    }

    /** Done; or, for one that repeats, done until its next time. */
    fun finish(ctx: Context, task: Task) {
        if (task.repeat == When.Repeat.None) {
            put(ctx, task.copy(doneAt = System.currentTimeMillis()))
        } else {
            val from = if (task.dueAt > System.currentTimeMillis()) local(task.dueAt) else now()
            put(ctx, task.copy(dueAt = millis(When.following(local(task.dueAt), task.repeat, from))))
        }
    }

    fun remove(ctx: Context, task: Task) {
        list.removeAll { it.id == task.id }
        store(ctx)
        plan(ctx, task.copy(dueAt = 0))
        manager(ctx).cancel(task.id, ID)
    }

    /** Android forgets the alarms when the phone is off, and when the app is updated. */
    fun planAll(ctx: Context) = open.forEach { plan(ctx, it) }

    private fun alarm(ctx: Context, id: String): PendingIntent = PendingIntent.getBroadcast(
        ctx, 0,
        Intent(ctx, TaskReceiver::class.java).setAction(TaskReceiver.DUE).setData(address(id)),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun address(id: String): Uri = Uri.Builder().scheme("argos").authority("task").appendPath(id).build()

    private fun plan(ctx: Context, task: Task) {
        val alarms = ctx.getSystemService(AlarmManager::class.java) ?: return
        val intent = alarm(ctx, task.id)
        if (task.done || task.dueAt == 0L || task.dueAt < prefs(ctx).getLong("told-" + task.id, 0) + 1) {
            alarms.cancel(intent)
        } else {
            // To the minute would need a permission of its own; this one may come a few minutes late.
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, task.dueAt, intent)
        }
    }

    /** The time of a task came. */
    internal fun remind(ctx: Context, id: String) {
        val task = list.firstOrNull { it.id == id && !it.done && it.dueAt > 0 } ?: return
        // One moved to later since the alarm was set waits for its own.
        if (task.dueAt > System.currentTimeMillis() + 60_000) return plan(ctx, task)
        prefs(ctx).edit().putLong("told-$id", task.dueAt).apply()
        // One that repeats goes on to its next time whether or not this one is answered.
        if (task.repeat != When.Repeat.None) finish(ctx, task)
        val manager = manager(ctx)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.task_channel), NotificationManager.IMPORTANCE_HIGH))
        val show = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, AppActivity::class.java).setData(address(id)).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        fun action(what: String, label: Int) = Notification.Action.Builder(
            null, ctx.getString(label),
            PendingIntent.getBroadcast(
                ctx, 0, Intent(ctx, TaskReceiver::class.java).setAction(what).setData(address(id)),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        ).build()
        manager.notify(
            id, ID,
            Notification.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat_argos).setContentTitle(ctx.getString(R.string.task_due))
                .setContentText(task.text).setStyle(Notification.BigTextStyle().bigText(task.text)).setContentIntent(show).setAutoCancel(true)
                .addAction(action(TaskReceiver.DONE, R.string.task_done)).addAction(action(TaskReceiver.LATER, R.string.task_later)).build(),
        )
    }

    /** "In an hour", from the reminder. For one that repeats it is this time alone that moves, and not the rest. */
    fun later(ctx: Context, task: Task) {
        val at = System.currentTimeMillis() + 3_600_000
        if (task.repeat == When.Repeat.None) return put(ctx, task.copy(dueAt = at))
        put(ctx, Task(UUID.randomUUID().toString(), task.text, at))
        manager(ctx).cancel(task.id, ID)
    }

    /** "Done", from the reminder. One that repeats is already at its next time. */
    fun finishTold(ctx: Context, task: Task) {
        if (task.repeat == When.Repeat.None) finish(ctx, task) else manager(ctx).cancel(task.id, ID)
    }

    private fun manager(ctx: Context) = ctx.getSystemService(NotificationManager::class.java)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("tasks", Context.MODE_PRIVATE)

    private fun store(ctx: Context) {
        val edit = prefs(ctx).edit().putString("list", write(list))
        prefs(ctx).all.keys.filter { key -> key.startsWith("told-") && list.none { "told-" + it.id == key } }.forEach { edit.remove(it) }
        edit.apply()
        HomeWidget.update(ctx)
    }

    internal fun write(tasks: List<Task>): String = JSONArray().also { all ->
        tasks.forEach {
            all.put(JSONObject().put("id", it.id).put("text", it.text).put("due", it.dueAt).put("repeat", it.repeat.name).put("done", it.doneAt))
        }
    }.toString()

    internal fun read(text: String?): List<Task> = try {
        val all = JSONArray(text ?: "[]")
        (0 until all.length()).mapNotNull { all.optJSONObject(it) }.filter { it.optString("text").isNotBlank() }.map { o ->
            Task(
                o.getString("id"), o.getString("text"), o.optLong("due"),
                When.Repeat.entries.firstOrNull { it.name == o.optString("repeat") } ?: When.Repeat.None, o.optLong("done"),
            )
        }
    } catch (_: Exception) {
        emptyList()
    }

    /** "today 18:00", "Fri 25 Dec, 9:00", in the phone's own words. */
    fun label(ctx: Context, millis: Long): String {
        val at = local(millis)
        val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).format(at)
        val days = java.time.temporal.ChronoUnit.DAYS.between(now().toLocalDate(), at.toLocalDate())
        val day = when (days) {
            0L -> ctx.getString(R.string.day_today)
            1L -> ctx.getString(R.string.day_tomorrow)
            else -> DateTimeFormatter.ofPattern("EEE d MMM", ctx.resources.configuration.locales[0]).format(at)
        }
        return "$day $time"
    }
}

class TaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ctx = context.applicationContext
        val id = intent.data?.lastPathSegment
        val task = Tasks.list.firstOrNull { it.id == id }
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIMEZONE_CHANGED -> Tasks.planAll(ctx)
            DUE -> if (id != null) Tasks.remind(ctx, id)
            DONE -> if (task != null) Tasks.finishTold(ctx, task)
            LATER -> if (task != null) Tasks.later(ctx, task)
        }
    }

    companion object {
        const val DUE = "due"
        const val DONE = "done"
        const val LATER = "later"
    }
}

@Composable
fun TasksScreen() {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    val context = LocalContext.current
    val host = LocalHost.current
    var draft by rememberSaveable { mutableStateOf("") }
    var picked by remember { mutableStateOf<Task?>(null) }
    val now = System.currentTimeMillis()

    fun add() {
        if (draft.isBlank()) return
        host.askForNotifications()
        Tasks.add(context, draft)
        draft = ""
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageHeader(stringResource(R.string.nav_planner), stringResource(R.string.task_subtitle))
        Column(Modifier.padding(horizontal = m.gutter)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextInput(draft, { draft = it }, stringResource(R.string.task_hint), Modifier.weight(1f), singleLine = false, minHeight = 46.dp, maxHeight = 120.dp)
                IconBtn(Icons.Plus, stringResource(R.string.task_add), tint = c.accent) { add() }
            }
            val found = remember(draft) { if (draft.isBlank()) null else When.read(draft, Tasks.now()) }
            Helper(
                if (found == null) stringResource(R.string.task_helper) else stringResource(R.string.task_when, Tasks.label(context, Tasks.millis(found.at)), found.text),
                Modifier.padding(vertical = 8.dp),
            )
        }
        val pending = Tasks.pending
        if (pending.isEmpty()) EmptyState(stringResource(R.string.task_none))
        pending.forEachIndexed { index, task ->
            TaskRow(task, late = task.dueAt in 1 until now, divider = index < pending.size - 1) { picked = task }
        }
        val done = Tasks.done
        if (done.isNotEmpty()) {
            Eyebrow(stringResource(R.string.task_done_list), Modifier.padding(top = m.sectionGap), count = done.size)
            done.forEachIndexed { index, task ->
                ListRow(
                    task.text, divider = index < done.size - 1,
                    trailing = { IconBtn(Icons.Refresh, stringResource(R.string.task_undo), tint = c.text2) { Tasks.put(context, task.copy(doneAt = 0)) } },
                )
            }
        }
        Spacer(Modifier.height(28.dp))
    }
    picked?.let { task -> TaskSheet(task) { picked = null } }
}

@Composable
fun TaskRow(task: Task, late: Boolean, divider: Boolean, onClick: () -> Unit) {
    val c = LocalArgos.current
    val context = LocalContext.current
    ListRow(
        task.text,
        subtitle = if (task.dueAt == 0L) null else Tasks.label(context, task.dueAt) + (task.repeat.label?.let { " · " + stringResource(it) } ?: ""),
        divider = divider,
        leading = { StatusDot(if (late) c.warn else c.text2) },
        trailing = { IconBtn(Icons.Check, stringResource(R.string.task_done), tint = c.text2) { Tasks.finish(context, task) } },
        onClick = onClick,
    )
}

private val When.Repeat.label: Int?
    get() = when (this) {
        When.Repeat.None -> null
        When.Repeat.Daily -> R.string.repeat_daily
        When.Repeat.Weekdays -> R.string.repeat_weekdays
        When.Repeat.Weekly -> R.string.repeat_weekly
    }

@Composable
fun TaskSheet(task: Task, onDone: () -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf(task.text) }
    var due by remember { mutableStateOf(task.dueAt) }
    var repeat by remember { mutableStateOf(task.repeat) }
    var timing by remember { mutableStateOf(false) }
    var repeating by remember { mutableStateOf(false) }
    val none = stringResource(R.string.pick_none)

    Sheet(stringResource(R.string.task_title), onDismiss = onDone) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            TextInput(text, { text = it }, stringResource(R.string.task_hint), Modifier.fillMaxWidth(), singleLine = false, minHeight = 46.dp, maxHeight = 220.dp)
        }
        SettingRow(stringResource(R.string.task_reminder)) {
            SelectTrigger(if (due == 0L) none else Tasks.label(context, due)) { timing = true }
        }
        if (due > 0) {
            SettingRow(stringResource(R.string.task_repeat)) { SelectTrigger(repeat.label?.let { stringResource(it) } ?: none) { repeating = true } }
        }
        MenuRow(stringResource(R.string.task_to_chat)) {
            onDone()
            Shared.text = text
            Nav.go(Nav.HOME)
        }
        MenuRow(stringResource(R.string.action_remove), danger = true) {
            onDone()
            Tasks.remove(context, task)
        }
        PrimaryButton(
            stringResource(R.string.action_save), Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp), enabled = text.isNotBlank(),
        ) {
            Tasks.put(context, task.copy(text = text.trim(), dueAt = due, repeat = if (due == 0L) When.Repeat.None else repeat))
            onDone()
        }
    }
    if (timing) {
        val now = Tasks.now()
        val today = now.toLocalDate()
        val times = listOfNotNull(
            now.plusHours(1).withSecond(0).withNano(0),
            LocalDateTime.of(today, LocalTime.of(18, 0)).takeIf { it > now.plusHours(1) },
            LocalDateTime.of(today, LocalTime.of(21, 0)).takeIf { it > now.plusHours(1) },
            LocalDateTime.of(today.plusDays(1), LocalTime.of(9, 0)),
            LocalDateTime.of(today.plusDays(1), LocalTime.of(18, 0)),
            LocalDateTime.of(today.with(java.time.temporal.TemporalAdjusters.next(java.time.DayOfWeek.MONDAY)), LocalTime.of(9, 0)),
        ).map(Tasks::millis).distinct()
        var written by remember { mutableStateOf("") }
        val found = When.read(written, now)
        Sheet(stringResource(R.string.task_reminder), onDismiss = { timing = false }) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                TextInput(written, { written = it }, stringResource(R.string.task_when_hint), Modifier.fillMaxWidth())
            }
            val offered = if (found != null) listOf(Tasks.millis(found.at)) else times
            offered.forEach { at ->
                MenuRow(Tasks.label(context, at)) {
                    due = at
                    if (found != null && found.repeat != When.Repeat.None) repeat = found.repeat
                    timing = false
                }
            }
            MenuRow(none) {
                due = 0
                timing = false
            }
        }
    }
    if (repeating) {
        OptionSheet(
            stringResource(R.string.task_repeat),
            When.Repeat.entries.map { Option(it.name, it.label?.let { l -> stringResource(l) } ?: none) }, repeat.name, onDismiss = { repeating = false },
        ) { name ->
            repeat = When.Repeat.valueOf(name)
            repeating = false
        }
    }
}
