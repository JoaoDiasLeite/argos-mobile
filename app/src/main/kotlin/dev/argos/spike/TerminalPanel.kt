package dev.argos.spike

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.connectbot.terminal.VTermKey

internal const val MODIFIER_SHIFT = 1
internal const val MODIFIER_ALT = 2
internal const val MODIFIER_CTRL = 4

/** What the panel does to the terminal it sits under. */
class TerminalInput(
    val ctrl: Boolean,
    val alt: Boolean,
    val toggleCtrl: () -> Unit,
    val toggleAlt: () -> Unit,
    /** A key that is not a character, with extra modifiers. */
    val press: (code: Int, modifier: Int) -> Unit,
    val type: (Char) -> Unit,
    /** Control and a letter, whatever the ctrl key of the row says. */
    val control: (Char) -> Unit,
    val paste: (String) -> Unit,
)

/**
 * What takes the keyboard's place: the keys a phone keyboard lacks, the saved
 * commands, and how the terminal looks. A strip at the bottom picks between
 * them and gives the keyboard back.
 */
@Composable
fun TerminalPanel(
    input: TerminalInput,
    /** The keyboard's own height, so that trading one for the other moves nothing. */
    height: Dp,
    tab: Int,
    onTab: (Int) -> Unit,
    onKeyboard: () -> Unit,
    onLower: () -> Unit,
) {
    val c = LocalArgos.current
    Column(Modifier.fillMaxWidth().height(height)) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when (tab) {
                0 -> KeysTab(input)
                1 -> SnippetsTab(input)
                else -> LookTab()
            }
        }
        Hairline()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PanelTab(Icons.Grid, stringResource(R.string.panel_keys), tab == 0) { onTab(0) }
            PanelTab(Icons.Braces, stringResource(R.string.panel_snippets), tab == 1) { onTab(1) }
            PanelTab(Icons.Sliders, stringResource(R.string.panel_look), tab == 2) { onTab(2) }
            Box(Modifier.width(1.dp).height(20.dp).background(c.border))
            PanelTab(Icons.Keyboard, stringResource(R.string.key_keyboard), false, onClick = onKeyboard)
            PanelTab(Icons.KeyboardHide, stringResource(R.string.key_lower), false, onClick = onLower)
        }
    }
}

@Composable
private fun RowScope.PanelTab(icon: ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
    val c = LocalArgos.current
    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(width = 48.dp, height = 40.dp)
                .clip(ControlShape)
                .background(if (active) c.accentDim else c.bg1)
                .selectable(selected = active, role = Role.Tab, onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = if (active) c.accent else c.text1, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun KeysTab(input: TerminalInput) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        fun tmux(key: Char) {
            input.control('b')
            input.type(key)
        }
        KeyRow {
            PanelKey("ctrl", active = input.ctrl, onClick = input.toggleCtrl)
            PanelKey("esc") { input.press(VTermKey.ESCAPE, 0) }
            PanelKey("-") { input.type('-') }
            PanelKey("/") { input.type('/') }
            PanelKey("←", stringResource(R.string.key_left), icon = Icons.ArrowLeft) { input.press(VTermKey.LEFT, 0) }
            PanelKey("↑", stringResource(R.string.key_up), icon = Icons.ArrowUp) { input.press(VTermKey.UP, 0) }
            PanelKey("↓", stringResource(R.string.key_down), icon = Icons.ArrowDown) { input.press(VTermKey.DOWN, 0) }
            PanelKey("→", stringResource(R.string.key_right), icon = Icons.ArrowRight) { input.press(VTermKey.RIGHT, 0) }
        }
        // The window keys of tmux: its prefix, then the key.
        KeyRow { "%\"ox".forEach { key -> PanelKey("ctrl+B, ${key.uppercase()}", span = 2) { tmux(key) } } }
        KeyRow {
            PanelKey("alt", active = input.alt, onClick = input.toggleAlt)
            PanelKey("tab") { input.press(VTermKey.TAB, 0) }
            PanelKey("ins") { input.press(VTermKey.INS, 0) }
            PanelKey("del") { input.press(VTermKey.DEL, 0) }
            PanelKey("home") { input.press(VTermKey.HOME, 0) }
            PanelKey("pgUp") { input.press(VTermKey.PAGEUP, 0) }
            PanelKey("pgDn") { input.press(VTermKey.PAGEDOWN, 0) }
            PanelKey("end") { input.press(VTermKey.END, 0) }
        }
        KeyRow {
            PanelKey("shift+tab", span = 2) { input.press(VTermKey.TAB, MODIFIER_SHIFT) }
            PanelKey("enter", span = 2) { input.press(VTermKey.ENTER, 0) }
            "|\\?_".forEach { symbol -> PanelKey(symbol.toString()) { input.type(symbol) } }
        }
        listOf("&:;!~@\$*", "^%=`<>()", "{}[]\"'#+").forEach { row ->
            KeyRow { row.forEach { symbol -> PanelKey(symbol.toString()) { input.type(symbol) } } }
        }
        listOf("cdzl", "raew").forEach { row ->
            KeyRow { row.forEach { letter -> PanelKey("ctrl+" + letter.uppercase(), span = 2) { input.control(letter) } } }
        }
        KeyRow { "cnd[".forEach { key -> PanelKey("ctrl+B, ${key.uppercase()}", span = 2) { tmux(key) } } }
        KeyRow { (1..6).forEach { n -> PanelKey("F$n") { input.press(VTermKey.FUNCTION_0 + n, 0) } } }
        KeyRow { (7..12).forEach { n -> PanelKey("F$n") { input.press(VTermKey.FUNCTION_0 + n, 0) } } }
    }
}

@Composable
private fun SnippetsTab(input: TerminalInput) {
    val c = LocalArgos.current
    val context = LocalContext.current
    remember { Snippets.load(context) }
    var editing by remember { mutableStateOf<Snippet?>(null) }
    var adding by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp)) {
        if (Snippets.list.isEmpty()) {
            Text(
                stringResource(R.string.snip_none),
                color = c.text1,
                fontSize = 14.sp,
                modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 20.dp),
            )
            Helper(stringResource(R.string.snip_hint), Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 14.dp))
        }
        GhostButton(stringResource(R.string.snip_new), Modifier.fillMaxWidth(), icon = Icons.Plus) { adding = true }
        Snippets.list.forEach { snippet ->
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(ControlShape)
                        .background(c.bg2)
                        .clickable(role = Role.Button) { input.paste(snippet.text) }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        snippet.text,
                        color = c.text0,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconBtn(Icons.More, stringResource(R.string.action_edit), Modifier.size(40.dp)) { editing = snippet }
            }
        }
    }

    val shown = editing
    if (adding || shown != null) {
        var text by remember(shown) { mutableStateOf(shown?.text ?: "") }
        val done = {
            adding = false
            editing = null
        }
        Sheet(stringResource(if (shown == null) R.string.snip_new else R.string.snip_edit), onDismiss = done) {
            TextInput(
                text, { text = it }, stringResource(R.string.snip_placeholder),
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                singleLine = false, mono = true, capitalize = false,
            )
            PrimaryButton(
                stringResource(R.string.action_save),
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp),
                enabled = text.isNotBlank(),
            ) {
                Snippets.save(context, shown?.id, text)
                done()
            }
            if (shown != null) {
                GhostButton(
                    stringResource(R.string.action_remove),
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
                    danger = true,
                ) {
                    Snippets.remove(context, shown.id)
                    done()
                }
            }
        }
    }
}

@Composable
private fun LookTab() {
    val c = LocalArgos.current
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.session_text_size), color = c.text1, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Stepper(Settings.terminalTextSize.value, 8..18, stringResource(R.string.session_text_size)) {
                Settings.terminalTextSize.value = it
            }
        }
        Text(stringResource(R.string.term_keyboard), color = c.text1, fontSize = 13.sp)
        Segmented(
            listOf(stringResource(R.string.term_keyboard_numbers), stringResource(R.string.term_keyboard_words)),
            if (Settings.terminalSuggestions.value) 1 else 0,
            Modifier.fillMaxWidth(),
        ) { Settings.terminalSuggestions.value = it == 1 }
        Text(stringResource(R.string.term_theme), color = c.text1, fontSize = 13.sp)
        TerminalThemes.all.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { theme ->
                    val picked = theme.id == Settings.terminalTheme.value
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(ControlShape)
                            .border(1.dp, if (picked) c.accent else c.border, ControlShape)
                            .selectable(selected = picked, role = Role.RadioButton) {
                                Settings.terminalTheme.value = theme.id
                                Sessions.recolour()
                            }
                            .padding(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .background(theme.background, RoundedCornerShape(5.dp))
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(Modifier.fillMaxWidth(0.9f).height(5.dp).background(theme.foreground, RoundedCornerShape(3.dp)))
                            Box(Modifier.fillMaxWidth(0.55f).height(5.dp).background(theme.accent, RoundedCornerShape(3.dp)))
                            Box(Modifier.fillMaxWidth(0.7f).height(5.dp).background(theme.foreground, RoundedCornerShape(3.dp)))
                        }
                        Text(
                            theme.name,
                            color = if (picked) c.accentText else c.text1,
                            fontSize = 12.sp,
                            maxLines = 1,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun RowScope.PanelKey(
    text: String,
    label: String = text,
    active: Boolean = false,
    span: Int = 1,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    val c = LocalArgos.current
    Box(
        Modifier
            .weight(span.toFloat())
            .height(38.dp)
            .clip(ControlShape)
            .background(if (active) c.accentDim else c.bg2)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = c.text0, modifier = Modifier.size(16.dp))
            return@Box
        }
        Text(
            text,
            color = if (active) c.accentText else c.text0,
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
        )
    }
}

@Composable
private fun KeyRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), content = content)
}
