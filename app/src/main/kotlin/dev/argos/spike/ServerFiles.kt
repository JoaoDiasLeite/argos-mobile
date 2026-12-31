package dev.argos.spike

import android.content.Context
import android.net.Uri

/**
 * A file of the phone put on a server, so that what runs there can be pointed at
 * it by its path. It goes over a connection of its own, made as [RemoteRun]
 * makes them: the one of the terminal belongs to the program on it.
 */
object ServerFiles {
    sealed interface End {
        class There(val path: String) : End

        /** The phone could not read it. */
        data object Unreadable : End

        /** Its password is not saved, and nothing asks for one here. */
        data object InTerminal : End
        data object Failed : End
    }

    private const val MARK = "@@argos file "

    /** Where the file waits on the phone while it is sent. */
    private const val OUTGOING = "/root/.argos/outgoing"

    /**
     * What the server runs to take [size] bytes from its input as a new file called
     * [name], readable by the user alone. It counts what came: a connection lost
     * half way looks like the end of the file there.
     */
    fun takeCommand(name: String, size: Long): String {
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        return "sh -c " + Guest.quote(
            listOf(
                "umask 077",
                "d=\"\$HOME/.argos/attachments\"; mkdir -p \"\$d\" && cd \"\$d\" || exit 3",
                "part=\".\$\$.part\"",
                "cat > \"\$part\" && [ \$(wc -c < \"\$part\") -eq $size ] || { rm -f \"\$part\"; exit 4; }",
                "s=${Guest.quote(name.substring(0, dot))}; e=${Guest.quote(name.substring(dot))}; f=\"\$s\$e\"; n=2",
                "while [ -e \"\$f\" ]; do f=\"\$s-\$n\$e\"; n=\$((n+1)); done",
                "mv \"\$part\" \"\$f\" && echo && echo \"$MARK\$d/\$f\"",
            ).joinToString("\n"),
        )
    }

    /** The path in what the server said, which may have a greeting of its own around it. */
    fun path(text: String): String? =
        text.replace("\r", "").lines().lastOrNull { it.startsWith("$MARK/") }?.removePrefix(MARK)

    /** Call on the main thread; [then] is called there too. */
    fun send(ctx: Context, server: Server, source: Uri, then: (End) -> Unit) {
        val app = ctx.applicationContext
        Background.net.execute {
            val local = GuestFiles.bringIn(app, source, OUTGOING)
            val file = local?.let { GuestFiles.file(app, it) }
            if (local == null || file == null) {
                Background.main { then(End.Unreadable) }
                return@execute
            }
            val size = file.length()
            // The servers are read on the main thread, where they are changed.
            Background.main {
                val line = Servers.sshTake(server, takeCommand(file.name, size), local)
                Background.net.execute {
                    val end = try {
                        // Time for a slow network: a minute, and what 50 KB a second takes.
                        if (line == null) End.Failed else read(RemoteRun.run(app, server, line, 60 + size / 50_000))
                    } catch (e: Exception) {
                        SpikeApp.recordFailure(app, "Could not send a file to a server", e)
                        End.Failed
                    } finally {
                        file.delete()
                    }
                    Background.main { then(end) }
                }
            }
        }
    }

    private fun read(end: RemoteRun.End): End = when (end) {
        is RemoteRun.End.Said -> path(end.text)?.takeIf { end.status == 0 }?.let { End.There(it) } ?: End.Failed
        RemoteRun.End.InTerminal -> End.InTerminal
        is RemoteRun.End.Broken -> End.Failed
    }
}
