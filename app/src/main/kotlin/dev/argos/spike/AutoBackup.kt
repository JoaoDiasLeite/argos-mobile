package dev.argos.spike

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * A backup made by itself every day or every week, into a folder the user chose once.
 * The last few are kept. Only files made here are ever deleted, and they are known by
 * the address the phone gave them, not by their name.
 */
object AutoBackup {
    private const val JOB = 7101
    private const val CHANNEL = "backup"
    private const val NOTICE = 7
    const val KEPT = 5

    /** The name its passphrase goes by among the saved ones. */
    private const val SECRET = "auto-backup"

    enum class Every(val days: Int) { Never(0), Day(1), Week(7) }

    var every by mutableStateOf(Every.Never)
        private set
    var folder by mutableStateOf<Uri?>(null)
        private set
    var withFiles by mutableStateOf(true)
        private set
    var closed by mutableStateOf(false)
        private set

    /** When the last one ended well, 0 before the first. */
    var lastAt by mutableStateOf(0L)
        private set
    var failed by mutableStateOf(false)
        private set

    fun load(ctx: Context) {
        val prefs = prefs(ctx)
        every = Every.entries.firstOrNull { it.name == prefs.getString("every", null) } ?: Every.Never
        folder = prefs.getString("folder", null)?.let(Uri::parse)
        withFiles = prefs.getBoolean("files", true)
        closed = Secrets.has(ctx, SECRET, Secrets.Slot.Login)
        lastAt = prefs.getLong("last", 0)
        failed = prefs.getBoolean("failed", false)
    }

    /** The folder's own name, for the screen. */
    fun folderName(): String? = folder?.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/')?.ifBlank { null }

    /** Takes the folder picked, for good: the phone lets go of it otherwise when the app closes. */
    fun choose(ctx: Context, tree: Uri): Boolean {
        val how = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            ctx.contentResolver.takePersistableUriPermission(tree, how)
        } catch (_: SecurityException) {
            return false
        }
        folder?.takeIf { it != tree }?.let { old -> runCatching { ctx.contentResolver.releasePersistableUriPermission(old, how) } }
        folder = tree
        prefs(ctx).edit().putString("folder", tree.toString()).apply()
        return true
    }

    /** What the sheet decided. An empty [passphrase] leaves the files open; null keeps the one there is. False when it could not be kept. */
    fun set(ctx: Context, every: Every, files: Boolean, passphrase: String?): Boolean {
        if (passphrase != null) {
            if (passphrase.isEmpty()) Secrets.forget(ctx, SECRET) else if (!Secrets.put(ctx, SECRET, Secrets.Slot.Login, passphrase)) return false
            closed = passphrase.isNotEmpty()
        }
        this.every = every
        withFiles = files
        failed = false
        prefs(ctx).edit().putString("every", every.name).putBoolean("files", files).putBoolean("failed", false).apply()
        plan(ctx)
        return true
    }

    private fun plan(ctx: Context) {
        val jobs = ctx.getSystemService(JobScheduler::class.java) ?: return
        jobs.cancel(JOB)
        if (every == Every.Never || folder == null) return
        jobs.schedule(
            JobInfo.Builder(JOB, ComponentName(ctx, BackupJob::class.java))
                .setPeriodic(every.days * 86_400_000L)
                .setRequiresBatteryNotLow(true)
                .setPersisted(true)
                .build(),
        )
    }

    /** Makes one now, off the main thread. True when it is there, whole. */
    internal fun make(app: Context, stop: () -> Boolean): Boolean {
        val tree = folder ?: return false
        val secret = if (Secrets.has(app, SECRET, Secrets.Slot.Login)) {
            // One that this phone no longer opens must not turn into a backup open to anyone.
            Secrets.get(app, SECRET, Secrets.Slot.Login) ?: return false
        } else {
            null
        }
        val resolver = app.contentResolver
        val place = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val name = "argos-auto-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss")) + if (secret == null) ".tar.gz" else ".tar.gz.sealed"
        // No kind of file named: with one, some phones add an ending of their own.
        val target = DocumentsContract.createDocument(resolver, place, "application/octet-stream", name) ?: return false
        try {
            Backup.save(app, target, withFiles, secret, stop)
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, target) }
            throw e
        }
        val all = prefs(app).getString("made", "").orEmpty().lines().filter { it.isNotEmpty() } + target.toString()
        all.dropLast(KEPT).forEach { old -> runCatching { DocumentsContract.deleteDocument(resolver, Uri.parse(old)) } }
        prefs(app).edit().putString("made", all.takeLast(KEPT).joinToString("\n")).apply()
        return true
    }

    /** Main thread. */
    internal fun ended(ctx: Context, good: Boolean) {
        val first = !failed
        failed = !good
        if (good) lastAt = System.currentTimeMillis()
        prefs(ctx).edit().putBoolean("failed", failed).putLong("last", lastAt).apply()
        val notices = ctx.getSystemService(NotificationManager::class.java)
        if (good) return notices.cancel(NOTICE)
        // Told once, and not again each day until one goes well.
        if (!first) return
        notices.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.backup_title), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, AppActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        notices.notify(
            NOTICE,
            Notification.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat_argos).setContentTitle(ctx.getString(R.string.auto_failed))
                .setContentText(ctx.getString(R.string.auto_failed_hint)).setContentIntent(open).setAutoCancel(true).build(),
        )
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("autobackup", Context.MODE_PRIVATE)
}

/** Run by the phone when a backup is due, whether or not the app is open. */
class BackupJob : JobService() {
    @Volatile
    private var stopped = false

    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        if (AutoBackup.every == AutoBackup.Every.Never) return false
        if (!Backup.begin()) {
            // One is being made or put back by hand: this one comes a little later.
            Background.main { jobFinished(params, true) }
            return true
        }
        Background.net.execute {
            val good = try {
                AutoBackup.make(app) { stopped }
            } catch (e: Exception) {
                if (!stopped) SpikeApp.recordFailure(app, "Automatic backup", e)
                false
            }
            Background.main {
                Backup.finish()
                // Cut short by the phone it is tried again: only one that could not be made is told.
                if (!stopped) {
                    AutoBackup.ended(app, good)
                    jobFinished(params, false)
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        stopped = true
        return true
    }
}
