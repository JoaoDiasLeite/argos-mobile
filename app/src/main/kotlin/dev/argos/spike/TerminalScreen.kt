package dev.argos.spike

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.connectbot.terminal.ModifierManager
import org.connectbot.terminal.Terminal
import org.connectbot.terminal.VTermKey

private const val MODIFIER_SHIFT = 1
private const val MODIFIER_CTRL = 4

/**
 * A session on screen: the CLI itself, drawn by a terminal that takes the rest
 * of the screen, with the phone keyboard typing straight into it. Above the
 * keyboard sit the other open terminals and one row of the keys a phone
 * keyboard lacks; its last button trades the keyboard for a panel with the
 * rest. A button in the top bar brings a message box instead, for a long text.
 *
 * The terminal is always dark: the CLIs pick colours for a dark background.
 */
@Composable
fun SessionScreen(session: Session) {
    val c = LocalArgos.current
    val context = LocalContext.current
    val host = LocalHost.current
    val dev = Settings.devMode.value
    val pty = session.pty
    val typeface = remember { TerminalFont.get(context) }
    var direct by rememberSaveable(session.id) { mutableStateOf(true) }
    var panel by rememberSaveable(session.id) { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    var draft by rememberSaveable(session.id) { mutableStateOf(session.draft) }
    var ctrl by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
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
    val typing = direct && exit == null
    val name = session.cli?.label ?: session.server?.name ?: session.title

    fun press(code: Int, modifier: Int = 0) {
        if (!pty.usable) return
        pty.emulator.dispatchKey(modifier or (if (ctrl) MODIFIER_CTRL else 0), code)
        ctrl = false
    }

    fun type(char: Char) {
        if (!pty.usable) return
        pty.emulator.dispatchCharacter(if (ctrl) MODIFIER_CTRL else 0, char.code)
        ctrl = false
    }

    fun close() {
        Sessions.close(context, session)
        Nav.pop()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg0)
            .safeDrawingPadding(),
    ) {
        TopBar(session.title, onBack = { Nav.pop() }, chip = session.place) {
            if (exit == null) {
                IconBtn(
                    Icons.Chat,
                    stringResource(R.string.session_box),
                    tint = if (direct) c.text1 else c.accent,
                ) { direct = !direct }
            }
            IconBtn(Icons.More, stringResource(R.string.action_more)) { menu = true }
        }

        // A restart swaps the program, and the text size is read once: both need a new terminal.
        key(pty, Settings.terminalTextSize.value) {
            Terminal(
                terminalEmulator = pty.emulator,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                typeface = typeface,
                initialFontSize = Settings.terminalTextSize.value.sp,
                backgroundColor = TerminalColors.background,
                foregroundColor = TerminalColors.foreground,
                keyboardEnabled = typing,
                showSoftKeyboard = typing && !panel,
                modifierManager = modifiers,
                onHyperlinkClick = host.openUrl,
            )
        }
        Hairline()

        if (exit != null) {
            Column(Modifier.fillMaxWidth().background(c.bg1).padding(16.dp)) {
                Text(stringResource(R.string.session_exited, name), color = c.text0, fontSize = 15.sp)
                if (dev) {
                    Text(
                        stringResource(R.string.session_exit_code, exit),
                        color = c.text2,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GhostButton(stringResource(R.string.action_close), Modifier.weight(1f)) { close() }
                    if (session.canRestart) {
                        PrimaryButton(stringResource(R.string.action_resume), Modifier.weight(1f), compact = true) {
                            Sessions.restart(context, session, resume = true)
                        }
                    }
                }
            }
            return@Column
        }

        Column(Modifier.fillMaxWidth().background(c.bg1)) {
            // The other open terminals, one tap away.
            val others = Sessions.list.filter { it.running || it.id == session.id }
            if (others.size > 1) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(start = 8.dp, end = 8.dp, top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    others.forEach { other ->
                        val current = other.id == session.id
                        Text(
                            other.title,
                            color = if (current) c.accent else c.text1,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .widthIn(max = 180.dp)
                                .clip(ControlShape)
                                .background(if (current) c.bg3 else c.bg2)
                                .clickable(enabled = !current, role = Role.Button) { Nav.swap(other) }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
            }

            // What a phone keyboard lacks, in one row that scrolls sideways.
            Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                    FlatKey("esc") { press(VTermKey.ESCAPE) }
                    FlatKey("tab") { press(VTermKey.TAB) }
                    FlatKey("ctrl", active = ctrl) { ctrl = !ctrl }
                    FlatKey("←", stringResource(R.string.key_left)) { press(VTermKey.LEFT) }
                    FlatKey("↑", stringResource(R.string.key_up)) { press(VTermKey.UP) }
                    FlatKey("↓", stringResource(R.string.key_down)) { press(VTermKey.DOWN) }
                    FlatKey("→", stringResource(R.string.key_right)) { press(VTermKey.RIGHT) }
                    FlatKey("-") { type('-') }
                    FlatKey("/") { type('/') }
                    FlatKey("|") { type('|') }
                    FlatKey("~") { type('~') }
                    FlatKey(stringResource(R.string.key_paste)) {
                        val text = clipboard.getText()?.text
                        if (pty.usable && !text.isNullOrEmpty()) pty.emulator.pasteText(text)
                    }
                }
                if (typing) {
                    IconBtn(
                        if (panel) Icons.Keyboard else Icons.More,
                        stringResource(if (panel) R.string.key_keyboard else R.string.key_more),
                        tint = if (panel) c.accent else c.text1,
                    ) { panel = !panel }
                }
            }

            if (typing && panel) {
                Column(
                    Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    KeyRow {
                        KeyButton("⏎", label = "Enter", wide = true) { press(VTermKey.ENTER) }
                        KeyButton("⇧tab", label = "Shift Tab", wide = true) { press(VTermKey.TAB, MODIFIER_SHIFT) }
                        KeyButton("home", wide = true) { press(VTermKey.HOME) }
                        KeyButton("end", wide = true) { press(VTermKey.END) }
                        KeyButton("pgUp", wide = true) { press(VTermKey.PAGEUP) }
                        KeyButton("pgDn", wide = true) { press(VTermKey.PAGEDOWN) }
                    }
                    KeyRow {
                        "cdzlraew".forEach { letter ->
                            KeyButton("^" + letter.uppercase(), label = "Control $letter", wide = true) {
                                if (pty.usable) pty.emulator.dispatchCharacter(MODIFIER_CTRL, letter.code)
                                ctrl = false
                            }
                        }
                    }
                    listOf("\\?@$*&!", "^%=`<>()", "{}[]:;\"'").forEach { row ->
                        KeyRow { row.forEach { symbol -> KeyButton(symbol.toString(), wide = true) { type(symbol) } } }
                    }
                    KeyRow {
                        KeyButton("ins", wide = true) { press(VTermKey.INS) }
                        KeyButton("del", wide = true) { press(VTermKey.DEL) }
                        (1..6).forEach { n -> KeyButton("F$n", wide = true) { press(VTermKey.FUNCTION_0 + n) } }
                    }
                }
            }

            if (!typing) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextInput(
                        draft, { draft = it }, stringResource(R.string.composer_hint),
                        Modifier.weight(1f), singleLine = false, minHeight = 46.dp, maxHeight = 132.dp,
                    )
                    Box(
                        Modifier
                            .size(46.dp)
                            .clip(ControlShape)
                            .background(c.accent)
                            .clickable(role = Role.Button) {
                                if (pty.usable) {
                                    if (draft.isNotEmpty()) pty.emulator.pasteText(draft)
                                    pty.emulator.dispatchKey(0, VTermKey.ENTER)
                                    draft = ""
                                }
                            }
                            .semantics { contentDescription = "send" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Send, null, tint = c.onAccent, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }

    if (menu) {
        Sheet(session.title, onDismiss = { menu = false }) {
            if (session.canRestart) {
                MenuRow(stringResource(R.string.session_restart)) {
                    menu = false
                    Sessions.restart(context, session, resume = false)
                }
            }
            MenuRow(stringResource(R.string.action_rename)) {
                menu = false
                renaming = true
            }
            SettingRow(stringResource(R.string.session_text_size)) {
                Stepper(Settings.terminalTextSize.value, 8..18, stringResource(R.string.session_text_size)) {
                    Settings.terminalTextSize.value = it
                }
            }
            MenuRow(stringResource(R.string.session_end), danger = true) {
                menu = false
                if (exit == null) confirmEnd = true else close()
            }
        }
    }
    if (renaming) {
        RenameSheet(stringResource(R.string.action_rename), session.title, onDismiss = { renaming = false }) {
            Sessions.rename(context, session, it)
            renaming = false
        }
    }
    if (confirmEnd) {
        ConfirmSheet(
            stringResource(R.string.session_end_title),
            stringResource(R.string.session_end_body),
            stringResource(R.string.session_end),
            onDismiss = { confirmEnd = false },
        ) {
            confirmEnd = false
            close()
        }
    }
}

/** One action in a sheet's list. */
@Composable
fun MenuRow(text: String, danger: Boolean = false, onClick: () -> Unit) {
    val c = LocalArgos.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = if (danger) c.error else c.text0, fontSize = 15.sp)
    }
}

/** A sheet with one text field and Save. */
@Composable
fun RenameSheet(title: String, current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(current) }
    Sheet(title, onDismiss) {
        TextInput(text, { text = it }, title, Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        PrimaryButton(
            stringResource(R.string.action_save),
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp),
            enabled = text.isNotBlank(),
        ) { onSave(text) }
    }
}

@Composable
private fun RowScope.KeyButton(
    text: String,
    label: String = text,
    active: Boolean = false,
    wide: Boolean = false,
    onClick: () -> Unit,
) {
    val c = LocalArgos.current
    Box(
        Modifier
            .then(if (wide) Modifier.weight(1f) else Modifier.widthIn(min = 50.dp))
            .heightIn(min = 36.dp)
            .clip(ControlShape)
            .background(if (active) c.bg3 else c.bg2)
            .border(1.dp, if (active) c.accent else c.border, ControlShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = c.text0, fontSize = 14.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
    }
}

/** A key of the row above the keyboard: plain text, no box, as wide as its name. */
@Composable
private fun FlatKey(text: String, label: String = text, active: Boolean = false, onClick: () -> Unit) {
    val c = LocalArgos.current
    Box(
        Modifier
            .heightIn(min = 44.dp)
            .widthIn(min = 44.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (active) c.accent else c.text0,
            fontSize = 15.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
        )
    }
}

@Composable
private fun KeyRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), content = content)
}
