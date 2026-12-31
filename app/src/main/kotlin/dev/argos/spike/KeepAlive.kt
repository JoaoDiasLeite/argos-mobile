package dev.argos.spike

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock

/**
 * Keeps the process alive, with a notification, while a session runs or the
 * installation is under way. Android stops background processes and their
 * children; a foreground service is the supported way to say work is going on.
 * It also keeps the processor awake: with the screen off the phone would let
 * it sleep, and a long turn would stand still until the screen came back. That
 * costs battery for as long as a session is open, a quiet one too, unless
 * [Settings.idleSleep] says after how long of quiet to let it sleep.
 */
class KeepAliveService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification())
            }
        } catch (e: Exception) {
            SpikeApp.recordFailure(this, "Could not start the foreground service", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!KeepAlive.needed) {
            stopSelf()
            return START_NOT_STICKY
        }
        watch()
        return START_NOT_STICKY
    }

    private val clock = Handler(Looper.getMainLooper())
    private val again = Runnable { watch() }

    /** Keeps the processor awake, or lets it sleep once the sessions have been quiet for long enough. Main thread. */
    fun watch() {
        clock.removeCallbacks(again)
        if (instance !== this) return
        // How long there is still to wait; the next look is then.
        val left = KeepAlive.quietIn()
        val sleep = left == 0L
        KeepAlive.asleep = sleep
        if (sleep) rest() else hold()
        // Something may have moved between the two lines above, unseen by either.
        if (sleep && KeepAlive.quietIn() != 0L) return watch()
        if (left != null && left > 0) clock.postDelayed(again, left)
    }

    private var awake: PowerManager.WakeLock? = null

    private fun hold() {
        if (awake?.isHeld == true) return
        try {
            awake = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "argos:sessions")
                .apply {
                    setReferenceCounted(false)
                    acquire()
                }
        } catch (e: Exception) {
            SpikeApp.recordFailure(this, "Could not keep the processor awake", e)
        }
    }

    private fun rest() {
        try {
            if (awake?.isHeld == true) awake?.release()
        } catch (_: Exception) {
        }
        awake = null
    }

    fun refresh() {
        if (!KeepAlive.needed) {
            stopSelf()
        } else {
            watch()
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
        }
    }

    override fun onDestroy() {
        clock.removeCallbacks(again)
        rest()
        KeepAlive.asleep = false
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, AppActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = if (Setup.running) {
            getString(R.string.notif_setup)
        } else if ((Backup.busy || ProfileImport.brings) && Sessions.runningCount + Chats.busyCount == 0) {
            getString(R.string.notif_backup)
        } else if (Transfers.busy && Sessions.runningCount + Chats.busyCount == 0) {
            getString(R.string.notif_files)
        } else {
            getString(R.string.notif_sessions, Sessions.runningCount + Chats.busyCount)
        }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_argos)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            // Only when it is plain what would stop.
            .apply { Chats.list.singleOrNull { it.busy }?.let { addAction(NoticeActions.stop(this@KeepAliveService, it)) } }
            .build()
    }

    companion object {
        private const val CHANNEL = "work"
        private const val NOTIFICATION_ID = 1

        @Volatile
        var instance: KeepAliveService? = null
    }
}

object KeepAlive {
    val needed: Boolean get() = Setup.running || (Backup.busy || ProfileImport.brings) || Transfers.busy || Sessions.runningCount > 0 || Chats.busyCount > 0

    @Volatile
    private var stirredAt = SystemClock.elapsedRealtime()

    /** The service let the processor sleep, and the next thing to happen takes that back. */
    @Volatile
    internal var asleep = false

    /** Something moved in a session: its program wrote, or the user did. Any thread, and often. */
    fun stir() {
        stirredAt = SystemClock.elapsedRealtime()
        if (asleep) {
            asleep = false
            Background.main { KeepAliveService.instance?.watch() }
        }
    }

    /** Milliseconds until the sessions count as quiet, 0 when they do, null while they never will. */
    internal fun quietIn(): Long? {
        val minutes = Settings.idleSleep.value
        if (minutes <= 0 || Setup.running || (Backup.busy || ProfileImport.brings) || Transfers.busy || Chats.workingCount > 0) return null
        return (stirredAt + minutes * 60_000L - SystemClock.elapsedRealtime()).coerceAtLeast(0)
    }

    /** Call on the main thread whenever a session starts or ends, or the installation does. */
    fun update(ctx: Context) {
        // What started or ended counts as something happening.
        stirredAt = SystemClock.elapsedRealtime()
        Setup.due(ctx)
        Interrupted.note(ctx)
        HomeWidget.update(ctx)
        val service = KeepAliveService.instance
        if (service != null) {
            service.refresh()
        } else if (needed) {
            try {
                ctx.startForegroundService(Intent(ctx, KeepAliveService::class.java))
            } catch (e: Exception) {
                // Refused when the app is not in front. The work carries on, only
                // without the protection of the service.
                SpikeApp.recordFailure(ctx, "Could not start the foreground service", e)
            }
        }
    }
}
