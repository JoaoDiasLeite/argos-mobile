package dev.argos.spike

import android.content.Context
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * One command on a server with no terminal to show it. It signs in as the
 * terminal does, saved passwords included, but asks nothing: a server not yet
 * known, or one with no password saved, is left for the terminal.
 */
object RemoteRun {
    sealed interface End {
        class Said(val text: String, val status: Int) : End

        /** The first connection, or a password only the user knows: to be made in a terminal. */
        data object InTerminal : End
        class Broken(val problem: SshWatch.Problem?) : End
    }

    private val clock: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()

    private const val MOST = 512 * 1024

    /** Off the main thread, which [server]'s line was made on. */
    fun run(ctx: Context, server: Server, line: String, timeoutSec: Long = 40): End {
        val guest = Guest(ctx)
        val book = Servers.book
        val through = book.gateway(server)
        val watch = SshWatch()
        val text = StringBuilder()
        var stuck = false
        val argv = guest.argv(line)
        val env = guest.env(mapOf("SHELL" to "/bin/bash")).map { (k, v) -> "$k=$v" }
        val started = Pty.spawn(argv.toTypedArray(), env.toTypedArray(), 24, 200)
        val pid = started[1]
        ParcelFileDescriptor.adoptFd(started[0]).use { master ->
            val out = FileOutputStream(master.fileDescriptor)
            val responder = SecretResponder(
                book.effective(server)?.user.orEmpty(), server.host, true, Servers.secrets(ctx, server.id),
                write = { out.write(it.toByteArray()) },
                // It lights when something is asked that is not answered here.
                onHint = {
                    if (it != null) {
                        stuck = true
                        android.os.Process.killProcess(pid)
                    }
                },
                gateway = through?.let(book::effective)?.let { g -> SecretResponder.Gateway(g.user, g.host) { Servers.secrets(ctx, through.id).login() } },
            )
            val late = clock.schedule({ android.os.Process.killProcess(pid) }, timeoutSec, TimeUnit.SECONDS)
            val buffer = ByteArray(16 * 1024)
            val input = FileInputStream(master.fileDescriptor)
            try {
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    val piece = String(buffer, 0, n, Charsets.UTF_8)
                    if (text.length < MOST) text.append(piece)
                    responder.output(piece)
                    watch.output(piece)
                }
            } catch (_: IOException) {
                // The end of the program, as a pty says it.
            }
            late.cancel(false)
        }
        val status = Pty.waitFor(pid)
        if (stuck) return End.InTerminal
        if (status != 255 && status < 128) return End.Said(text.toString(), status)
        val problem = watch.problem(status)
        return if (problem == SshWatch.Problem.NotTrusted) End.InTerminal else End.Broken(problem ?: SshWatch.Problem.Timeout.takeIf { status >= 128 })
    }
}
