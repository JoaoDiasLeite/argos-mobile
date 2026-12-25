package dev.argos.spike

import android.app.KeyguardManager
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build

/**
 * The buttons of the notifications: answer, allow or refuse one command, stop.
 * With the phone locked, Android asks for its lock before any that says
 * something for the user. With the app's own lock on there are none of those.
 */
object NoticeActions {
    private const val REPLY = "reply"
    private const val ALLOW = "allow"
    private const val REFUSE = "refuse"
    private const val STOP = "stop"
    private const val TEXT = "text"
    private const val ASK = "ask"

    /** What a notification can show whole. A longer command is read, and answered, in the app. */
    private const val LONGEST = 300
    private const val MOST_LINES = 6

    /** The one command [talk] waits to be told about, when it can be read whole in a notification. */
    fun shown(talk: Talk): TalkAsk? = talk.asks.singleOrNull()?.takeIf { fits(it) }

    internal fun fits(ask: TalkAsk): Boolean = ask.kind == TalkAsk.Kind.Command && ask.detail.isNotBlank() &&
        ask.detail.length <= LONGEST && ask.detail.lines().size <= MOST_LINES

    fun reply(ctx: Context, talk: Talk): Notification.Action {
        // Filled in by the answer that is written, so this one may be changed.
        val intent = intent(ctx, REPLY, talk.id, null, PendingIntent.FLAG_MUTABLE)
        return build(
            Notification.Action.Builder(null, ctx.getString(R.string.notif_reply), intent)
                .addRemoteInput(RemoteInput.Builder(TEXT).setLabel(ctx.getString(R.string.notif_reply_hint)).build()),
            locked = true,
        )
    }

    fun answers(ctx: Context, talk: Talk, ask: TalkAsk): List<Notification.Action> = listOf(
        build(Notification.Action.Builder(null, ctx.getString(R.string.action_allow), intent(ctx, ALLOW, talk.id, ask.id)), locked = true),
        build(Notification.Action.Builder(null, ctx.getString(R.string.action_refuse), intent(ctx, REFUSE, talk.id, ask.id)), locked = true),
    )

    fun stop(ctx: Context, talk: Talk): Notification.Action =
        build(Notification.Action.Builder(null, ctx.getString(R.string.talk_stop), intent(ctx, STOP, talk.id, null)), locked = false)

    private fun build(builder: Notification.Action.Builder, locked: Boolean): Notification.Action {
        if (locked && Build.VERSION.SDK_INT >= 31) builder.setAuthenticationRequired(true)
        return builder.build()
    }

    private fun intent(ctx: Context, what: String, talk: String, ask: String?, flag: Int = PendingIntent.FLAG_IMMUTABLE): PendingIntent {
        // The address makes each button's intent one of its own, down to the question it answers.
        val address = Uri.Builder().scheme("argos").authority(what).appendPath(talk).apply { if (ask != null) appendPath(ask) }.build()
        val intent = Intent(ctx, NoticeReceiver::class.java).setAction(what).setData(address)
            .putExtra(ASK, ask)
        // FLAG_MUTABLE has a meaning from Android 12 on; before, every intent may be changed.
        val flags = if (flag == PendingIntent.FLAG_MUTABLE && Build.VERSION.SDK_INT < 31) 0 else flag
        return PendingIntent.getBroadcast(ctx, 0, intent, flags or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun receive(ctx: Context, intent: Intent) {
        val key = intent.data?.pathSegments?.firstOrNull() ?: return
        val talk = Chats.byId(key)
        if (intent.action == STOP) {
            if (talk != null) Chats.stop(talk)
            return
        }
        // Before Android 12 nothing asks for the phone's lock first, so nothing is said from there.
        val locked = Build.VERSION.SDK_INT < 31 && ctx.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true
        if (locked || Settings.appLock.value || talk == null) {
            // Put again as it was: a reply leaves the notification waiting until it is.
            Attention.again(ctx, key)
            return
        }
        when (intent.action) {
            REPLY -> {
                val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(TEXT)?.toString().orEmpty()
                if (text.isBlank()) Attention.again(ctx, key) else Chats.send(ctx, talk, text)
            }
            ALLOW, REFUSE -> {
                val ask = talk.asks.firstOrNull { it.id == intent.getStringExtra(ASK) } ?: return
                Chats.answer(ctx, talk, ask, if (intent.action == ALLOW) ask.allow() else ask.refuse(""))
            }
        }
    }
}

class NoticeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = NoticeActions.receive(context.applicationContext, intent)
}
