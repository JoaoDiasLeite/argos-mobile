package dev.argos.spike

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The chats that wait for the user: one that finished, was stopped by an error or
 * by a permission, or asks something. Each shows in "Needs you" and as a
 * notification, until it is opened. A chat on screen never waits: it is being read.
 * Main thread only.
 */
object Attention {
    enum class Why(val text: Int) {
        Done(R.string.attn_done),
        Denied(R.string.attn_denied),
        Failed(R.string.attn_failed),

        /** A conversation that wants to do something and stands still until it is answered. */
        Asking(R.string.attn_asking),

        /** A CLI in its terminal that asks something and stands still until it is answered. */
        Question(R.string.attn_question),

        /** A CLI in its terminal: it stopped, to ask or because it is done, and does not say which. */
        Waiting(R.string.attn_waiting),
    }

    class Item(val title: String, val detail: String, val why: Why)

    private val waiting = mutableStateMapOf<String, Item>()

    /** The chat and what it waits for, by the chat's key. */
    val items: List<Pair<String, Item>> get() = waiting.entries.sortedBy { it.value.title }.map { it.key to it.value }

    /** Whether the app is in front of the user, screen on. */
    var front by mutableStateOf(false)

    private const val CHANNEL = "attention"
    private const val ID = 2

    fun keyOf(session: Session): String = session.recordId ?: "session-${session.id}"

    /** The chat on screen, if any. */
    fun shown(): String? = if (!front || Lock.closed) null else when (val route = Nav.stack.lastOrNull()) {
        is Route.Conversation -> route.talkId
        is Route.Chat -> Sessions.list.firstOrNull { it.id == route.sessionId }?.let(::keyOf)
        else -> null
    }

    fun raise(ctx: Context, key: String, title: String, detail: String, why: Why) {
        if (shown() == key) return
        waiting[key] = Item(title, detail, why)
        HomeWidget.update(ctx)
        notice(ctx, key, title, why)
    }

    /** The notification again, as it was: a button of it could not do what it says. */
    fun again(ctx: Context, key: String) {
        val item = waiting[key]
        if (item == null) clear(ctx, key) else notice(ctx, key, item.title, item.why)
    }

    private fun notice(ctx: Context, key: String, title: String, why: Why) {
        val manager = ctx.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, ctx.getString(R.string.attn_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        // The address makes each chat's intent one of its own; the extras alone would not.
        val open = PendingIntent.getActivity(
            ctx,
            0,
            Intent(ctx, AppActivity::class.java)
                .setData(Uri.Builder().scheme("argos").authority("chat").appendPath(key).build())
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // The chat's name and why, never what was said in it, but for the command it wants a
        // yes to: that one is read before it is answered. Left private, so that a phone set to
        // hide what is sensitive on its lock screen hides these too.
        val notice = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_argos)
            .setContentTitle(title)
            .setContentText(ctx.getString(why.text))
            .setContentIntent(open)
            .setAutoCancel(true)
        val talk = Chats.byId(key)?.takeIf { !Settings.appLock.value }
        val ask = talk?.let(NoticeActions::shown)
        when {
            talk == null -> Unit
            ask != null -> {
                notice.setContentText(ask.detail)
                    .setStyle(Notification.BigTextStyle().bigText(ctx.getString(why.text) + "\n" + ask.detail))
                NoticeActions.answers(ctx, talk, ask).forEach { notice.addAction(it) }
            }
            // What waits for a yes or a no cannot be answered with a new message.
            talk.asks.isEmpty() -> notice.addAction(NoticeActions.reply(ctx, talk))
        }
        manager.notify(key, ID, notice.build())
    }

    /** The chat was seen, went on by itself, or is gone. */
    fun clear(ctx: Context, key: String) {
        if (waiting.remove(key) != null) HomeWidget.update(ctx)
        // Also when nothing waits here: the notification may be from before the app was last started.
        ctx.getSystemService(NotificationManager::class.java).cancel(key, ID)
    }

    /** The chat a tapped notification is about, or null for any other way into the app. */
    fun keyIn(intent: Intent?): String? =
        intent?.data?.takeIf { it.scheme == "argos" && it.authority == "chat" }?.lastPathSegment

    /** Shows the chat: the open one, or the earlier one it became if the app was ended since. */
    fun open(ctx: Context, key: String) {
        clear(ctx, key)
        if (shown() == key) return
        val talk = Chats.byId(key)
        val session = Sessions.list.firstOrNull { keyOf(it) == key }
        val record = History.list.firstOrNull { it.id == key }
        if (talk == null && session == null && record == null) return
        Nav.stack.clear()
        when {
            talk != null -> Nav.push(Route.Conversation(talk.id))
            session != null -> Nav.open(session)
            record != null -> openRecord(ctx, record)
        }
    }
}
