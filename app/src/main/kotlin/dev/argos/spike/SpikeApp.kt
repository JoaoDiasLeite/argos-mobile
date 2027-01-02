package dev.argos.spike

import android.app.Application
import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.time.ZoneId

/**
 * Keeps the last failure where the main screen can show it. Without this a crash
 * in the terminal just drops back to the main screen with nothing to report.
 */
class SpikeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            recordFailure(this, "$CRASH on thread ${thread.name}", error)
            previous?.uncaughtException(thread, error)
        }
        Settings.load(this)
        Usage.load(this)
        Artifacts.load(this)
        Accounts.load(this, getString(R.string.acc_default_name))
        Projects.load(this, getString(R.string.proj_general))
        History.load(this)
        Tasks.load(this)
        AutoBackup.load(this)
        Interrupted.load(this)
        Servers.load(this)
        Setup.refresh(this)
    }

    companion object {
        const val CRASH = "Crash"

        private fun file(context: Context) = File(context.filesDir, "last-failure.txt")

        /** The same one after it was shown, for a report. */
        private fun shown(context: Context) = File(context.filesDir, "last-failure-shown.txt")

        fun recordFailure(context: Context, what: String, error: Throwable) {
            val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }
            try {
                file(context).writeText("$what\n$trace")
            } catch (_: Exception) {
                // Nothing more to do if even this fails.
            }
        }

        /** The last one, shown or not. */
        fun lastFailure(context: Context): String? = try {
            listOf(file(context), shown(context)).firstOrNull { it.isFile }?.let { "${Instant.ofEpochMilli(it.lastModified()).atZone(ZoneId.systemDefault()).toLocalDate()} ${it.readText()}" }
        } catch (_: Exception) {
            null
        }

        /** The recorded failure, once: reading it puts it aside. */
        fun takeFailure(context: Context): String? {
            val f = file(context)
            if (!f.isFile) return null
            return try {
                f.readText().also { if (!f.renameTo(shown(context))) f.delete() }
            } catch (_: Exception) {
                null
            }
        }
    }
}
