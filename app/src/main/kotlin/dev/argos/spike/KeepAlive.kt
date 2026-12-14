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
import android.os.IBinder

/**
 * Keeps the process alive, with a notification, while a session runs or the
 * installation is under way. Android stops background processes and their
 * children; a foreground service is the supported way to say work is going on.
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
        if (!KeepAlive.needed) stopSelf()
        return START_NOT_STICKY
    }

    fun refresh() {
        if (!KeepAlive.needed) {
            stopSelf()
        } else {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
        }
    }

    override fun onDestroy() {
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
    val needed: Boolean get() = Setup.running || Sessions.runningCount > 0 || Chats.busyCount > 0

    /** Call on the main thread whenever a session starts or ends, or the installation does. */
    fun update(ctx: Context) {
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
