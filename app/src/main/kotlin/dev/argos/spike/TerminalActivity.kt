package dev.argos.spike

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.text.InputType
import android.text.util.Linkify
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.FileOutputStream
import java.io.IOException
import kotlin.concurrent.thread

/**
 * A crude terminal, only good enough to get through the CLI's own sign-in: it runs
 * one command on a real pty, shows its output with the escape sequences removed and
 * sends typed lines and a few keys. It is not a terminal emulator; screens that
 * redraw themselves show up as repeated text.
 */
class TerminalActivity : Activity() {
    private lateinit var command: EditText
    private lateinit var output: TextView
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var startButton: Button
    private val text = StringBuilder()
    private var master: ParcelFileDescriptor? = null
    private var writer: FileOutputStream? = null
    private var pid = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val pad = (12 * resources.displayMetrics.density).toInt()

        command = EditText(this).apply {
            setText("claude auth login")
            typeface = Typeface.MONOSPACE
            textSize = 13f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        startButton = Button(this).apply {
            text = "Start"
            setOnClickListener { start() }
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(command, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(startButton)
        }
        output = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextIsSelectable(true)
            autoLinkMask = Linkify.WEB_URLS
            linksClickable = true
            text = "Start runs the command above inside the guest, on a pty.\n" +
                "Tap a link in the output to open it in the browser, then come back here.\n"
        }
        scroll = ScrollView(this).apply { addView(output) }

        val keys = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(key("Enter", "\r"))
            addView(key("Esc", "\u001b"))
            addView(key("Up", "\u001b[A"))
            addView(key("Down", "\u001b[B"))
            addView(key("Ctrl-C", "\u0003"))
        }
        input = EditText(this).apply {
            hint = "Text to send"
            typeface = Typeface.MONOSPACE
            textSize = 13f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val send = Button(this).apply {
            text = "Send"
            setOnClickListener {
                send(input.text.toString() + "\r")
                input.setText("")
            }
        }
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(send)
        }
        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                fitsSystemWindows = true
                setPadding(pad, pad, pad, pad)
                addView(top)
                addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
                addView(keys)
                addView(bottom)
            },
        )
    }

    private fun key(label: String, bytes: String) = Button(this).apply {
        text = label
        setOnClickListener { send(bytes) }
    }

    private fun start() {
        val spike = Spike(applicationContext) { }
        val argv = spike.guestArgv(command.text.toString())
        val env = spike.guestEnv(Spike.CLAUDE_ENV).map { (k, v) -> "$k=$v" }
        val started = try {
            // Very wide on purpose: long sign-in links must not be wrapped by the CLI,
            // or tapping them would open half a link.
            Pty.spawn(argv.toTypedArray(), env.toTypedArray(), 40, 1000)
        } catch (e: IOException) {
            show("could not start: ${e.message}\n")
            return
        }
        startButton.isEnabled = false
        text.setLength(0)
        val fd = ParcelFileDescriptor.adoptFd(started[0])
        master = fd
        pid = started[1]
        writer = FileOutputStream(fd.fileDescriptor)
        thread(name = "pty-reader") {
            val reader = ParcelFileDescriptor.AutoCloseInputStream(fd).reader(Charsets.UTF_8)
            val chunk = CharArray(4096)
            try {
                while (true) {
                    val n = reader.read(chunk)
                    if (n < 0) break
                    show(String(chunk, 0, n))
                }
            } catch (_: IOException) {
                // The pty reports an I/O error once the child is gone: that is the end.
            }
            val status = Pty.waitFor(started[1])
            show("\n[exited with $status]\n")
            runOnUiThread {
                writer = null
                master = null
                pid = 0
                startButton.isEnabled = true
            }
        }
    }

    private fun send(bytes: String) {
        val target = writer ?: return
        thread {
            try {
                target.write(bytes.toByteArray())
            } catch (_: IOException) {
                // Process already gone.
            }
        }
    }

    private fun show(raw: String) {
        val clean = raw
            .replace(OSC, "")
            .replace(CSI, "")
            .replace(OTHER_ESCAPE, "")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        runOnUiThread {
            text.append(clean)
            if (text.length > MAX_CHARS) text.delete(0, text.length - MAX_CHARS)
            output.text = text
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    override fun onDestroy() {
        if (pid > 0) android.os.Process.killProcess(pid)
        super.onDestroy()
    }

    private companion object {
        const val MAX_CHARS = 30_000
        val OSC = Regex("\u001b\\][^\u0007\u001b]*(\u0007|\u001b\\\\)")
        val CSI = Regex("\u001b\\[[0-9;?<=>]*[ -/]*[@-~]")
        val OTHER_ESCAPE = Regex("\u001b[@-Z\\\\^_=>78]")
    }
}
