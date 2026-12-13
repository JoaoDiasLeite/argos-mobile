package dev.argos.spike

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.connectbot.terminal.ModifierManager
import org.connectbot.terminal.Terminal
import org.connectbot.terminal.VTermKey

// The dark theme of Argos (global.css).
internal val Bg0 = Color(0xFF141312)
internal val Bg1 = Color(0xFF1C1B19)
internal val Bg2 = Color(0xFF252320)
internal val Bg3 = Color(0xFF302D29)
internal val Border = Color(0xFF302C28)
internal val Text0 = Color(0xFFEFECE8)
internal val Text1 = Color(0xFFB3ADA4)
internal val Accent = Color(0xFFDF7A52)
internal val Warn = Color(0xFFD9A83C)

private const val MODIFIER_CTRL = 4

/**
 * A session on screen. Chat mode: the phone keyboard types into a message box and
 * Send pastes the text and presses Enter. Terminal mode: the keyboard types straight
 * into the program. Switching never restarts the program.
 */
@Composable
fun TerminalScreen(session: PtySession, title: String, onOpenUrl: (String) -> Unit) {
    var chatMode by remember { mutableStateOf(true) }
    var draft by remember { mutableStateOf("") }
    var ctrl by remember { mutableStateOf(false) }
    val modifiers = remember {
        object : ModifierManager {
            override fun isCtrlActive() = ctrl
            override fun isAltActive() = false
            override fun isShiftActive() = false
            override fun clearTransients() {
                ctrl = false
            }
        }
    }
    val exit = session.exitStatus

    fun key(code: Int) {
        if (session.exitStatus != null) return
        session.emulator.dispatchKey(if (ctrl) MODIFIER_CTRL else 0, code)
        ctrl = false
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Bg0)
            .safeDrawingPadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, color = Text0, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(
                    if (exit == null) "running" else "exited with $exit",
                    color = if (exit == null) Text1 else Warn,
                    fontSize = 12.sp,
                )
            }
            ModeButton("Chat", chatMode) { chatMode = true }
            ModeButton("Terminal", !chatMode) { chatMode = false }
        }

        Terminal(
            terminalEmulator = session.emulator,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            initialFontSize = 11.sp,
            backgroundColor = Bg0,
            foregroundColor = Text0,
            keyboardEnabled = !chatMode && exit == null,
            showSoftKeyboard = !chatMode,
            modifierManager = modifiers,
            onHyperlinkClick = onOpenUrl,
        )

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            KeyButton("Esc", Modifier.weight(1f)) { key(VTermKey.ESCAPE) }
            KeyButton("Tab", Modifier.weight(1f)) { key(VTermKey.TAB) }
            KeyButton("Ctrl", Modifier.weight(1f), active = ctrl) { ctrl = !ctrl }
            KeyButton("↑", Modifier.weight(1f), label = "Up") { key(VTermKey.UP) }
            KeyButton("↓", Modifier.weight(1f), label = "Down") { key(VTermKey.DOWN) }
            KeyButton("←", Modifier.weight(1f), label = "Left") { key(VTermKey.LEFT) }
            KeyButton("→", Modifier.weight(1f), label = "Right") { key(VTermKey.RIGHT) }
            KeyButton("⏎", Modifier.weight(1f), label = "Enter") { key(VTermKey.ENTER) }
        }

        if (chatMode) {
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.weight(1f).heightIn(max = 140.dp),
                    placeholder = { Text("Message for the CLI", color = Text1) },
                    enabled = exit == null,
                    shape = RoundedCornerShape(4.dp),
                )
                Button(
                    onClick = {
                        if (draft.isNotEmpty()) session.emulator.pasteText(draft)
                        session.emulator.dispatchKey(0, VTermKey.ENTER)
                        draft = ""
                    },
                    enabled = exit == null,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Bg0),
                ) {
                    Text("Send", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun ModeButton(text: String, selected: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (selected) Bg3 else Color.Transparent,
            contentColor = if (selected) Text0 else Text1,
        ),
    ) {
        Text(text, fontSize = 13.sp)
    }
}

@Composable
private fun KeyButton(
    text: String,
    modifier: Modifier = Modifier,
    label: String = text,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 44.dp).semantics { contentDescription = label },
        shape = RoundedCornerShape(8.dp),
        contentPadding = PaddingValues(0.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (active) Bg3 else Bg2,
            contentColor = Text0,
        ),
    ) {
        Text(text, fontSize = 13.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
    }
}
