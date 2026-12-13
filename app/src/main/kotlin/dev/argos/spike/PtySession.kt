package dev.argos.spike

import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.connectbot.terminal.TerminalEmulator
import org.connectbot.terminal.TerminalEmulatorFactory
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * One guest command on a pty, joined to a terminal emulator: bytes the program
 * prints go into the emulator, keys the emulator produces go to the program, and
 * the emulator's size changes become window-size changes on the pty.
 */
class PtySession(
    context: Context,
    command: String,
    environment: Map<String, String>,
    folder: String,
    /** Where the program starts, inside the guest. */
    cwd: String,
    foreground: Color,
    background: Color,
    private val onExit: () -> Unit = {},
) {
    /** Null while the program runs; its exit status afterwards. */
    var exitStatus by mutableStateOf<Int?>(null)
        private set

    private val master: ParcelFileDescriptor
    private val pid: Int
    private val toProgram: FileOutputStream
    private val writer = Executors.newSingleThreadExecutor()

    val emulator: TerminalEmulator

    init {
        val guest = Guest(context)
        val argv = guest.argv("mkdir -p /root/work ${Guest.quote(folder)} ${Guest.quote(cwd)} && cd ${Guest.quote(cwd)} && $command")
        val env = guest.env(environment).map { (k, v) -> "$k=$v" }
        val started = Pty.spawn(argv.toTypedArray(), env.toTypedArray(), 24, 80)
        master = ParcelFileDescriptor.adoptFd(started[0])
        pid = started[1]
        toProgram = FileOutputStream(master.fileDescriptor)
        emulator = TerminalEmulatorFactory.create(
            initialRows = 24,
            initialCols = 80,
            defaultForeground = foreground,
            defaultBackground = background,
            onKeyboardInput = ::send,
            onResize = { size -> Pty.resize(master.fd, size.rows, size.columns) },
            autoDetectUrls = true,
        )
        // The factory's colours reach the Compose side only; without this the
        // emulator itself keeps painting black behind every cell.
        emulator.setDefaultColors(foreground.toArgb(), background.toArgb())
        thread(name = "pty-reader") {
            val fromProgram = FileInputStream(master.fileDescriptor)
            val buffer = ByteArray(16 * 1024)
            try {
                while (true) {
                    val n = fromProgram.read(buffer)
                    if (n < 0) break
                    emulator.writeInput(buffer, 0, n)
                }
            } catch (_: IOException) {
                // The pty reports an I/O error once the program is gone: the end.
            } catch (_: IllegalStateException) {
                // The emulator was closed under us while the screen went away.
            }
            val status = Pty.waitFor(pid)
            Background.main {
                exitStatus = status
                onExit()
            }
        }
    }

    @Volatile
    private var closed = false

    /** False once the session was closed; the emulator must not be used then. */
    val usable: Boolean get() = !closed && exitStatus == null

    /** Raw bytes to the program, in order, off the calling thread. */
    fun send(bytes: ByteArray) {
        if (closed) return
        writer.execute {
            try {
                toProgram.write(bytes)
            } catch (_: IOException) {
                // Program already gone.
            }
        }
    }

    fun close() {
        if (closed) return
        closed = true
        if (exitStatus == null) android.os.Process.killProcess(pid)
        writer.shutdown()
        try {
            master.close()
        } catch (_: IOException) {
        }
        emulator.close()
    }
}
