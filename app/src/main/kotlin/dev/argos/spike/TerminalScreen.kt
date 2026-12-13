package dev.argos.spike

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.connectbot.terminal.ModifierManager
import org.connectbot.terminal.Terminal
import org.connectbot.terminal.VTermKey

private const val MODIFIER_SHIFT = 1
private const val MODIFIER_CTRL = 4

/**
 * A session on screen. Chat mode: the phone keyboard types into a message box and
 * Send pastes the text and presses Enter. Terminal mode: the keyboard types straight
 * into the program. Switching never restarts the program.
 *
 * The terminal itself is always dark: the CLI picks its own colours for a dark
 * background, and they would be unreadable on a light one.
 */
@Composable
fun SessionScreen(
    session: Session,
    onBack: () -> Unit,
    onEnd: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val c = LocalArgos.current
    val context = LocalContext.current
    val pty = session.pty
    val typeface = remember { TerminalFont.get(context) }
    var chatMode by rememberSaveable(session.id) { mutableStateOf(true) }
    var draft by rememberSaveable(session.id) { mutableStateOf("") }
    var ctrl by remember { mutableStateOf(false) }
    var confirmEnd by remember { mutableStateOf(false) }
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
    val exit = pty.exitStatus

    fun key(code: Int, modifier: Int = 0) {
        if (!pty.usable) return
        pty.emulator.dispatchKey(modifier or (if (ctrl) MODIFIER_CTRL else 0), code)
        ctrl = false
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg0)
            .safeDrawingPadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Back, stringResource(R.string.action_back), tint = c.text0)
            }
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text(
                    session.title,
                    color = c.text0,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (exit == null) {
                        stringResource(R.string.state_running)
                    } else {
                        stringResource(R.string.state_exited, exit)
                    },
                    color = if (exit == null) c.text1 else c.warn,
                    fontSize = 12.sp,
                    maxLines = 1,
                )
            }
            ModeButton(stringResource(R.string.mode_chat), chatMode) { chatMode = true }
            ModeButton(stringResource(R.string.mode_terminal), !chatMode) { chatMode = false }
            IconButton(onClick = { if (exit == null) confirmEnd = true else onEnd() }) {
                Icon(Icons.Close, stringResource(R.string.session_end), tint = c.text1)
            }
        }

        Terminal(
            terminalEmulator = pty.emulator,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            typeface = typeface,
            initialFontSize = 11.sp,
            backgroundColor = DarkColors.bg0,
            foregroundColor = DarkColors.text0,
            keyboardEnabled = !chatMode && exit == null,
            showSoftKeyboard = !chatMode && exit == null,
            modifierManager = modifiers,
            onHyperlinkClick = onOpenUrl,
        )

        if (exit == null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                KeyButton("Esc") { key(VTermKey.ESCAPE) }
                KeyButton("Tab") { key(VTermKey.TAB) }
                KeyButton("⇧Tab", label = "Shift Tab") { key(VTermKey.TAB, MODIFIER_SHIFT) }
                KeyButton("Ctrl", active = ctrl) { ctrl = !ctrl }
                KeyButton("^C", label = "Control C") {
                    if (pty.usable) pty.emulator.dispatchCharacter(MODIFIER_CTRL, 'c'.code)
                    ctrl = false
                }
                KeyButton("↑", label = "Up") { key(VTermKey.UP) }
                KeyButton("↓", label = "Down") { key(VTermKey.DOWN) }
                KeyButton("←", label = "Left") { key(VTermKey.LEFT) }
                KeyButton("→", label = "Right") { key(VTermKey.RIGHT) }
                KeyButton("⏎", label = "Enter") { key(VTermKey.ENTER) }
            }
        }

        if (exit != null) {
            Row(
                Modifier.fillMaxWidth().padding(8.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                SecondaryButton(stringResource(R.string.action_close), onClick = onEnd)
            }
        } else if (chatMode) {
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.weight(1f).heightIn(max = 140.dp),
                    placeholder = { Text(stringResource(R.string.composer_hint), color = c.text2) },
                    shape = SurfaceShape,
                )
                PrimaryButton(stringResource(R.string.composer_send)) {
                    if (pty.usable) {
                        if (draft.isNotEmpty()) pty.emulator.pasteText(draft)
                        pty.emulator.dispatchKey(0, VTermKey.ENTER)
                        draft = ""
                    }
                }
            }
        }
    }

    if (confirmEnd) {
        AlertDialog(
            onDismissRequest = { confirmEnd = false },
            title = { Text(stringResource(R.string.session_end_title)) },
            text = { Text(stringResource(R.string.session_end_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmEnd = false
                    onEnd()
                }) { Text(stringResource(R.string.session_end_confirm), color = c.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmEnd = false }) {
                    Text(stringResource(R.string.action_cancel), color = c.text0)
                }
            },
            shape = SurfaceShape,
            containerColor = c.bg1,
        )
    }
}

@Composable
private fun ModeButton(text: String, selected: Boolean, onClick: () -> Unit) {
    val c = LocalArgos.current
    Button(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 40.dp).padding(horizontal = 2.dp),
        shape = ControlShape,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) c.bg3 else c.bg0,
            contentColor = if (selected) c.text0 else c.text1,
        ),
    ) {
        Text(text, fontSize = 13.sp, maxLines = 1)
    }
}

@Composable
private fun KeyButton(text: String, label: String = text, active: Boolean = false, onClick: () -> Unit) {
    val c = LocalArgos.current
    Button(
        onClick = onClick,
        modifier = Modifier
            .heightIn(min = 44.dp)
            .widthIn(min = 48.dp)
            .semantics { contentDescription = label },
        shape = ControlShape,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (active) c.bg3 else c.bg2,
            contentColor = c.text0,
        ),
    ) {
        Text(text, fontSize = 13.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
    }
}
