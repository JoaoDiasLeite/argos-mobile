package dev.argos.spike

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * A text file, wherever it is: on the phone, on a server. Both of its calls are
 * made on the main thread, do their work off it, and answer there.
 */
interface TextSource {
    /** One of its own for each file: what was written and not saved is found again by it. */
    val id: String
    val name: String

    /** Where it is, when that has to be said. */
    val chip: String?

    fun load(then: (Loaded) -> Unit)

    /** Writes [bytes] over the file, unless it no longer is as when it had the stamp [seen]; null writes anyway. */
    fun save(bytes: ByteArray, seen: String?, then: (Saved) -> Unit)

    sealed interface Loaded {
        /** [stamp] is any text that is another one once the file has changed. */
        class Found(val bytes: ByteArray, val stamp: String) : Loaded
        class Failed(val reason: String? = null) : Loaded
    }

    sealed interface Saved {
        class Done(val stamp: String) : Saved

        /** Something else wrote to it since; nothing was written now. */
        data object Changed : Saved
        class Failed(val reason: String? = null) : Saved
    }
}

/** A text file on screen: as it was found, and what is being written over it. */
class TextEdit(var source: TextSource) {
    var loading by mutableStateOf(false)
        private set

    /** What there is to read. It is there without [file] when it is not in UTF-8. */
    var text by mutableStateOf<String?>(null)
        private set
    var file by mutableStateOf<PlainText?>(null)
        private set
    private var stamp: String? = null

    /** What is being written; null while the file is only read. */
    var writing by mutableStateOf<TextFieldState?>(null)
        private set
    var saving by mutableStateOf(false)
        private set

    /** Why it was not opened or saved, "" when nobody said. */
    var problem by mutableStateOf<String?>(null)
        private set

    /** The file is no longer the one that was opened, and saving has to be asked for again. */
    var changed by mutableStateOf(false)

    val unsaved: Boolean
        get() {
            val now = writing ?: return false
            return !now.text.contentEquals(file?.text)
        }

    fun load(then: () -> Unit = {}) {
        if (loading) return
        loading = true
        source.load { end ->
            loading = false
            when (end) {
                is TextSource.Loaded.Failed -> {
                    problem = end.reason.orEmpty()
                    text = null
                    file = null
                }
                is TextSource.Loaded.Found -> {
                    problem = null
                    stamp = end.stamp
                    file = PlainText.read(end.bytes)
                    text = file?.text ?: end.bytes.takeUnless(PlainText::isBinary)?.toString(Charsets.UTF_8)?.replace("\r\n", "\n")
                    then()
                }
            }
        }
    }

    /** Begins at the line [line], from the file as it is now: it may have been open for long. */
    fun edit(line: Int) = load {
        val now = file
        if (now != null && now.editable && writing == null) {
            writing = TextFieldState(now.text, TextRange(PlainText.lineStart(now.text, line)))
            open[source.id] = this
        }
    }

    fun save(anyway: Boolean = false, then: () -> Unit = {}) {
        val was = file ?: return
        val now = writing?.text?.toString() ?: return
        if (saving) return
        saving = true
        problem = null
        changed = false
        source.save(was.bytes(now), if (anyway) null else stamp) { end ->
            saving = false
            when (end) {
                is TextSource.Saved.Done -> {
                    stamp = end.stamp
                    file = was.with(now)
                    text = now
                    // More may have been written while it was being saved.
                    if (!unsaved) then()
                }
                TextSource.Saved.Changed -> changed = true
                is TextSource.Saved.Failed -> problem = end.reason.orEmpty()
            }
        }
    }

    /** Back to reading; what was not saved is gone. */
    fun close() {
        val lost = unsaved
        writing = null
        problem = null
        open.remove(source.id)
        // It was not saved perhaps because the file is another by now.
        if (lost) load()
    }

    companion object {
        /** The ones being written. They outlive the screen: a tap on another tab, or the app's lock, loses nothing. */
        private val open = mutableMapOf<String, TextEdit>()

        fun of(source: TextSource): TextEdit = open[source.id]?.also { it.source = source } ?: TextEdit(source)
    }
}

/** The colours of the code in the file, on the app's own ground. */
private class FileColours(private val language: String, colours: ArgosColors) {
    private val styles = CodeColours.Kind.entries.associateWith {
        SpanStyle(color = ArgosColors.readable(colourOf(it), colours.text0, listOf(colours.bg0)))
    }

    fun each(text: String, put: (SpanStyle, Int, Int) -> Unit) =
        CodeColours.marks(text, language, CodeColours.FILE_LIMIT).forEach { put(styles.getValue(it.kind), it.from, it.to) }
}

/** The whole screen of a text file: to read it, and with the pencil to write in it. */
@Composable
fun TextScreen(source: TextSource, onShare: (() -> Unit)? = null) {
    val c = LocalArgos.current
    val host = LocalHost.current
    val edit = remember(source.id) { TextEdit.of(source) }
    val colours = remember(source.name, c) { FileColours(CodeColours.language(source.name), c) }
    LaunchedEffect(edit) { if (edit.writing == null) edit.load() }

    val field = edit.writing
    if (field != null) {
        Column { Writing(edit, field, colours) }
        return
    }

    val text = edit.text
    val list = rememberLazyListState()
    TopBar(source.name, onBack = { Nav.pop() }, chip = source.chip) {
        if (edit.file?.editable == true) {
            IconBtn(Icons.Edit, stringResource(R.string.action_edit), enabled = !edit.loading) { edit.edit(list.firstVisibleItemIndex) }
        }
        if (text != null) IconBtn(Icons.Copy, stringResource(R.string.action_copy)) { host.copy(text) }
        if (onShare != null) IconBtn(Icons.Send, stringResource(R.string.files_share), onClick = onShare)
    }
    if (text == null) {
        val why = edit.problem.orEmpty()
        EmptyState(if (edit.loading) stringResource(R.string.text_loading) else why.ifEmpty { stringResource(R.string.files_gone) })
        return
    }
    if (edit.file?.editable != true) {
        Helper(stringResource(R.string.text_read_only), Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
        Hairline()
    }
    val lines = remember(text) { text.trimEnd('\n').split('\n') }
    val starts = remember(lines) { lines.runningFold(0) { at, line -> at + line.length + 1 } }
    val coloured = remember(text, colours) {
        buildAnnotatedString {
            append(text)
            colours.each(text) { style, from, to -> addStyle(style, from, to) }
        }
    }
    TextLines(lines, diff = false, state = list) { coloured.subSequence(starts[it], starts[it] + lines[it].length) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ColumnScope.Writing(edit: TextEdit, field: TextFieldState, colours: FileColours) {
    val c = LocalArgos.current
    val name = edit.source.name
    val unsaved by remember(edit) { derivedStateOf { edit.unsaved } }
    var leaving by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val laidOut = remember { arrayOfNulls<() -> TextLayoutResult?>(1) }

    fun leave() {
        if (edit.unsaved) leaving = true else edit.close()
    }

    /** Selects a piece of the text and brings it into view, which the field does by itself only while it is the one typed in. */
    fun show(range: TextRange) {
        field.edit { selection = range }
        val layout = laidOut[0]?.invoke() ?: return
        val top = layout.getLineTop(layout.getLineForOffset(range.min.coerceAtMost(layout.layoutInput.text.length)))
        scope.launch { scroll.scrollTo((top - scroll.viewportSize / 3f).toInt().coerceAtLeast(0)) }
    }

    BackHandler { if (finding) finding = false else leave() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    TopBar(name, onBack = ::leave, chip = if (unsaved) stringResource(R.string.text_unsaved) else edit.source.chip) {
        PrimaryButton(stringResource(R.string.action_save), compact = true, enabled = unsaved && !edit.saving) { edit.save() }
    }
    edit.problem?.let {
        Block(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), BlockKind.Error) {
            Text(
                if (it.isEmpty()) stringResource(R.string.text_save_failed) else stringResource(R.string.text_save_failed_why, it),
                color = c.text0, fontSize = 14.sp, lineHeight = 20.sp,
            )
        }
    }
    if (finding) {
        FindBar(field, ::show) {
            finding = false
            focus.requestFocus()
        }
    }

    val said = stringResource(R.string.text_field, name)
    BasicTextField(
        field,
        Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp).focusRequester(focus).semantics { contentDescription = said },
        // A new line begins under the one before it.
        inputTransformation = remember {
            InputTransformation {
                if (changes.changeCount != 1 || !selection.collapsed) return@InputTransformation
                val put = changes.getRange(0)
                if (put.length != 1 || changes.getOriginalRange(0).length != 0 || charAt(put.min) != '\n') return@InputTransformation
                val blanks = PlainText.indent(asCharSequence(), put.min)
                if (blanks.isEmpty()) return@InputTransformation
                replace(put.max, put.max, blanks)
                selection = TextRange(put.max + blanks.length)
            }
        },
        textStyle = TextStyle(color = c.text0, fontSize = 13.sp, lineHeight = 19.sp, fontFamily = FontFamily.Monospace),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
        onTextLayout = { laidOut[0] = it },
        cursorBrush = SolidColor(c.accent),
        outputTransformation = remember(colours) {
            OutputTransformation { colours.each(asCharSequence().toString()) { style, from, to -> addStyle(style, from, to) } }
        },
        scrollState = scroll,
    )

    Hairline()
    Row(Modifier.fillMaxWidth().background(c.bg1).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Icons.Undo, stringResource(R.string.text_undo), enabled = field.undoState.canUndo) { field.undoState.undo() }
        IconBtn(Icons.Redo, stringResource(R.string.text_redo), enabled = field.undoState.canRedo) { field.undoState.redo() }
        IconBtn(Icons.Tab, stringResource(R.string.text_tab)) {
            val step = PlainText.step(field.text.toString())
            field.edit {
                val at = selection.min
                replace(at, selection.max, step)
                selection = TextRange(at + step.length)
            }
        }
        IconBtn(Icons.Search, stringResource(R.string.text_find)) { finding = true }
        Position(field, Modifier.weight(1f).padding(start = 8.dp, end = 10.dp))
    }

    if (leaving) {
        Sheet(stringResource(R.string.text_leave_title), onDismiss = { leaving = false }) {
            Text(
                stringResource(R.string.text_leave_body, name),
                color = c.text1, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(horizontal = 16.dp),
            )
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GhostButton(stringResource(R.string.text_discard), Modifier.weight(1f), danger = true) {
                    leaving = false
                    edit.close()
                }
                PrimaryButton(stringResource(R.string.action_save), Modifier.weight(1f), compact = true) {
                    leaving = false
                    edit.save { edit.close() }
                }
            }
        }
    }
    if (edit.changed) {
        ConfirmSheet(
            stringResource(R.string.text_changed_title), stringResource(R.string.text_changed_body, name),
            stringResource(R.string.text_overwrite), onDismiss = { edit.changed = false },
        ) { edit.save(anyway = true) }
    }
}

/** Where the cursor is, as an error of a program says it. */
@Composable
private fun Position(field: TextFieldState, modifier: Modifier) {
    val place by remember(field) {
        derivedStateOf {
            val text = field.text
            val at = field.selection.end.coerceAtMost(text.length)
            var line = 1
            var start = 0
            for (i in 0 until at) {
                if (text[i] == '\n') {
                    line++
                    start = i + 1
                }
            }
            line to at - start + 1
        }
    }
    Text(
        stringResource(R.string.text_position, place.first, place.second),
        color = LocalArgos.current.text2, fontSize = 12.5.sp, maxLines = 1,
        textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = modifier,
    )
}

@Composable
private fun FindBar(field: TextFieldState, show: (TextRange) -> Unit, onClose: () -> Unit) {
    val c = LocalArgos.current
    var wanted by remember { mutableStateOf("") }
    val text = field.text.toString()
    val found = remember(text, wanted) { PlainText.find(text, wanted) }
    val at = found.indexOf(field.selection.min).takeIf { field.selection.length == wanted.length } ?: -1
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    fun go(to: Int?) {
        if (to != null) show(TextRange(to, to + wanted.length))
    }
    LaunchedEffect(wanted) { go(found.firstOrNull { it >= field.selection.min } ?: found.firstOrNull()) }

    Row(Modifier.fillMaxWidth().background(c.bg1).padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        TextInput(wanted, { wanted = it }, stringResource(R.string.text_find), Modifier.weight(1f).focusRequester(focus), mono = true, leading = Icons.Search)
        if (wanted.isNotEmpty()) {
            Text(
                if (found.isEmpty()) stringResource(R.string.text_find_none) else stringResource(R.string.text_find_count, at + 1, found.size),
                color = c.text2, fontSize = 12.5.sp, maxLines = 1, modifier = Modifier.padding(start = 8.dp),
            )
        }
        val from = field.selection.min
        IconBtn(Icons.ArrowUp, stringResource(R.string.text_find_previous), enabled = found.isNotEmpty()) {
            go(found.lastOrNull { it < from } ?: found.lastOrNull())
        }
        IconBtn(Icons.ArrowDown, stringResource(R.string.text_find_next), enabled = found.isNotEmpty()) {
            go(found.firstOrNull { it > from } ?: found.firstOrNull())
        }
        IconBtn(Icons.Close, stringResource(R.string.text_find_close), onClick = onClose)
    }
    Hairline()
}
