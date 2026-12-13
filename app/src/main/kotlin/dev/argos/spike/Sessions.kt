package dev.argos.spike

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.graphics.Color

class Session(
    val id: Long,
    val title: String,
    val account: Account,
    val pty: PtySession,
)

/**
 * The open sessions. They belong to the process, not to a screen, and a
 * foreground service keeps the process alive while any of them runs.
 */
object Sessions {
    val list = mutableStateListOf<Session>()
    private var nextId = 1L

    /** The number for the next session's title. */
    val nextNumber: Long get() = nextId

    fun open(
        ctx: Context,
        account: Account,
        command: String,
        title: String,
        foreground: Color,
        background: Color,
        onExit: () -> Unit = {},
    ): Session? {
        val app = ctx.applicationContext
        val pty = try {
            PtySession(
                app,
                command,
                account.env,
                account.dir,
                foreground,
                background,
                onExit = {
                    KeepAlive.update(app)
                    onExit()
                },
            )
        } catch (e: Throwable) {
            SpikeApp.recordFailure(app, "Could not start '$command'", e)
            Setup.failure = e.toString()
            return null
        }
        val session = Session(nextId++, title, account, pty)
        list += session
        KeepAlive.update(app)
        return session
    }

    fun close(ctx: Context, session: Session) {
        list.remove(session)
        session.pty.close()
        KeepAlive.update(ctx.applicationContext)
    }

    val runningCount: Int get() = list.count { it.pty.exitStatus == null }
}
