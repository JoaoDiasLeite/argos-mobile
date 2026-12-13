package dev.argos.spike

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Updates of the app itself, from the releases of its own repository. The
 * download is only accepted from that repository, and Android refuses any APK
 * not signed with the key of the installed app, which is what makes this safe.
 */
object Updater {
    private const val REPOSITORY = "JoaoDiasLeite/argos-mobile"
    private const val LATEST = "https://api.github.com/repos/$REPOSITORY/releases/latest"
    private const val DOWNLOADS = "https://github.com/$REPOSITORY/releases/download/"
    private const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val version: String, val url: String) : State
        data class Downloading(val percent: Int) : State
        data object Installing : State
        data class Failed(val message: String) : State
    }

    var state by mutableStateOf<State>(State.Idle)
        private set

    /** Test builds have another package name and key; a release cannot replace them. */
    fun enabled(ctx: Context) = ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0

    fun check(ctx: Context, manual: Boolean) {
        if (!enabled(ctx)) return
        val current = state
        if (current is State.Checking || current is State.Downloading || current is State.Installing) return
        val app = ctx.applicationContext
        val prefs = app.getSharedPreferences("updates", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!manual && now - prefs.getLong("checked", 0) < CHECK_EVERY_MS) return
        if (!manual && current is State.Available) return
        state = State.Checking
        thread(name = "update-check") {
            val result = try {
                latest(installedVersion(app))
            } catch (e: Exception) {
                if (manual) State.Failed(e.message ?: e.toString()) else State.Idle
            }
            prefs.edit().putLong("checked", now).apply()
            Background.main { state = result }
        }
    }

    fun install(ctx: Context, update: State.Available) {
        val app = ctx.applicationContext
        state = State.Downloading(0)
        thread(name = "update-download") {
            try {
                val apk = File(app.cacheDir, "update.apk")
                download(update.url, apk)
                Background.main { state = State.Installing }
                commit(app, apk)
                apk.delete()
            } catch (e: Exception) {
                SpikeApp.recordFailure(app, "Update failed", e)
                Background.main { state = State.Failed(e.message ?: e.toString()) }
            }
        }
    }

    /** Called by [UpdateReceiver] when Android reports that the install did not go through. */
    fun failed(message: String) {
        Background.main { state = State.Failed(message) }
    }

    private fun installedVersion(ctx: Context): String =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty()

    private fun latest(installed: String): State {
        val conn = URL(LATEST).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 15_000
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "argos-android")
        try {
            // No release published yet.
            if (conn.responseCode == 404) return State.UpToDate
            if (conn.responseCode != 200) throw IllegalStateException("GitHub answered ${conn.responseCode}")
            val release = JSONObject(conn.inputStream.bufferedReader().readText())
            val version = release.getString("tag_name").removePrefix("v")
            if (!newer(version, installed)) return State.UpToDate
            val assets = release.getJSONArray("assets")
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val url = asset.getString("browser_download_url")
                if (asset.getString("name").endsWith(".apk") && url.startsWith(DOWNLOADS)) {
                    return State.Available(version, url)
                }
            }
            throw IllegalStateException("release $version has no APK")
        } finally {
            conn.disconnect()
        }
    }

    /** Compares dotted numbers; anything after a dash is ignored. */
    fun newer(candidate: String, installed: String): Boolean {
        fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(candidate)
        val b = parts(installed)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun download(url: String, target: File) {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 30_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("User-Agent", "argos-android")
        try {
            if (conn.responseCode != 200) throw IllegalStateException("download answered ${conn.responseCode}")
            val total = conn.contentLengthLong
            var done = 0L
            var shown = -1
            conn.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        val percent = if (total > 0) (done * 100 / total).toInt() else 0
                        if (percent != shown) {
                            shown = percent
                            Background.main { if (state is State.Downloading) state = State.Downloading(percent) }
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun commit(ctx: Context, apk: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        params.setSize(apk.length())
        // Once Argos has installed one of its own updates, Android lets the
        // next ones through without asking again.
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("argos.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val result = PendingIntent.getBroadcast(ctx, id, Intent(ctx, UpdateReceiver::class.java), flags)
            session.commit(result.intentSender)
        }
    }
}

/** Hears from Android how the install went. Success needs no handling: the app restarts. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // Android wants the person to confirm: show its own screen.
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                try {
                    context.startActivity(confirm!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) {
                    Updater.failed(e.message ?: e.toString())
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> Updater.failed(
                intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "status $status",
            )
        }
    }
}
