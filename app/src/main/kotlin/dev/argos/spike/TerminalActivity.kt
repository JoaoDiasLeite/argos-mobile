package dev.argos.spike

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme

/**
 * Spike 5: the CLI's own interactive screen in a real terminal emulator
 * (ConnectBot's termlib), with the phone keyboard, a key row and a message box.
 */
class TerminalActivity : ComponentActivity() {
    private var session: PtySession? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The screen is always dark, whatever the system theme: ask for light icons.
        val bars = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val command = intent.getStringExtra(EXTRA_COMMAND) ?: "claude"
        val started = try {
            PtySession(applicationContext, command, foreground = Text0, background = Bg0)
        } catch (e: Throwable) {
            SpikeApp.recordFailure(this, "Could not start '$command' in the terminal", e)
            finish()
            return
        }
        session = started
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent,
                    onPrimary = Bg0,
                    background = Bg0,
                    surface = Bg1,
                    onSurface = Text0,
                    outline = Border,
                ),
            ) {
                TerminalScreen(started, command) { url ->
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }
            }
        }
    }

    override fun onDestroy() {
        session?.close()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_COMMAND = "command"
    }
}
