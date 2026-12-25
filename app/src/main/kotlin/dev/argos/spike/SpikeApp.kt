package dev.argos.spike

import android.app.Application
import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Keeps the last failure where the main screen can show it. Without this a crash
 * in the terminal just drops back to the main screen with nothing to report.
 */
class SpikeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            recordFailure(this, "Crash on thread ${thread.name}", error)
            previous?.uncaughtException(thread, error)
        }
        Settings.load(this)
        Usage.load(this)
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
        private fun file(context: Context) = File(context.filesDir, "last-failure.txt")

        fun recordFailure(context: Context, what: String, error: Throwable) {
            val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }
            try {
                file(context).writeText("$what\n$trace")
            } catch (_: Exception) {
                // Nothing more to do if even this fails.
            }
        }

        /** The recorded failure, once: reading it removes it. */
        fun takeFailure(context: Context): String? {
            val f = file(context)
            if (!f.isFile) return null
            return try {
                f.readText().also { f.delete() }
            } catch (_: Exception) {
                null
            }
        }
    }
}
