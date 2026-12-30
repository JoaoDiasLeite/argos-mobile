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
import org.connectbot.terminal.VTermKey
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
    /** The server whose passwords may be typed here, and whether a CLI runs on it. Null for anything local. */
    server: Server? = null,
    serverCli: Boolean = false,
    /** Hears from the reader's thread when the program sets to work and when it waits; see [TerminalSignals]. */
    signals: TerminalSignals? = null,
    private val onExit: () -> Unit = {},
) {
    /** What the server clearly asks for now: it lights the Password button. */
    var asking by mutableStateOf<SecretPrompt.Kind?>(null)
        private set

    /** Null for anything but a server's terminal. */
    val secrets: SecretResponder? = server?.let {
        val book = Servers.book
        val through = book.gateway(it)
        SecretResponder(
            book.effective(it)?.user.orEmpty(), it.host, serverCli, Servers.secrets(context, it.id),
            write = { text -> send(text.toByteArray()) },
            onHint = { kind -> Background.main { asking = kind } },
            gateway = through?.let(book::effective)?.let { g ->
                SecretResponder.Gateway(g.user, g.host) { Servers.secrets(context, through.id).login() }
            },
        )
    }

    private val ssh: SshWatch? = server?.let { SshWatch() }

    /** The server's key, while ssh waits to be told whether it is the right one. */
    var keyQuestion by mutableStateOf<SshWatch.KeyQuestion?>(null)
        private set

    /** Why ssh gave up, once it did; and the key it was shown, when that is why. */
    var problem by mutableStateOf<SshWatch.Problem?>(null)
        private set
    val shownKey: String? get() = ssh?.shownKey

    /** Answers [keyQuestion]. */
    fun trustKey(yes: Boolean) {
        keyQuestion = null
        send(if (yes) "yes\r".toByteArray() else "no\r".toByteArray())
    }

    /** Null while the program runs; its exit status afterwards. */
    var exitStatus by mutableStateOf<Int?>(null)
        private set

    private val master: ParcelFileDescriptor
    private val pid: Int
    private val toProgram: FileOutputStream
    private val writer = Executors.newSingleThreadExecutor()

    val emulator: TerminalEmulator

    // Declared before the start below, which sets them.
    @Volatile
    private var foregroundNow = 0

    @Volatile
    private var backgroundNow = 0
    private var coloursReset = false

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
        foregroundNow = foreground.toArgb()
        backgroundNow = background.toArgb()
        emulator.setDefaultColors(foregroundNow, backgroundNow)
        // On its way before the emulator answers what was asked after it: a CLI that hears
        // those first takes it that nobody knows about this one.
        signals?.answer = { text -> send(text.toByteArray()) }
        thread(name = "pty-reader") {
            val fromProgram = FileInputStream(master.fileDescriptor)
            val buffer = ByteArray(16 * 1024)
            try {
                while (true) {
                    val n = fromProgram.read(buffer)
                    if (n < 0) break
                    watchModes(buffer, n)
                    signals?.output(buffer, n)
                    if (signals?.still != true) KeepAlive.stir()
                    emulator.writeInput(buffer, 0, n)
                    if (secrets != null) {
                        val text = String(buffer, 0, n, Charsets.UTF_8)
                        secrets.output(text)
                        watchSsh(text)
                    }
                    // A program that resets the terminal, or its colours, leaves the
                    // emulator painting black again behind every cell.
                    if (coloursReset) {
                        coloursReset = false
                        emulator.setDefaultColors(foregroundNow, backgroundNow)
                    }
                }
            } catch (_: IOException) {
                // The pty reports an I/O error once the program is gone: the end.
            } catch (_: IllegalStateException) {
                // The emulator was closed under us while the screen went away.
            }
            val status = Pty.waitFor(pid)
            Background.main {
                problem = ssh?.problem(status)
                exitStatus = status
                asking = null
                keyQuestion = null
                onExit()
            }
        }
    }

    private var questioned = false

    /** Only the reader thread calls it. */
    private fun watchSsh(text: String) {
        val watch = ssh ?: return
        watch.output(text)
        val question = watch.question()
        if (question == null && !questioned) return
        questioned = question != null
        Background.main { if (exitStatus == null) keyQuestion = question }
    }

    // What the program asked of the mouse. The emulator keeps this to itself, so
    // the private modes are read off the program's output on their way to it.
    /** The colours of text and background where the program asks for none. */
    fun colours(foreground: Int, background: Int) {
        foregroundNow = foreground
        backgroundNow = background
        if (usable) emulator.setDefaultColors(foreground, background)
    }

    @Volatile
    private var mouseModes = 0

    @Volatile
    private var mouseSgr = false

    // On its other screen a program draws everything itself and the terminal keeps no history of it.
    @Volatile
    private var otherScreen = false
    private var modeState = 0
    private val modeDigits = StringBuilder()

    /** Follows "ESC [ ? n ; n h" and "... l" across reads; only the reader thread calls it. */
    private fun watchModes(bytes: ByteArray, count: Int) {
        for (i in 0 until count) {
            val byte = bytes[i].toInt()
            when {
                byte == 0x1B -> modeState = 1
                modeState == 1 -> when (byte) {
                    '['.code -> modeState = 2
                    // "ESC c" resets the whole terminal.
                    'c'.code -> {
                        coloursReset = true
                        modeState = 0
                    }
                    ']'.code -> {
                        modeState = 4
                        modeDigits.setLength(0)
                    }
                    else -> modeState = 0
                }
                // "ESC ] 110", "111" and "104" put the default colours and the palette back.
                modeState == 4 -> if (byte in '0'.code..'9'.code && modeDigits.length < 8) {
                    modeDigits.append(byte.toChar())
                } else {
                    if (modeDigits.toString() in setOf("104", "110", "111")) coloursReset = true
                    modeState = 0
                }
                modeState == 2 -> {
                    modeState = if (byte == '?'.code) 3 else 0
                    modeDigits.setLength(0)
                }
                modeState == 3 -> when {
                    (byte in '0'.code..'9'.code || byte == ';'.code) && modeDigits.length < 48 -> modeDigits.append(byte.toChar())
                    byte == 'h'.code || byte == 'l'.code -> {
                        val on = byte == 'h'.code
                        modeDigits.split(';').forEach { mode ->
                            when (mode) {
                                "1000" -> mouseModes = if (on) mouseModes or 1 else mouseModes and 1.inv()
                                "1002" -> mouseModes = if (on) mouseModes or 2 else mouseModes and 2.inv()
                                "1003" -> mouseModes = if (on) mouseModes or 4 else mouseModes and 4.inv()
                                "1006" -> mouseSgr = on
                                "47", "1047", "1049" -> otherScreen = on
                            }
                        }
                        modeState = 0
                    }
                    else -> modeState = 0
                }
            }
        }
    }

    /**
     * A click of the left button on a cell, counted from 1, when the program
     * asked for the mouse. False when it did not: the tap is then nobody's.
     */
    fun click(column: Int, row: Int): Boolean {
        if (!usable || mouseModes == 0) return false
        val report = if (mouseSgr) {
            "\u001B[<0;$column;${row}M\u001B[<0;$column;${row}m".toByteArray()
        } else {
            // The older report holds a cell in one byte, which ends at 223.
            if (column > 223 || row > 223) return false
            byteArrayOf(0x1B, '['.code.toByte(), 'M'.code.toByte(), 32, (32 + column).toByte(), (32 + row).toByte()) +
                byteArrayOf(0x1B, '['.code.toByte(), 'M'.code.toByte(), 35, (32 + column).toByte(), (32 + row).toByte())
        }
        send(report)
        return true
    }

    /** Whether a drag is the program's to scroll with, not the terminal's own history. */
    val scrollsItself: Boolean get() = usable && (mouseModes != 0 || otherScreen)

    /**
     * Scrolls the program by [lines], up when positive: turns of the mouse wheel
     * over a cell when it asked for the mouse, else the arrow keys, as terminals
     * do for a program on its other screen.
     */
    fun scroll(lines: Int, column: Int, row: Int) {
        if (!scrollsItself || lines == 0) return
        val up = lines > 0
        repeat(kotlin.math.abs(lines)) {
            when {
                mouseModes == 0 -> emulator.dispatchKey(0, if (up) VTermKey.UP else VTermKey.DOWN)
                mouseSgr -> send("\u001B[<${if (up) 64 else 65};$column;${row}M".toByteArray())
                column <= 223 && row <= 223 -> send(
                    byteArrayOf(
                        0x1B, '['.code.toByte(), 'M'.code.toByte(),
                        (32 + if (up) 64 else 65).toByte(), (32 + column).toByte(), (32 + row).toByte(),
                    ),
                )
            }
        }
    }

    /** The CLI that has the terminal now, whoever started it. Reads files: not for the main thread. */
    fun agentInFront(): Cli? = if (usable) RunningAgent.of(pid) else null

    @Volatile
    private var closed = false

    /** False once the session was closed; the emulator must not be used then. */
    val usable: Boolean get() = !closed && exitStatus == null

    /** Raw bytes to the program, in order, off the calling thread. */
    fun send(bytes: ByteArray) {
        if (closed) return
        KeepAlive.stir()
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
