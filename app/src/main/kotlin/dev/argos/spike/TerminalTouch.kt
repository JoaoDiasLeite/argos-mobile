package dev.argos.spike

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.connectbot.terminal.SelectionController
import org.connectbot.terminal.SelectionMode
import org.connectbot.terminal.VTermKey

/** What the terminal hands to the touch layer around it. */
class TerminalTouchState {
    var selection: SelectionController? by mutableStateOf(null)

    /** True while taps are replayed to select a word: those are not the user's. */
    var replaying = false
        internal set
}

/**
 * The long press of the terminal. Held still, it offers paste, select and
 * select all where the finger is; a finished selection gets copy, paste and
 * select all under it. Held and dragged, it moves the cursor: each
 * stretch of travel is one arrow key, and a small pad in the corner shows which.
 *
 * The terminal has a long press of its own, which starts selecting at once. It
 * is given a long-press time it never reaches, and the press is read here, on
 * the way down to it; once claimed, the terminal sees a cancelled gesture.
 */
@Composable
fun TerminalTouch(
    state: TerminalTouchState,
    enabled: Boolean,
    onArrow: (Int) -> Unit,
    onPaste: () -> Unit,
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
    var menu by remember { mutableStateOf<Offset?>(null) }
    // Null while hidden, 0 with no direction yet, else the last arrow sent.
    var pad by remember { mutableStateOf<Int?>(null) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    // Where the terminal put its own buttons for a finished selection, in the root.
    var selected by remember { mutableStateOf<Rect?>(null) }
    val theirButton = stringResource(org.connectbot.terminal.R.string.terminal_selection_more_options_description)
    val theirWidth = with(LocalDensity.current) { 104.dp.toPx() }

    // The terminal draws two buttons of its own under a finished selection and
    // has no switch for them: they are found on screen and covered by the menu.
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
                        ?.let { Rect(it.right - theirWidth, it.top, it.right, it.bottom) }
                }
            } finally {
                selected = null
            }
        }
    }
    val currentEnabled by rememberUpdatedState(enabled)
    val currentArrow by rememberUpdatedState(onArrow)

    Box(modifier.onGloballyPositioned { origin = it.positionInRoot() }) {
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
                    // With a selection up, its handles and its buttons are the terminal's.
                    if (!currentEnabled || state.selection?.isSelectionActive == true) return@awaitEachGesture

                    val slop = viewConfiguration.touchSlop
                    val released = withTimeoutOrNull(base.longPressTimeoutMillis) {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (event.changes.size > 1 || change == null || !change.pressed) break
                            if ((change.position - down.position).getDistance() > slop) break
                        }
                        true
                    }
                    if (released != null) return@awaitEachGesture

                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    menu = down.position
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
                                menu = null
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
                }
            },
        ) {
            CompositionLocalProvider(LocalViewConfiguration provides patient, content = content)
        }

        pad?.let { key ->
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .size(72.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(c.bg2.copy(alpha = 0.9f)),
            ) {
                PadArrow("↑", key == VTermKey.UP, Modifier.align(Alignment.TopCenter))
                PadArrow("←", key == VTermKey.LEFT, Modifier.align(Alignment.CenterStart))
                PadArrow("→", key == VTermKey.RIGHT, Modifier.align(Alignment.CenterEnd))
                PadArrow("↓", key == VTermKey.DOWN, Modifier.align(Alignment.BottomCenter))
            }
        }

        menu?.let { at ->
            MenuPill(
                where = { pill, width, _ ->
                    val margin = 8.dp.roundToPx()
                    val gap = 28.dp.roundToPx()
                    val x = (at.x - pill.width / 2f).roundToInt().coerceIn(margin, maxOf(margin, width - pill.width - margin))
                    val above = at.y.roundToInt() - gap - pill.height
                    IntOffset(x, if (above >= margin) above else at.y.roundToInt() + gap)
                },
                modifier = Modifier.matchParentSize(),
            ) {
                MenuWord(stringResource(R.string.touch_paste)) {
                    menu = null
                    onPaste()
                }
                MenuWord(stringResource(R.string.touch_select)) {
                    menu = null
                    scope.launch { selectWordAt(state, view, origin + at) }
                }
                MenuWord(stringResource(R.string.touch_select_all)) {
                    menu = null
                    state.selection?.selectAll()
                }
            }
        }

        selected?.let { theirs ->
            MenuPill(
                // Over their buttons, edge to edge, so none of them shows or takes a touch.
                where = { pill, width, _ ->
                    val left = (theirs.left - origin.x).roundToInt()
                    IntOffset(left.coerceIn(0, maxOf(0, width - pill.width)), (theirs.top - origin.y).roundToInt())
                },
                modifier = Modifier.matchParentSize(),
            ) {
                MenuWord(stringResource(R.string.touch_copy)) { state.selection?.copySelection() }
                MenuWord(stringResource(R.string.touch_paste)) {
                    state.selection?.clearSelection()
                    onPaste()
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
                    .shadow(8.dp, RoundedCornerShape(8.dp))
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White)
                    .padding(horizontal = 6.dp),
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
private fun PadArrow(glyph: String, active: Boolean, modifier: Modifier) {
    val c = LocalArgos.current
    Text(
        glyph,
        color = if (active) c.accent else c.text2,
        fontSize = 18.sp,
        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
        modifier = modifier.padding(6.dp),
    )
}

@Composable
private fun MenuWord(text: String, onClick: () -> Unit) {
    Box(
        Modifier.height(48.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text.uppercase(),
            color = Color(0xFF1B1F2A),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.4.sp,
            maxLines = 1,
        )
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
