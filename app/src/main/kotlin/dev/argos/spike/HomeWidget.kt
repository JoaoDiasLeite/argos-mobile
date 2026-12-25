package dev.argos.spike

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews

/** On the phone's home screen: the chats that wait, run or were left last, the next task, and a new chat. */
class HomeWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = draw(context.applicationContext, manager, ids)

    /** One chat of the widget; [waits] when it needs the user. */
    data class Line(val key: String, val title: String, val waits: Boolean)

    companion object {
        private val ROWS = listOf(R.id.widget_row1, R.id.widget_row2, R.id.widget_row3)

        /** Those that wait first, then those that run, then the last ones used, each once. */
        fun lines(waiting: List<Line>, running: List<Line>, earlier: List<Line>, most: Int = 3): List<Line> =
            (waiting + running + earlier).distinctBy { it.key }.take(most)

        private var due = false

        /** Something it shows changed. Many changes at once are drawn as one. Main thread. */
        fun update(ctx: Context) {
            if (due) return
            due = true
            val app = ctx.applicationContext
            Background.main {
                due = false
                try {
                    val manager = AppWidgetManager.getInstance(app) ?: return@main
                    val ids = manager.getAppWidgetIds(ComponentName(app, HomeWidget::class.java))
                    if (ids.isNotEmpty()) draw(app, manager, ids)
                } catch (_: RuntimeException) {
                    // The home screen's service is away: the next change draws it.
                }
            }
        }

        private fun draw(ctx: Context, manager: AppWidgetManager, ids: IntArray) {
            val waiting = Attention.items.map { (key, item) -> Line(key, item.title, true) }
            val running = Chats.list.filter { it.busy }.map { Line(it.id, it.title, false) } +
                Sessions.chats.filter { it.running }.map { Line(Attention.keyOf(it), it.title, false) }
            val earlier = History.list.take(3).map { Line(it.id, it.title, false) }
            val views = RemoteViews(ctx.packageName, R.layout.widget)
            views.setTextViewText(
                R.id.widget_state,
                when {
                    waiting.isNotEmpty() -> ctx.getString(R.string.widget_waiting, waiting.size)
                    running.isNotEmpty() -> ctx.getString(R.string.widget_running, running.size)
                    else -> ctx.getString(R.string.widget_quiet)
                },
            )
            // With the app behind its lock no name is shown outside of it.
            val open = !Settings.appLock.value
            val lines = if (open) lines(waiting, running, earlier) else emptyList()
            ROWS.forEachIndexed { index, id ->
                val line = lines.getOrNull(index)
                views.setViewVisibility(id, if (line == null) View.GONE else View.VISIBLE)
                if (line != null) {
                    views.setTextViewText(id, (if (line.waits) "● " else "") + line.title)
                    views.setOnClickPendingIntent(id, go(ctx, Uri.Builder().scheme("argos").authority("chat").appendPath(line.key).build()))
                }
            }
            val task = if (open) Tasks.pending.firstOrNull { it.dueAt > 0 } else null
            views.setViewVisibility(R.id.widget_task, if (task == null) View.GONE else View.VISIBLE)
            if (task != null) {
                views.setTextViewText(R.id.widget_task, Tasks.label(ctx, task.dueAt) + " · " + task.text)
                views.setOnClickPendingIntent(R.id.widget_task, go(ctx, Uri.Builder().scheme("argos").authority("task").appendPath(task.id).build()))
            }
            views.setOnClickPendingIntent(R.id.widget_new, go(ctx, Uri.parse("argos://new")))
            views.setOnClickPendingIntent(R.id.widget_state, go(ctx, null))
            manager.updateAppWidget(ids, views)
        }

        private fun go(ctx: Context, address: Uri?): PendingIntent = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, AppActivity::class.java).setData(address).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
