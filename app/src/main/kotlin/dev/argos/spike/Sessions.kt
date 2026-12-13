package dev.argos.spike

import android.content.Context
import androidx.compose.runtime.mutableStateListOf

class Session(
    val id: Long,
    val title: String,
    /** What runs in it, for the list: "Claude Code · Personal", or "bash". */
    val detail: String,
    /** Null for a plain shell, which belongs to no account. */
    val account: Account?,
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
        onExit: () -> Unit = {},
    ): Session? = start(
        ctx, account.env, account.dir, command, title, "${account.cli.label} · ${account.name}", account, onExit,
    )

    /** A plain shell in the guest: no CLI, no account, nothing sent anywhere. */
    fun openShell(ctx: Context, title: String): Session? = start(
        ctx, mapOf("SHELL" to "/bin/bash"), "/root", "bash -l", title, "bash", null,
    ) {}

    private fun start(
        ctx: Context,
        env: Map<String, String>,
        folder: String,
        command: String,
        title: String,
        detail: String,
        account: Account?,
        onExit: () -> Unit,
    ): Session? {
        val app = ctx.applicationContext
        val pty = try {
            PtySession(
                app,
                command,
                env,
                folder,
                // The terminal is always dark; see SessionScreen.
                DarkColors.text0,
                DarkColors.bg0,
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
        val session = Session(nextId++, title, detail, account, pty)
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
