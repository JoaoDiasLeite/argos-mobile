package dev.argos.spike

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors

/** One screen: run the spike, read the log, copy or share it. */
class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val buffer = StringBuilder()
    private lateinit var log: TextView
    private lateinit var scroll: ScrollView
    private lateinit var buttons: List<Button>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val pad = (16 * resources.displayMetrics.density).toInt()

        val run = Button(this).apply {
            text = "Spike 1"
            setOnClickListener { start { it.runSpike1(reset = false) } }
        }
        val reset = Button(this).apply {
            text = "Reset + spike 1"
            setOnClickListener { start { it.runSpike1(reset = true) } }
        }
        val claude = Button(this).apply {
            text = "Spike 2"
            setOnClickListener { start { it.runSpike2() } }
        }
        val copy = Button(this).apply {
            text = "Copy log"
            setOnClickListener {
                val clipboard = getSystemService(ClipboardManager::class.java)
                clipboard.setPrimaryClip(ClipData.newPlainText("Argos spike 1", buffer.toString()))
            }
        }
        val share = Button(this).apply {
            text = "Share"
            setOnClickListener {
                val send = Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, buffer.toString())
                startActivity(Intent.createChooser(send, "Share log"))
            }
        }
        val signIn = Button(this).apply {
            text = "Sign in"
            setOnClickListener { openTerminal("claude auth login") }
        }
        val terminal = Button(this).apply {
            text = "Claude"
            setOnClickListener { openTerminal("claude") }
        }
        val turn = Button(this).apply {
            text = "Real turn"
            setOnClickListener { start { it.runTurn() } }
        }
        buttons = listOf(run, reset, claude, turn)

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            listOf(run, reset, claude, turn).forEach { addView(it) }
        }
        val logBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            listOf(signIn, terminal, copy, share).forEach { addView(it) }
        }
        log = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextIsSelectable(true)
            text = "Spike 1: do downloaded Linux binaries run under proot on this phone?\n" +
                "Downloads about 4 MB, then some tens of MB of packages.\n\n" +
                "Spike 2: does the official Claude Code binary start there?\n" +
                "Needs spike 1 first. Downloads about 160 MB and uses about 330 MB. Use Wi-Fi.\n\n" +
                "Sign in, then Real turn: the rest of spike 2. Real turn sends one small\n" +
                "prompt on your plan.\n\n" +
                "Claude: spike 5, the CLI's own screen in a real terminal emulator.\n"
        }
        scroll = ScrollView(this).apply { addView(log) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setPadding(pad, pad, pad, pad)
            addView(bar)
            addView(logBar)
            addView(
                scroll,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
            )
        }
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        SpikeApp.takeFailure(this)?.let { append("\n--- last failure ---\n$it") }
    }

    private fun openTerminal(command: String) {
        startActivity(
            Intent(this, TerminalActivity::class.java).putExtra(TerminalActivity.EXTRA_COMMAND, command),
        )
    }

    private fun start(body: (Spike) -> Unit) {
        buttons.forEach { it.isEnabled = false }
        buffer.setLength(0)
        log.text = ""
        worker.execute {
            try {
                body(Spike(applicationContext, ::append))
            } catch (e: Throwable) {
                append("\nStopped by an unexpected error: $e")
            }
            runOnUiThread { buttons.forEach { it.isEnabled = true } }
        }
    }

    private fun append(line: String) {
        runOnUiThread {
            buffer.append(line).append('\n')
            log.append(line + "\n")
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }
}
