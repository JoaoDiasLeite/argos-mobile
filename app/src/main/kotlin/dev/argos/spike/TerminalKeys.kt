package dev.argos.spike

import android.content.Context
import android.text.InputType
import android.text.Selection
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import org.connectbot.terminal.VTermKey

/**
 * The view the phone keyboard types into. The terminal has an editor of its
 * own, but it asks the keyboard for no particular layout; this one asks for
 * the layout of a visible password, which keyboards draw with a row of numbers
 * and without suggestions, or for plain text with suggestions, as Settings say,
 * and hands on what is typed one character at a time.
 */
class TerminalKeysView(context: Context) : View(context) {
    /** A typed character, as a code point, with the modifiers of a real keyboard. */
    var onCodePoint: (Int, Int) -> Unit = { _, _ -> }

    /** A key that is not a character. */
    var onKey: (Int, Int) -> Unit = { _, _ -> }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun onCheckIsTextEditor(): Boolean = true

    /**
     * False asks for the layout of a visible password: a row of numbers, no
     * suggestions. True asks for plain text: the keyboard's suggestions, and no
     * row of numbers on most keyboards. The caller restarts the input after a change.
     */
    var suggestions = false

    /** What the keyboard was last told; null before the first input. */
    var told: Boolean? = null
        private set

    // The word the keyboard is still composing, as already written to the terminal.
    private var composing = ""

    /** Puts [to] where [from] is in the terminal: backspaces over what differs, then the new end. */
    private fun rewrite(from: String, to: String) {
        var same = 0
        while (same < from.length && same < to.length && from[same] == to[same]) same++
        // Never split a pair of surrogates.
        if (same > 0 && Character.isHighSurrogate(from[same - 1])) same--
        repeat(from.codePointCount(same, from.length)) { onKey(VTermKey.BACKSPACE, 0) }
        send(to.substring(same))
    }

    private fun rewrite(next: String) = rewrite(composing, next)

    /**
     * The editor for suggestions. Keyboards such as SwiftKey only suggest in a
     * field whose text they can read back, so this one keeps the line being
     * written as real text, lets the keyboard edit it as it would any field,
     * and after each edit makes the terminal match with backspaces and typing.
     */
    private inner class Mirror : BaseInputConnection(this@TerminalKeysView, true) {
        /** What of the text is in the terminal. */
        var shown = ""

        fun sync() {
            val text = editable ?: return
            val now = text.toString()
            rewrite(shown, now)
            shown = now
            if (now.length > 300 || now.contains('\n')) {
                forget()
                return
            }
            val end = now.length
            Selection.setSelection(text, end)
            context.getSystemService(InputMethodManager::class.java)
                ?.updateSelection(this@TerminalKeysView, end, end, getComposingSpanStart(text), getComposingSpanEnd(text))
        }

        /** One character less, for a backspace that came as a key. */
        fun dropLast(): Boolean {
            val text = editable ?: return false
            if (text.isEmpty()) return false
            text.delete(text.length - Character.charCount(Character.codePointBefore(text, text.length)), text.length)
            sync()
            return true
        }

        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean =
            super.commitText(text, newCursorPosition).also { sync() }

        override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean =
            super.setComposingText(text, newCursorPosition).also { sync() }

        override fun setComposingRegion(start: Int, end: Int): Boolean = super.setComposingRegion(start, end).also { sync() }

        override fun finishComposingText(): Boolean = super.finishComposingText().also { sync() }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            val had = editable?.length ?: 0
            super.deleteSurroundingText(beforeLength, afterLength)
            sync()
            // What it asks to delete beyond the text kept here is in the terminal all the same.
            repeat((beforeLength - had).coerceAtLeast(0)) { onKey(VTermKey.BACKSPACE, 0) }
            return true
        }

        override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean =
            deleteSurroundingText(beforeLength, afterLength)

        override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText {
            val now = editable?.toString().orEmpty()
            return ExtractedText().apply {
                text = now
                selectionStart = now.length
                selectionEnd = now.length
            }
        }
    }

    private var mirror: Mirror? = null

    /**
     * Drops the line kept for the keyboard and starts its input again: the line
     * was sent, or a key outside the keyboard changed it in the terminal.
     */
    fun forget() {
        val kept = mirror ?: return
        if (kept.editable.isNullOrEmpty() && kept.shown.isEmpty()) return
        kept.editable?.clear()
        kept.shown = ""
        context.getSystemService(InputMethodManager::class.java)?.restartInput(this)
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        told = suggestions
        outAttrs.inputType = if (suggestions) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        } else {
            InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_FLAG_NO_ENTER_ACTION or
            EditorInfo.IME_ACTION_NONE
        composing = ""
        outAttrs.initialSelStart = 0
        outAttrs.initialSelEnd = 0
        if (suggestions) return Mirror().also { mirror = it }
        mirror = null
        // Nothing is kept here: what the keyboard writes goes to the terminal at once,
        // a word still being composed included, and is corrected there with backspaces.
        return object : BaseInputConnection(this, false) {
            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                val next = text?.toString().orEmpty()
                rewrite(next)
                composing = next
                return true
            }

            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                rewrite(text?.toString().orEmpty())
                composing = ""
                return true
            }

            override fun finishComposingText(): Boolean {
                composing = ""
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                composing = ""
                repeat(beforeLength) { onKey(VTermKey.BACKSPACE, 0) }
                repeat(afterLength) { onKey(VTermKey.DEL, 0) }
                return true
            }

            override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean =
                deleteSurroundingText(beforeLength, afterLength)
        }
    }

    private fun send(text: String) {
        var i = 0
        while (i < text.length) {
            val point = text.codePointAt(i)
            i += Character.charCount(point)
            when (point) {
                '\n'.code, '\r'.code -> onKey(VTermKey.ENTER, 0)
                '\t'.code -> onKey(VTermKey.TAB, 0)
                else -> onCodePoint(point, 0)
            }
        }
    }

    /** Keys the keyboard sends as keys (backspace, enter), and a real keyboard's. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val held = (if (event.isCtrlPressed) MODIFIER_CTRL else 0) or (if (event.isAltPressed) MODIFIER_ALT else 0)
        val key = when (keyCode) {
            KeyEvent.KEYCODE_DEL -> VTermKey.BACKSPACE
            KeyEvent.KEYCODE_FORWARD_DEL -> VTermKey.DEL
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> VTermKey.ENTER
            KeyEvent.KEYCODE_TAB -> VTermKey.TAB
            KeyEvent.KEYCODE_ESCAPE -> VTermKey.ESCAPE
            KeyEvent.KEYCODE_DPAD_UP -> VTermKey.UP
            KeyEvent.KEYCODE_DPAD_DOWN -> VTermKey.DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> VTermKey.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> VTermKey.RIGHT
            KeyEvent.KEYCODE_MOVE_HOME -> VTermKey.HOME
            KeyEvent.KEYCODE_MOVE_END -> VTermKey.END
            KeyEvent.KEYCODE_PAGE_UP -> VTermKey.PAGEUP
            KeyEvent.KEYCODE_PAGE_DOWN -> VTermKey.PAGEDOWN
            KeyEvent.KEYCODE_INSERT -> VTermKey.INS
            else -> VTermKey.NONE
        }
        if (key != VTermKey.NONE) {
            // With a line kept for the keyboard, a backspace edits it and an enter ends it.
            if (key == VTermKey.BACKSPACE && held == 0 && mirror?.dropLast() == true) return true
            onKey(key, held or if (event.isShiftPressed) MODIFIER_SHIFT else 0)
            if (key != VTermKey.BACKSPACE) forget()
            return true
        }
        if (event.isSystem) return super.onKeyDown(keyCode, event)
        val point = event.getUnicodeChar(event.metaState and (KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK).inv())
        if (point == 0 || point and KeyCharacterMap.COMBINING_ACCENT != 0) return super.onKeyDown(keyCode, event)
        onCodePoint(point, held)
        return true
    }
}

/**
 * Puts the keyboard's editor on screen, out of sight, and raises or lowers the
 * keyboard with [show]. While [paused], another editor has the keyboard and it
 * is left alone. A change of [kick] asks for the keyboard again.
 */
@Composable
fun TerminalKeys(
    show: Boolean,
    suggestions: Boolean,
    paused: Boolean,
    kick: Int,
    /** Changes when a key outside the keyboard wrote to the terminal. */
    touched: Int,
    onCodePoint: (Int, Int) -> Unit,
    onKey: (Int, Int) -> Unit,
) {
    val currentCodePoint by rememberUpdatedState(onCodePoint)
    val currentKey by rememberUpdatedState(onKey)
    var view by remember { mutableStateOf<TerminalKeysView?>(null) }
    AndroidView(
        factory = { context ->
            TerminalKeysView(context).apply {
                this.onCodePoint = { point, modifiers -> currentCodePoint(point, modifiers) }
                this.onKey = { key, modifiers -> currentKey(key, modifiers) }
                view = this
            }
        },
        update = { it.suggestions = suggestions },
        modifier = Modifier.size(1.dp),
    )
    LaunchedEffect(view, show, paused, kick) {
        val editor = view ?: return@LaunchedEffect
        if (paused) return@LaunchedEffect
        val keyboard = editor.context.getSystemService(InputMethodManager::class.java) ?: return@LaunchedEffect
        if (!show) {
            keyboard.hideSoftInputFromWindow(editor.windowToken, 0)
            return@LaunchedEffect
        }
        // The window may not have focus yet when the screen opens.
        repeat(5) {
            editor.requestFocus()
            // A layout chosen while the keyboard was away has not reached it yet.
            if (editor.hasFocus() && editor.told != editor.suggestions) keyboard.restartInput(editor)
            if (editor.hasFocus() && editor.hasWindowFocus() && keyboard.showSoftInput(editor, 0)) return@LaunchedEffect
            delay(120)
        }
    }
    // The keyboard only reads what layout is asked for when the input starts.
    LaunchedEffect(view, suggestions) {
        val editor = view ?: return@LaunchedEffect
        editor.suggestions = suggestions
        if (editor.told == null || editor.told == suggestions) return@LaunchedEffect
        editor.context.getSystemService(InputMethodManager::class.java)?.restartInput(editor)
    }
    LaunchedEffect(touched) { view?.forget() }
    DisposableEffect(view) {
        val editor = view
        onDispose {
            editor?.context?.getSystemService(InputMethodManager::class.java)
                ?.hideSoftInputFromWindow(editor.windowToken, 0)
        }
    }
}
