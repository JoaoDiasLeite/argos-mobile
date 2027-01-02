package dev.argos.spike

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.connectbot.terminal.SelectionController
import org.connectbot.terminal.SelectionMode
import org.connectbot.terminal.VTermKey

/** What the terminal hands to the touch layer around it. */
class TerminalTouchState {
    var selection: SelectionController? by mutableStateOf(null)

    /** True while taps are replayed to select a word: those are not the user's. */
    var replaying = false
        internal set

    /** Where the terminal is, in the root. */
    var origin by mutableStateOf(Offset.Zero)
        internal set
}

/** The menu of a long press on an empty place; [select] only when the place could not be read. */
private class TouchMenu(val at: Offset, val select: Boolean)

/** A shape with nothing in it: what is drawn with it neither shows nor takes a touch. */
private object NoShape : CornerBasedShape(CornerSize(0), CornerSize(0), CornerSize(0), CornerSize(0)) {
    override fun copy(topStart: CornerSize, topEnd: CornerSize, bottomEnd: CornerSize, bottomStart: CornerSize) = this

    override fun createOutline(
        size: Size,
        topStart: Float,
        topEnd: Float,
        bottomEnd: Float,
        bottomStart: Float,
        layoutDirection: LayoutDirection,
    ): Outline = Outline.Rectangle(Rect.Zero)
}

/**
 * The long press of the terminal. On text, it selects the word under the
 * finger, and the selection gets copy, paste and select all under it. On an
 * empty place, it offers paste and select all. Held and dragged, it moves the
 * cursor: each stretch of travel is one arrow key, and a small pad in the
 * corner shows which.
 *
 * The terminal has a long press of its own, which starts selecting at once. It
 * is given a long-press time it never reaches, and the press is read here, on
 * the way down to it; once claimed, the terminal sees a cancelled gesture. Its
 * two buttons for a finished selection are drawn with a shape that holds
 * nothing, and their place is where the menu goes.
 */
@Composable
fun TerminalTouch(
    state: TerminalTouchState,
    enabled: Boolean,
    background: Color,
    canPaste: () -> Boolean,
    onArrow: (Int) -> Unit,
    onPaste: () -> Unit,
    /** A plain tap, at its place in the terminal. */
    onTap: (Offset) -> Unit,
    /** Whether the program scrolls itself; a drag is then handed to [onScroll] in lines, up when positive. */
    scrollsItself: () -> Boolean,
    onScroll: (lines: Int, at: Offset) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val c = LocalArgos.current
    val view = LocalView.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val base = LocalViewConfiguration.current
    val patient = remember(base) {
        object : ViewConfiguration by base {
            override val longPressTimeoutMillis: Long get() = 3_600_000L
        }
    }
    var menu by remember { mutableStateOf<TouchMenu?>(null) }
    // Null while hidden, 0 with no direction yet, else the last arrow sent.
    var pad by remember { mutableStateOf<Int?>(null) }
    // Where the terminal put its own buttons for a finished selection, in the root.
    var selected by remember { mutableStateOf<Offset?>(null) }
    val theirButton = stringResource(org.connectbot.terminal.R.string.terminal_selection_more_options_description)
    val theirFirst = with(LocalDensity.current) { 56.dp.toPx() }
    val currentEnabled by rememberUpdatedState(enabled)
    val currentArrow by rememberUpdatedState(onArrow)
    val currentTap by rememberUpdatedState(onTap)
    val currentScrollsItself by rememberUpdatedState(scrollsItself)
    val currentScroll by rememberUpdatedState(onScroll)
    val currentBackground by rememberUpdatedState(background)

    LaunchedEffect(state, view) {
        snapshotFlow { state.selection?.isSelectionActive == true }.collectLatest { active ->
            selected = null
            if (!active) return@collectLatest
            try {
                while (true) {
                    withFrameNanos { }
                    selected = (view as? RootForTest)?.semanticsOwner?.getAllSemanticsNodes(mergingEnabled = false)
                        ?.firstOrNull { node ->
                            node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(theirButton) == true
                        }
                        ?.boundsInRoot
                        ?.let { Offset(it.left - theirFirst, it.top) }
                }
            } finally {
                selected = null
            }
        }
    }

    Box(modifier.onGloballyPositioned { state.origin = it.positionInRoot() }) {
        Box(
            Modifier.fillMaxSize().pointerInput(state) {
                val stepX = 20.dp.toPx()
                val stepY = 28.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (state.replaying) return@awaitEachGesture
                    if (menu != null) {
                        // A touch outside the menu only closes it.
                        menu = null
                        down.consume()
                        return@awaitEachGesture
                    }
                    // With a selection up, its handles are the terminal's.
                    if (!currentEnabled || state.selection?.isSelectionActive == true) return@awaitEachGesture

                    val slop = viewConfiguration.touchSlop
                    // What the finger did before a long press could be told: 1 lifted where
                    // it came down, 2 set off up or down, 0 anything else.
                    val early = withTimeoutOrNull(base.longPressTimeoutMillis) {
                        var did = 0
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (event.changes.size > 1 || change == null) break
                            val moved = change.position - down.position
                            if (moved.getDistance() > slop) {
                                if (abs(moved.y) > abs(moved.x)) did = 2
                                break
                            }
                            if (!change.pressed) {
                                did = 1
                                break
                            }
                        }
                        did
                    }
                    if (early == 1) currentTap(down.position)
                    if (early == 2 && currentScrollsItself()) {
                        // The program draws its own screen and the terminal has no history of it:
                        // the drag goes to the program, a line for each stretch of travel.
                        val line = 18.dp.toPx()
                        var from = down.position.y
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            event.changes.forEach { it.consume() }
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val lines = ((change.position.y - from) / line).toInt()
                            if (lines != 0) {
                                from += lines * line
                                currentScroll(lines, change.position)
                            }
                        }
                    }
                    if (early != null) return@awaitEachGesture

                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    var anchor = down.position
                    var dragging = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            event.changes.forEach { it.consume() }
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val at = change.position
                            if (!dragging) {
                                if ((at - anchor).getDistance() <= slop) continue
                                dragging = true
                                pad = 0
                            }
                            while (true) {
                                val dx = at.x - anchor.x
                                val dy = at.y - anchor.y
                                val key = when {
                                    abs(dx) >= stepX && abs(dx) >= abs(dy) -> {
                                        anchor = Offset(anchor.x + if (dx > 0) stepX else -stepX, at.y)
                                        if (dx > 0) VTermKey.RIGHT else VTermKey.LEFT
                                    }
                                    abs(dy) >= stepY && abs(dy) > abs(dx) -> {
                                        anchor = Offset(at.x, anchor.y + if (dy > 0) stepY else -stepY)
                                        if (dy > 0) VTermKey.DOWN else VTermKey.UP
                                    }
                                    else -> break
                                }
                                pad = key
                                currentArrow(key)
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        }
                    } finally {
                        pad = null
                    }
                    if (dragging) return@awaitEachGesture
                    // Held still and let go: text under the finger is selected, an empty place gets the menu.
                    val at = down.position
                    scope.launch {
                        when (inkAt(view, state.origin + at, currentBackground.toArgb())) {
                            true -> selectWordAt(state, view, state.origin + at)
                            false -> menu = TouchMenu(at, select = false)
                            null -> menu = TouchMenu(at, select = true)
                        }
                    }
                }
            },
        ) {
            CompositionLocalProvider(LocalViewConfiguration provides patient) {
                MaterialTheme(shapes = MaterialTheme.shapes.copy(large = NoShape), content = content)
            }
        }

        pad?.let { key ->
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .size(64.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(c.bg2.copy(alpha = 0.92f)),
            ) {
                PadArrow(Icons.ArrowUp, key == VTermKey.UP, Modifier.align(Alignment.TopCenter))
                PadArrow(Icons.ArrowLeft, key == VTermKey.LEFT, Modifier.align(Alignment.CenterStart))
                PadArrow(Icons.ArrowRight, key == VTermKey.RIGHT, Modifier.align(Alignment.CenterEnd))
                PadArrow(Icons.ArrowDown, key == VTermKey.DOWN, Modifier.align(Alignment.BottomCenter))
            }
        }

        menu?.let { shown ->
            val at = shown.at
            MenuPill(
                where = { pill, width, _ ->
                    val margin = 8.dp.roundToPx()
                    val gap = 24.dp.roundToPx()
                    val x = (at.x - pill.width / 2f).roundToInt().coerceIn(margin, maxOf(margin, width - pill.width - margin))
                    val above = at.y.roundToInt() - gap - pill.height
                    IntOffset(x, if (above >= margin) above else at.y.roundToInt() + gap)
                },
                modifier = Modifier.matchParentSize(),
            ) {
                if (canPaste()) {
                    MenuWord(stringResource(R.string.touch_paste)) {
                        menu = null
                        onPaste()
                    }
                }
                if (shown.select) {
                    MenuWord(stringResource(R.string.touch_select)) {
                        menu = null
                        scope.launch { selectWordAt(state, view, state.origin + at) }
                    }
                }
                MenuWord(stringResource(R.string.touch_select_all)) {
                    menu = null
                    state.selection?.selectAll()
                }
            }
        }

        selected?.let { theirs ->
            MenuPill(
                where = { pill, width, _ ->
                    val margin = 8.dp.roundToPx()
                    val left = (theirs.x - state.origin.x).roundToInt()
                    IntOffset(
                        left.coerceIn(margin, maxOf(margin, width - pill.width - margin)),
                        (theirs.y - state.origin.y).roundToInt(),
                    )
                },
                modifier = Modifier.matchParentSize(),
            ) {
                MenuWord(stringResource(R.string.touch_copy)) { state.selection?.copySelection() }
                if (canPaste()) {
                    MenuWord(stringResource(R.string.touch_paste)) {
                        state.selection?.clearSelection()
                        onPaste()
                    }
                }
                MenuWord(stringResource(R.string.touch_select_all)) { state.selection?.selectAll() }
            }
        }
    }
}

/** The white menu of the terminal: a row of words, put where [where] says. */
@Composable
private fun MenuPill(
    where: Density.(pill: Placeable, width: Int, height: Int) -> IntOffset,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    Layout(
        content = {
            Row(
                Modifier
                    .shadow(6.dp, RoundedCornerShape(6.dp))
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.White)
                    .padding(horizontal = 4.dp),
            ) { content() }
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val pill = measurables.first().measure(constraints.copy(minWidth = 0, minHeight = 0))
        val spot = where(pill, constraints.maxWidth, constraints.maxHeight)
        layout(constraints.maxWidth, constraints.maxHeight) { pill.place(spot) }
    }
}

@Composable
private fun PadArrow(icon: ImageVector, active: Boolean, modifier: Modifier) {
    val c = LocalArgos.current
    Icon(icon, null, tint = if (active) c.accent else c.text2, modifier = modifier.padding(6.dp).size(16.dp))
}

@Composable
private fun MenuWord(text: String, onClick: () -> Unit) {
    Box(
        Modifier.height(36.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text.uppercase(),
            color = Color(0xFF1B1F2A),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.3.sp,
            maxLines = 1,
        )
    }
}

private fun Context.activity(): Activity? {
    var context = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return null
}

/**
 * Whether something is drawn at a point of the screen: a patch the size of a fingertip is
 * copied from the window and compared with the background. Null when it could not be read.
 */
private suspend fun inkAt(view: View, at: Offset, background: Int): Boolean? {
    val density = view.resources.displayMetrics.density
    val halfWidth = (8 * density).toInt()
    val halfHeight = (7 * density).toInt()
    val x = at.x.toInt()
    val y = at.y.toInt()
    val patch = android.graphics.Rect(x - halfWidth, y - halfHeight, x + halfWidth, y + halfHeight)
    return copied(view, patch) { bitmap ->
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        pixels.any { difference(it, background) > 60 }
    }
}

/**
 * Whether a row of the terminal, its corner at [at], is drawn as a line with no gap over its
 * first [columns] cells. The terminal does not say whether it was scrolled back: a line the
 * program has on its screen is then not where it would be.
 */
suspend fun lineAt(view: View, at: Offset, cellWidth: Float, cellHeight: Float, columns: Int, background: Int): Boolean {
    val strip = android.graphics.Rect(
        at.x.toInt(), at.y.toInt(), (at.x + cellWidth * columns).toInt(), (at.y + cellHeight).toInt(),
    )
    return copied(view, strip) { bitmap ->
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        (0 until columns).all { column ->
            val x = ((column + 0.5f) * cellWidth).toInt()
            x >= bitmap.width || (0 until bitmap.height).any { y -> difference(pixels[y * bitmap.width + x], background) > 24 }
        }
    } == true
}

private fun difference(pixel: Int, background: Int): Int =
    abs((pixel shr 16 and 0xFF) - (background shr 16 and 0xFF)) +
        abs((pixel shr 8 and 0xFF) - (background shr 8 and 0xFF)) +
        abs((pixel and 0xFF) - (background and 0xFF))

/** Copies a patch of the window, given in the root of [view], for [look]. Null when it could not be read. */
private suspend fun <T> copied(view: View, patch: android.graphics.Rect, look: (Bitmap) -> T): T? {
    val window = view.context.activity()?.window ?: return null
    val place = IntArray(2)
    view.getLocationInWindow(place)
    patch.offset(place[0], place[1])
    if (!patch.intersect(0, 0, window.decorView.width, window.decorView.height)) return null
    val bitmap = Bitmap.createBitmap(patch.width(), patch.height(), Bitmap.Config.ARGB_8888)
    try {
        // Not to be called off halfway: the bitmap is being written to, and is let go below.
        val done = withContext(NonCancellable) {
            suspendCoroutine { waiting ->
                try {
                    PixelCopy.request(
                        window, patch, bitmap,
                        { result -> waiting.resume(result == PixelCopy.SUCCESS) },
                        Handler(Looper.getMainLooper()),
                    )
                } catch (_: IllegalArgumentException) {
                    waiting.resume(false)
                }
            }
        }
        return if (done) look(bitmap) else null
    } finally {
        bitmap.recycle()
    }
}

/**
 * Selects the word at a point of the screen. The terminal only starts a
 * selection at a given place from its own double tap, so one is replayed
 * there; if that did not take, the selection starts at the cursor instead.
 */
private suspend fun selectWordAt(state: TerminalTouchState, view: View, at: Offset) {
    fun send(action: Int, downTime: Long) {
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, at.x, at.y, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        view.dispatchTouchEvent(event)
        event.recycle()
    }
    state.replaying = true
    try {
        repeat(2) {
            val downTime = SystemClock.uptimeMillis()
            send(MotionEvent.ACTION_DOWN, downTime)
            delay(24)
            send(MotionEvent.ACTION_UP, downTime)
            delay(48)
        }
    } finally {
        state.replaying = false
    }
    val selection = state.selection ?: return
    if (!selection.isSelectionActive) selection.startSelection(SelectionMode.WORD)
}
