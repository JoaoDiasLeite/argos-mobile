package dev.argos.spike

import android.net.Uri
import android.text.TextPaint
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlin.math.ceil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.connectbot.terminal.Terminal
import org.connectbot.terminal.VTermKey

/**
 * A session on screen: the CLI itself, drawn by a terminal that takes the whole
 * screen, with the phone keyboard typing straight into it. Under it sit the
 * open terminals, then one row of the keys a phone keyboard lacks; the last
 * button of the terminals' bar trades the keyboard for a panel with the rest,
 * and brings the keyboard back once it was put away. A long press on the
 * terminal is read by [TerminalTouch].
 * Tapping the terminal's own name brings its options, a message box among them.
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
    // A first message the CLI could not take waits in the message box, so the box opens with it.
    var direct by rememberSaveable(session.id) { mutableStateOf(session.draft.isEmpty()) }
    var panel by rememberSaveable(session.id) { mutableStateOf(false) }
    var panelTab by rememberSaveable(session.id) { mutableStateOf(0) }
    // The keyboard put away, with the bars resting on the bottom edge.
    var lowered by rememberSaveable(session.id) { mutableStateOf(false) }
    var keyboardUp by remember { mutableStateOf(false) }
    val touch = remember { TerminalTouchState() }
    // Counts the times the keyboard was asked for again.
    var kick by remember { mutableStateOf(0) }
    // Counts the keys that did not come from the keyboard: its editor must forget its line then.
    var touched by remember { mutableStateOf(0) }
    val clipboard = LocalClipboardManager.current
    var draft by rememberSaveable(session.id) { mutableStateOf(session.draft) }
    var ctrl by remember { mutableStateOf(false) }
    var alt by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var confirmEnd by remember { mutableStateOf(false) }
    // The phone's file picker is over the screen: the keyboard it sends away is not put away.
    var picking by remember { mutableStateOf(false) }
    // The password bar was closed: the keys stay until the server asks anew.
    var unasked by remember { mutableStateOf(false) }
    // The sheets for sending the password: write one, or confirm typing the saved one with no prompt in sight.
    var writing by remember { mutableStateOf(false) }
    var forcing by remember { mutableStateOf(false) }
    var elevating by remember { mutableStateOf(false) }
    val exit = pty.exitStatus
    // A sheet may hold a text field of its own, which then has the keyboard.
    val sheet = menu || adding || renaming || confirmEnd || picking || writing || forcing || elevating
    val typing = direct && exit == null
    // The keyboard may come and go as the screen opens, and a sheet's own closes a moment
    // after the sheet: neither is the user putting it away.
    var settling by remember { mutableStateOf(true) }
    var opening by remember { mutableStateOf(true) }
    LaunchedEffect(sheet) {
        if (sheet) {
            settling = true
        } else if (settling) {
            delay(if (opening) 1500 else 500)
            opening = false
            if (!keyboardUp && !panel && !lowered) kick++
            settling = false
        }
    }
    val asked = pty.asking != null
    // Over the bar of the terminals, and the key row goes while it is there.
    val passwordBar = asked && !unasked && exit == null
    LaunchedEffect(asked) {
        // The panel leaves no key row for the password bar to stand in for.
        if (asked) panel = false else unasked = false
    }
    val name = session.cli?.label ?: session.server?.name ?: session.title
    // Whose keys the row shows. A chat is one CLI from start to end; in a shell of this phone
    // one may be started by hand at any time, so there it is looked for.
    var found by remember(pty) { mutableStateOf<Cli?>(null) }
    val agent = when (session.kind) {
        SessionKind.Chat -> session.cli
        SessionKind.Ssh -> session.remoteCli
        SessionKind.Shell -> found
        SessionKind.SignIn -> null
    }
    LaunchedEffect(pty, exit) {
        if (session.kind != SessionKind.Shell) return@LaunchedEffect
        while (exit == null) {
            found = withContext(Dispatchers.IO) { pty.agentInFront() }
            delay(1000)
            // No frame comes while the app is out of sight, and nothing is looked for then.
            withFrameNanos {}
        }
        found = null
    }
    val shellTitle = stringResource(R.string.alpha_shell)
    val untitledChat = stringResource(R.string.chat_untitled)

    fun held(): Int = (if (ctrl) MODIFIER_CTRL else 0) or (if (alt) MODIFIER_ALT else 0)

    fun release() {
        ctrl = false
        alt = false
    }

    // A chat started without a first message is called "New chat". It takes the
    // name of the first line written to it here; a line that is a command of the
    // CLI ("/model") is not a name. Only chats: a server's first line may be a password.
    val line = remember(session.id) { StringBuilder() }

    fun nameFrom(text: String) {
        val name = text.trim().lineSequence().firstOrNull().orEmpty().take(48)
        if (session.kind == SessionKind.Chat && session.title == untitledChat && name.isNotBlank() && !name.startsWith("/")) {
            Sessions.rename(context, session, name)
        }
    }

    fun press(code: Int, modifier: Int = 0, fromKeyboard: Boolean = false) {
        if (!pty.usable) return
        if (!fromKeyboard) touched++
        pty.secrets?.userTyped()
        val mods = modifier or held()
        when {
            code == VTermKey.ENTER && mods == 0 -> {
                nameFrom(line.toString())
                line.setLength(0)
            }
            code == VTermKey.BACKSPACE && line.isNotEmpty() -> line.setLength(line.offsetByCodePoints(line.length, -1))
        }
        pty.emulator.dispatchKey(mods, code)
        release()
    }

    fun paste(text: String) {
        if (pty.usable && text.isNotEmpty()) {
            touched++
            pty.secrets?.userTyped()
            line.append(text)
            pty.emulator.pasteText(text)
        }
    }

    fun say(text: Int) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

    // A file brought in lands in a hidden folder of the session's project, or of the home
    // folder on its server, and its path is written to the terminal: a CLI reads an image
    // from its path.
    fun attach(source: Uri) {
        val server = session.server
        if (server != null) {
            say(R.string.attach_sending)
            ServerFiles.send(context, server, source) { end ->
                when (end) {
                    is ServerFiles.End.There -> paste("${end.path} ")
                    ServerFiles.End.Unreadable -> say(R.string.attach_unreadable)
                    ServerFiles.End.InTerminal -> say(R.string.attach_no_password)
                    ServerFiles.End.Failed -> say(R.string.attach_not_sent)
                }
            }
            return
        }
        val folder = Attachments.folder(session.project?.path ?: "/root")
        Background.io.execute {
            val path = GuestFiles.bringIn(context.applicationContext, source, folder)
            Background.main { if (path != null) paste("$path ") else say(R.string.attach_unreadable) }
        }
    }

    /** An image or a file copied in another app, when the clipboard holds no text. */
    fun clipboardFile(): Uri? {
        if (!session.takesFiles) return null
        val clip = context.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip ?: return null
        return if (clip.itemCount > 0) clip.getItemAt(0).uri else null
    }

    fun typePoint(point: Int, modifier: Int = 0) {
        if (!pty.usable) return
        val mods = modifier or held()
        // Ctrl+V is how a CLI is told to take an image from the clipboard, and it cannot reach the phone's.
        if (agent != null && mods == MODIFIER_CTRL && (point == 'v'.code || point == 'V'.code)) {
            val copied = if (clipboard.getText().isNullOrEmpty()) clipboardFile() else null
            if (copied != null) {
                touched++
                release()
                attach(copied)
                return
            }
        }
        pty.secrets?.userTyped()
        // Ctrl and a letter is an order to the program, and ends the line being written.
        if (mods == 0) line.appendCodePoint(point) else line.setLength(0)
        pty.emulator.dispatchCharacter(mods, point)
        release()
    }

    fun type(char: Char) {
        touched++
        typePoint(char.code)
    }

    fun control(letter: Char) {
        if (letter == 'v') {
            release()
            typePoint(letter.code, MODIFIER_CTRL)
            touched++
            return
        }
        touched++
        line.setLength(0)
        pty.secrets?.userTyped()
        if (pty.usable) pty.emulator.dispatchCharacter(MODIFIER_CTRL, letter.code)
        release()
    }

    /** A shortcut of the CLI, whatever the ctrl and alt keys of the row say. */
    fun act(action: RowKey.Action) {
        if (!pty.usable) return
        touched++
        pty.secrets?.userTyped()
        if (action.sends) {
            nameFrom(line.toString())
            line.setLength(0)
        }
        action.strokes.forEach { stroke ->
            if (stroke.char != null) {
                pty.emulator.dispatchCharacter(stroke.modifiers, stroke.char.code)
            } else {
                pty.emulator.dispatchKey(stroke.modifiers, stroke.key)
            }
        }
        release()
    }

    /** Sends the password: the saved one at once, or a sheet to write it in. */
    fun password(force: Boolean = false) {
        if (!pty.usable) return
        touched++
        when (pty.secrets?.send(force)) {
            SecretResponder.Outcome.NoSecret -> writing = true
            SecretResponder.Outcome.NoPrompt -> forcing = true
            else -> Unit
        }
    }

    fun elevate(confirmed: Boolean = false) {
        if (!pty.usable) return
        if (session.server?.production == true && !confirmed) {
            elevating = true
            return
        }
        touched++
        pty.secrets?.elevate()
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { picked ->
        picking = false
        if (picked != null) attach(picked)
    }

    fun pasteClipboard() {
        val text = clipboard.getText()?.text.orEmpty()
        if (text.isNotEmpty()) paste(text) else clipboardFile()?.let { attach(it) }
    }

    fun close() {
        Sessions.close(context, session)
        Nav.pop()
    }

    fun show(next: Session?) {
        adding = false
        if (next != null) Nav.swap(next)
    }

    // Every change of the terminal's size makes the program in it draw its whole
    // screen again, which shows as a flicker. So while the keyboard is in use the
    // terminal keeps one size: the room under it is that of the keyboard at its
    // tallest, whether the keyboard, a shorter layout of it ("123") or the panel
    // is there. What a shorter keyboard leaves over is a band in the terminal's
    // colour above the terminal. Putting the keyboard away gives the room to the
    // terminal, in one change of size; bringing it back is one more.
    val density = LocalDensity.current
    val keyboardNow = WindowInsets.ime.getBottom(density)
    val bars = WindowInsets.navigationBars.getBottom(density)
    var room by remember {
        mutableStateOf(Settings.terminalKeyboardRoom.value.takeIf { it > 0 } ?: with(density) { 300.dp.roundToPx() })
    }
    var measured by remember { mutableStateOf(false) }
    LaunchedEffect(keyboardNow) {
        if (keyboardNow <= bars) return@LaunchedEffect
        // Still for a moment: the keyboard is up, not on its way.
        delay(350)
        if (!measured || keyboardNow > room) {
            measured = true
            room = keyboardNow
            Settings.terminalKeyboardRoom.value = keyboardNow
        }
    }
    // Leaving the app sends the keyboard away, which looks like the user putting it away; the
    // system then brings it back by itself on the return. With the bars left on the bottom edge
    // they would be behind it. One on its way down is gone before this is over.
    val covering = keyboardNow > bars && typing && lowered && !panel && !sheet
    LaunchedEffect(covering) {
        if (!covering) return@LaunchedEffect
        delay(600)
        lowered = false
    }
    val reserve = maxOf(room, keyboardNow, bars)
    val keyboardMode = pty.exitStatus == null && direct
    // What is under the bars now: the keyboard, or the system's own bar.
    val under = if (keyboardMode && (panel || lowered)) bars else maxOf(keyboardNow, bars)
    val band = if (keyboardMode && !panel && !lowered) reserve - under else 0
    val panelHeight = with(density) { maxOf(reserve - bars, 160.dp.roundToPx()).toDp() } + 40.dp

    // The size of one cell, measured as the terminal measures it.
    val textSize = with(density) { Settings.terminalTextSize.value.sp.toPx() }
    val cell = remember(typeface, textSize) {
        val paint = TextPaint().apply {
            this.typeface = typeface
            this.textSize = textSize
        }
        paint.measureText("M") to ceil(paint.fontMetrics.descent - paint.fontMetrics.ascent)
    }

    val view = LocalView.current
    val scope = rememberCoroutineScope()
    var moving by remember(pty) { mutableStateOf<Job?>(null) }

    /** Takes the cursor of Antigravity's message to a cell tapped in it; see [Prompt]. */
    fun cursorTo(column: Int, row: Int) {
        moving?.cancel()
        if (!pty.usable) return
        val prompt = Prompt.of(TerminalCells.read(pty.emulator)) ?: return
        val place = prompt.place(column, row) ?: return
        moving = scope.launch {
            // Scrolled back, what was tapped is not what the program has there.
            val inPlace = listOf(prompt.top, prompt.bottom).all { line ->
                lineAt(
                    view, touch.origin + Offset(0f, line * cell.second), cell.first, cell.second,
                    columns = 20, TerminalColors.background.toArgb(),
                )
            }
            ensureActive()
            if (!inPlace) return@launch
            touched++
            pty.secrets?.userTyped()
            moveCursor(prompt, place, { if (pty.usable) TerminalCells.read(pty.emulator) else null }) { right ->
                if (pty.usable) pty.emulator.dispatchKey(0, if (right) VTermKey.RIGHT else VTermKey.LEFT)
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg0)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(bottom = with(density) { under.toDp() }),
    ) {
        // What the keyboard leaves over goes above the terminal, so that the terminal
        // follows the bars down and its last lines stay next to them.
        if (band > 0) {
            Box(Modifier.fillMaxWidth().height(with(density) { band.toDp() }).background(TerminalColors.background))
        }
        // A restart swaps the program, and size and colours are read once: each needs a new terminal.
        key(pty, Settings.terminalTextSize.value, Settings.terminalTheme.value) {
            TerminalTouch(
                state = touch,
                enabled = pty.usable,
                background = TerminalColors.background,
                canPaste = { clipboard.hasText() || clipboardFile() != null },
                onArrow = { press(it) },
                onPaste = { pasteClipboard() },
                // A tap is a click of the mouse for a program that asked for one: the options of a CLI's question.
                // Antigravity asks only when it is set to take the whole screen; else its cursor is walked there.
                onTap = { at ->
                    val size = pty.emulator.dimensions
                    val column = (at.x / cell.first).toInt().coerceIn(0, size.columns - 1) + 1
                    val row = (at.y / cell.second).toInt().coerceIn(0, size.rows - 1) + 1
                    if (!pty.click(column, row) && agent == Cli.GEMINI) cursorTo(column - 1, row - 1)
                },
                scrollsItself = { pty.scrollsItself },
                onScroll = { lines, at ->
                    val size = pty.emulator.dimensions
                    val column = (at.x / cell.first).toInt().coerceIn(0, size.columns - 1) + 1
                    val row = (at.y / cell.second).toInt().coerceIn(0, size.rows - 1) + 1
                    pty.scroll(lines, column, row)
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                // The keyboard types into an editor of ours, not the terminal's: see [TerminalKeys].
                Terminal(
                    terminalEmulator = pty.emulator,
                    modifier = Modifier.fillMaxSize(),
                    typeface = typeface,
                    initialFontSize = Settings.terminalTextSize.value.sp,
                    backgroundColor = TerminalColors.background,
                    foregroundColor = TerminalColors.foreground,
                    selectionBackgroundColor = c.accent.copy(alpha = 0.35f),
                    keyboardEnabled = false,
                    showSoftKeyboard = false,
                    onTerminalTap = {
                        if (!touch.replaying) {
                            lowered = false
                            kick++
                        }
                    },
                    // The keyboard closed by its own key or by Back leaves the bars at the bottom.
                    onImeVisibilityChanged = { visible ->
                        if (!visible && keyboardUp && typing && !panel && !sheet && !settling) lowered = true
                        keyboardUp = visible
                    },
                    onSelectionControllerAvailable = { touch.selection = it },
                    onHyperlinkClick = host.openUrl,
                    onPasteRequest = { paste(clipboard.getText()?.text ?: "") },
                )
                if (typing) {
                    TerminalKeys(
                        show = !panel && !lowered,
                        suggestions = Settings.terminalSuggestions.value,
                        paused = sheet,
                        kick = kick,
                        touched = touched,
                        onCodePoint = { point, modifier -> typePoint(point, modifier) },
                        onKey = { key, modifier -> press(key, modifier, fromKeyboard = true) },
                    )
                }
            }
        }
        Hairline()

        Column(Modifier.fillMaxWidth().background(c.bg1)) {
            pty.keyQuestion?.let { question -> KeyQuestionBar(question) { pty.trustKey(it) } }
            if (passwordBar) PasswordBar(onClose = { unasked = true }) { password() }
            // Back, the open terminals, a new one, and the keyboard or the panel.
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                BarButton(Icons.Back, stringResource(R.string.action_back)) { Nav.pop() }
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Sessions.list.filter { (it.running && it.isConnection == session.isConnection) || it.id == session.id }.forEach { other ->
                        if (other.id == session.id) {
                            val options = stringResource(R.string.session_options, other.title)
                            val end = stringResource(R.string.session_end)
                            Row(
                                Modifier.height(38.dp).clip(ControlShape).background(c.accentDim),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier
                                        .height(38.dp)
                                        .widthIn(max = 170.dp)
                                        .clickable(role = Role.Button) { menu = true }
                                        .padding(start = 12.dp, end = 4.dp)
                                        .semantics { contentDescription = options },
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    Text(
                                        other.title,
                                        color = c.accent,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Box(
                                    Modifier
                                        .size(38.dp)
                                        .clickable(role = Role.Button) { if (exit == null) confirmEnd = true else close() }
                                        .semantics { contentDescription = end },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Close, null, tint = c.accent, modifier = Modifier.size(16.dp))
                                }
                            }
                        } else {
                            Box(
                                Modifier
                                    .height(38.dp)
                                    .widthIn(max = 150.dp)
                                    .clip(ControlShape)
                                    .background(c.bg2)
                                    .clickable(role = Role.Button) { Nav.swap(other) }
                                    .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Text(
                                    other.title,
                                    color = c.text1,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                if (session.server != null && !session.serverCli && exit == null) {
                    BarButton(Icons.Elevate, stringResource(R.string.key_elevate)) { elevate() }
                }
                Box {
                    BarButton(Icons.Plus, stringResource(R.string.session_new)) { adding = !adding }
                    if (adding) {
                        // What the + offers follows the terminal it is on: a chat's accounts, or the servers.
                        BarMenu(onDismiss = { adding = false }) {
                            if (session.server == null && session.kind != SessionKind.Shell) {
                                val untitled = stringResource(R.string.chat_untitled)
                                val clis = ChatTarget.available().sortedBy { it != session.cli }
                                clis.forEach { cli ->
                                    Accounts.list.filter { it.cli == cli }.forEach { account ->
                                        BarMenuRow(Icons.User, cli.label + " · " + accountLabel(account)) {
                                            host.askForNotifications()
                                            val project = session.project ?: Projects.recent.first()
                                            show(Sessions.openChat(context, account, project, "", untitled))
                                        }
                                    }
                                }
                                if (clis.isEmpty()) {
                                    BarMenuRow(Icons.Chat, stringResource(R.string.chat_new)) {
                                        adding = false
                                        Nav.go(Nav.CHAT)
                                    }
                                }
                            } else {
                                BarMenuRow(Icons.Servers, stringResource(R.string.srv_connect)) {
                                    adding = false
                                    Nav.push(Route.Connect)
                                }
                                if (Settings.alphaShell.value) {
                                    BarMenuRow(Icons.Terminal, shellTitle) { show(Sessions.openShell(context, shellTitle)) }
                                }
                            }
                        }
                    }
                }
                if (typing) {
                    val away = panel || lowered
                    BarButton(
                        if (away) Icons.Keyboard else Icons.Grid,
                        stringResource(if (away) R.string.key_keyboard else R.string.key_more),
                    ) {
                        panel = !away
                        lowered = false
                    }
                }
            }

            if (exit != null) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(stringResource(R.string.session_exited, name), color = c.text0, fontSize = 15.sp)
                    if (pty.problem != null) SshProblem(session, Modifier.padding(top = 10.dp))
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

            if (typing && panel) {
                TerminalPanel(
                    TerminalInput(
                        ctrl = ctrl,
                        alt = alt,
                        toggleCtrl = { ctrl = !ctrl },
                        toggleAlt = { alt = !alt },
                        press = { code, modifier -> press(code, modifier) },
                        type = { type(it) },
                        control = { control(it) },
                        paste = { paste(it) },
                    ),
                    height = panelHeight,
                    tab = panelTab,
                    onTab = { panelTab = it },
                    onKeyboard = { panel = false },
                    onLower = {
                        panel = false
                        lowered = true
                    },
                )
            } else if (!passwordBar) {
                // What a phone keyboard lacks, in one row: the keys of the CLI in the terminal,
                // or those of a shell. What does not fit scrolls sideways.
                val pasteLabel = stringResource(R.string.key_paste)
                val snippetsLabel = stringResource(R.string.panel_snippets)
                fun tmux(key: Char) {
                    control('b')
                    type(key)
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    // Another CLI in the terminal starts its keys from the first one.
                    key(agent) {
                        Row(
                            Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (agent != null) {
                                AgentKeys.of(agent).forEach { rowKey ->
                                    when (rowKey) {
                                        is RowKey.Action -> {
                                            val name = stringResource(rowKey.name)
                                            FlatKey(name, "$name, ${rowKey.shortcut}") { act(rowKey) }
                                        }
                                        is RowKey.Symbol -> FlatKey(rowKey.char.toString()) { type(rowKey.char) }
                                        RowKey.Ctrl -> FlatKey("ctrl", active = ctrl) { ctrl = !ctrl }
                                        RowKey.Alt -> FlatKey("alt", active = alt) { alt = !alt }
                                        RowKey.Esc -> FlatKey("esc") { press(VTermKey.ESCAPE) }
                                        RowKey.Tab -> FlatKey("tab") { press(VTermKey.TAB) }
                                        RowKey.Paste -> FlatIcon(Icons.Paste, pasteLabel) { pasteClipboard() }
                                        RowKey.Attach -> if (session.takesFiles) {
                                            FlatIcon(Icons.Clip, stringResource(R.string.key_attach)) {
                                                picking = true
                                                picker.launch("*/*")
                                            }
                                        }
                                    }
                                }
                            } else {
                                FlatIcon(Icons.Braces, snippetsLabel) {
                                    panelTab = 1
                                    panel = true
                                    lowered = false
                                }
                                FlatIcon(Icons.Paste, pasteLabel) { pasteClipboard() }
                                // A file of the phone, an image above all, for a program to read.
                                if (session.takesFiles) {
                                    FlatIcon(Icons.Clip, stringResource(R.string.key_attach)) {
                                        picking = true
                                        picker.launch("*/*")
                                    }
                                }
                                FlatKey("ctrl", active = ctrl) { ctrl = !ctrl }
                                FlatKey("esc") { press(VTermKey.ESCAPE) }
                                FlatKey("-") { type('-') }
                                FlatKey("/") { type('/') }
                                FlatIcon(Icons.ArrowLeft, stringResource(R.string.key_left)) { press(VTermKey.LEFT) }
                                FlatIcon(Icons.ArrowUp, stringResource(R.string.key_up)) { press(VTermKey.UP) }
                                FlatIcon(Icons.ArrowDown, stringResource(R.string.key_down)) { press(VTermKey.DOWN) }
                                FlatIcon(Icons.ArrowRight, stringResource(R.string.key_right)) { press(VTermKey.RIGHT) }
                                FlatKey("ctrl+B, %") { tmux('%') }
                                FlatKey("ctrl+B, \"") { tmux('"') }
                                FlatKey("ctrl+B, O") { tmux('o') }
                                FlatKey("ctrl+B, X") { tmux('x') }
                                FlatKey("tab") { press(VTermKey.TAB) }
                                FlatKey("|") { type('|') }
                                FlatKey("~") { type('~') }
                            }
                        }
                    }
                    // Beside the keys of a CLI the arrows never scroll away: they pick the answers to its questions.
                    if (agent != null) {
                        Box(Modifier.width(1.dp).height(22.dp).background(c.border))
                        FlatIcon(Icons.ArrowLeft, stringResource(R.string.key_left)) { press(VTermKey.LEFT) }
                        FlatIcon(Icons.ArrowUp, stringResource(R.string.key_up)) { press(VTermKey.UP) }
                        FlatIcon(Icons.ArrowDown, stringResource(R.string.key_down)) { press(VTermKey.DOWN) }
                        FlatIcon(Icons.ArrowRight, stringResource(R.string.key_right)) { press(VTermKey.RIGHT) }
                    }
                    // The keyboard has an enter of its own. A server's shell keeps the row as it was.
                    if (typing && lowered && (agent != null || session.kind != SessionKind.Ssh)) {
                        EnterKey { press(VTermKey.ENTER) }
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
                                    pty.secrets?.userTyped()
                                    if (draft.isNotEmpty()) pty.emulator.pasteText(draft)
                                    nameFrom(draft)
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
            session.project?.let { project ->
                MenuRow(stringResource(R.string.files_title)) {
                    menu = false
                    Nav.push(Route.Files(project.id))
                }
                MenuRow(stringResource(R.string.changes_title)) {
                    menu = false
                    Nav.push(Route.Changes(project.id))
                }
            }
            if (exit == null) {
                MenuRow(stringResource(if (direct) R.string.session_box else R.string.session_direct)) {
                    menu = false
                    direct = !direct
                }
            }
            // For a prompt the app does not recognise, where the password bar does not show.
            if (exit == null && session.server != null && !session.serverCli) {
                MenuRow(stringResource(R.string.key_password)) {
                    menu = false
                    password()
                }
            }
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
            MenuRow(stringResource(R.string.session_end), danger = true) {
                menu = false
                if (exit == null) confirmEnd = true else close()
            }
        }
    }
    if (writing) {
        KeepPrivate()
        val kind = pty.secrets?.asking()
        val gateway = pty.secrets?.gatewayAsks() == true
        PasswordSheet(session.server?.name.orEmpty(), canSave = kind != null, onDismiss = { writing = false }) { text, save ->
            writing = false
            pty.secrets?.sendTyped(text)
            val server = Servers.byId(session.server?.id)?.let { if (gateway) Servers.book.gateway(it) else it }
            if (save && kind != null && server != null) Servers.saveSecret(context, server, kind, text)
        }
    }
    if (elevating) {
        ConfirmSheet(
            stringResource(R.string.prod_title, session.server?.name.orEmpty()),
            stringResource(R.string.prod_root),
            stringResource(R.string.key_elevate),
            onDismiss = { elevating = false },
        ) {
            elevating = false
            elevate(confirmed = true)
        }
    }
    if (forcing) {
        ConfirmSheet(
            stringResource(R.string.password_no_prompt_title),
            stringResource(R.string.password_no_prompt_body),
            stringResource(R.string.password_no_prompt_do),
            onDismiss = { forcing = false },
        ) {
            forcing = false
            password(force = true)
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

/** Asks for a server's password, to type it into its terminal and, if wanted, to save it. */
@Composable
private fun PasswordSheet(server: String, canSave: Boolean, onDismiss: () -> Unit, onSend: (String, Boolean) -> Unit) {
    var text by remember { mutableStateOf("") }
    var save by remember { mutableStateOf(false) }
    Sheet(stringResource(R.string.password_title, server), onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            TextInput(text, { text = it }, stringResource(R.string.srv_auth_password), Modifier.fillMaxWidth(), secret = true)
            if (canSave) {
                SettingRow(stringResource(R.string.password_save)) {
                    Toggle(save, stringResource(R.string.password_save)) { save = it }
                }
            } else {
                Helper(stringResource(R.string.password_no_enter), Modifier.padding(top = 8.dp))
            }
            PrimaryButton(
                stringResource(R.string.password_send), Modifier.fillMaxWidth().padding(top = 16.dp), enabled = text.isNotEmpty(),
            ) { onSend(text, save) }
        }
    }
}

/** A small menu that opens above a button of the terminals' bar, its right edge on the button's. */
@Composable
private fun BarMenu(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val c = LocalArgos.current
    val gap = with(LocalDensity.current) { 46.dp.roundToPx() }
    Popup(
        alignment = Alignment.BottomEnd,
        offset = IntOffset(0, -gap),
        onDismissRequest = onDismiss,
        // Not focusable: the keyboard under it stays up.
        properties = PopupProperties(focusable = false, dismissOnClickOutside = true),
    ) {
        Column(
            Modifier
                .widthIn(min = 200.dp, max = 300.dp)
                .width(IntrinsicSize.Max)
                .shadow(10.dp, RoundedCornerShape(16.dp))
                .clip(RoundedCornerShape(16.dp))
                .background(c.bg2)
                .padding(vertical = 6.dp),
        ) { content() }
    }
}

@Composable
private fun BarMenuRow(icon: ImageVector, text: String, onClick: () -> Unit) {
    val c = LocalArgos.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = c.text1, modifier = Modifier.size(18.dp))
        Text(
            text,
            color = c.text0,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 14.dp),
        )
    }
}

/** A square button of the terminals' bar. */
@Composable
private fun BarButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val c = LocalArgos.current
    Box(
        Modifier
            .size(38.dp)
            .clip(ControlShape)
            .background(c.bg2)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = c.accent, modifier = Modifier.size(18.dp))
    }
}

/**
 * Shows over the bar of the terminals while the server asks for a password, with the key
 * row gone. It is exactly as tall as that row: a change of the terminal's size makes the
 * program in it draw its whole screen again.
 */
@Composable
private fun PasswordBar(onClose: () -> Unit, onSend: () -> Unit) {
    val c = LocalArgos.current
    val close = stringResource(R.string.action_close)
    Row(
        Modifier.fillMaxWidth().height(40.dp).background(c.accentDim).padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Key, null, tint = c.accent, modifier = Modifier.size(18.dp))
        Text(
            stringResource(R.string.password_asked),
            color = c.text0,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
        )
        Box(
            Modifier
                .height(40.dp)
                .clip(ControlShape)
                .background(c.accent)
                .clickable(role = Role.Button, onClick = onSend)
                .padding(horizontal = 18.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(R.string.password_send), color = c.onAccent, fontSize = 14.sp, maxLines = 1)
        }
        FlatIcon(Icons.Close, close, onClose)
    }
}

/** An action of the row above the keyboard, drawn as an icon. */
@Composable
private fun FlatIcon(icon: ImageVector, label: String, onClick: () -> Unit) {
    val c = LocalArgos.current
    Box(
        Modifier
            .size(40.dp)
            .clip(ControlShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = c.accent, modifier = Modifier.size(18.dp))
    }
}

/** The enter of the row, there while the keyboard is away. */
@Composable
private fun EnterKey(onClick: () -> Unit) {
    val c = LocalArgos.current
    val label = stringResource(R.string.key_enter)
    Box(
        Modifier
            .padding(horizontal = 4.dp)
            .size(width = 46.dp, height = 40.dp)
            .clip(ControlShape)
            .background(c.accent)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Enter, null, tint = c.onAccent, modifier = Modifier.size(20.dp))
    }
}

/** A key of the row above the keyboard: plain text, no box, as wide as its name. */
@Composable
private fun FlatKey(text: String, label: String = text, active: Boolean = false, onClick: () -> Unit) {
    val c = LocalArgos.current
    Box(
        Modifier
            .height(40.dp)
            .widthIn(min = 38.dp)
            .clip(ControlShape)
            .background(if (active) c.accentDim else c.bg1)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = c.accent, fontSize = 14.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
    }
}
