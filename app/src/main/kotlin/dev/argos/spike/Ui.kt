package dev.argos.spike

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

// The components of the desktop app's system design, sized for a finger.

val Bold = FontWeight(650)

/** The one filled button a screen may have. */
@Composable
fun PrimaryButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    compact: Boolean = false,
    onClick: () -> Unit,
) {
    val c = LocalArgos.current
    Row(
        modifier
            .heightIn(min = if (compact) 38.dp else 46.dp)
            .clip(ControlShape)
            .background(if (enabled) c.accent else c.bg2)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (compact) 12.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        val content = if (enabled) c.onAccent else c.text2
        if (icon != null) {
            Icon(icon, null, tint = content, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, color = content, fontSize = if (compact) 14.sp else 15.sp, fontWeight = Bold, maxLines = 1)
    }
}

/** Every other button: a hairline, no fill. Danger is red text, never a red fill. */
@Composable
fun GhostButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    danger: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val c = LocalArgos.current
    val content = when {
        !enabled -> c.text2
        danger -> c.error
        else -> c.text1
    }
    Row(
        modifier
            .heightIn(min = 40.dp)
            .clip(ControlShape)
            .border(1.dp, if (danger) c.error.copy(alpha = 0.55f) else c.borderLight, ControlShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else 0.6f)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = content, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, color = content, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
fun IconBtn(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    tint: Color = LocalArgos.current.text1,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .size(44.dp)
            .clip(ControlShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp).alpha(if (enabled) 1f else 0.4f))
    }
}

@Composable
fun TextInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    mono: Boolean = false,
    minHeight: Dp = 46.dp,
    maxHeight: Dp = 160.dp,
    keyboardType: KeyboardType = KeyboardType.Text,
    capitalize: Boolean = true,
    leading: ImageVector? = null,
    /** A password: drawn as dots, and kept out of the keyboard's suggestions. */
    secret: Boolean = false,
) {
    val c = LocalArgos.current
    val label = LocalFieldLabel.current
    val style = TextStyle(
        color = c.text0,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
    )
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .semantics { if (label != null) contentDescription = label }
            .heightIn(min = minHeight, max = maxHeight)
            .background(c.bg1, SurfaceShape)
            .border(1.dp, c.border, SurfaceShape),
        textStyle = style,
        singleLine = singleLine,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        cursorBrush = SolidColor(c.accent),
        keyboardOptions = KeyboardOptions(
            keyboardType = if (secret) KeyboardType.Password else keyboardType,
            autoCorrectEnabled = if (secret) false else null,
            capitalization = if (!secret && capitalize && !mono && keyboardType == KeyboardType.Text) {
                KeyboardCapitalization.Sentences
            } else {
                KeyboardCapitalization.None
            },
        ),
        decorationBox = { inner ->
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = if (singleLine) 0.dp else 12.dp),
                verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
            ) {
                if (leading != null) {
                    Icon(leading, null, tint = c.text2, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(10.dp))
                }
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) {
                        Text(placeholder, style = style, color = c.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    inner()
                }
            }
        },
    )
}

/** Looks like an input, opens a sheet: the phone's version of a select. */
@Composable
fun SelectTrigger(
    value: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    val c = LocalArgos.current
    Row(
        modifier
            .heightIn(min = 42.dp)
            .clip(ControlShape)
            .background(c.bg1)
            .border(1.dp, c.border, ControlShape)
            .clickable(role = Role.DropdownList, onClick = onClick)
            .padding(start = 12.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = c.text1, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(
            value,
            color = c.text0,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(6.dp))
        Icon(Icons.ChevronDown, null, tint = c.text2, modifier = Modifier.size(14.dp))
    }
}

@Composable
fun Toggle(checked: Boolean, label: String, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val c = LocalArgos.current
    val track = RoundedCornerShape(12.dp)
    Box(
        Modifier
            .size(width = 52.dp, height = 44.dp)
            .clip(ControlShape)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .alpha(if (enabled) 1f else 0.5f)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(width = 40.dp, height = 24.dp)
                .background(if (checked) c.accent else c.bg3, track)
                .border(1.dp, if (checked) c.accent else c.borderLight, track)
                .padding(horizontal = 4.dp),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(Modifier.size(16.dp).background(if (checked) c.bg0 else c.text2, CircleShape))
        }
    }
}

/** A framed choice between a few values. The active one is a step lighter, never the accent. */
@Composable
fun Segmented(options: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val c = LocalArgos.current
    Row(
        modifier
            .border(1.dp, c.border, ControlShape)
            .padding(2.dp),
    ) {
        options.forEachIndexed { index, text ->
            val active = index == selected
            val shape = RoundedCornerShape(6.dp)
            Box(
                Modifier
                    .heightIn(min = 34.dp)
                    .clip(shape)
                    .background(if (active) c.bg2 else Color.Transparent)
                    .selectable(selected = active, role = Role.Tab) { onSelect(index) }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text,
                    color = if (active) c.text0 else c.text2,
                    fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Frameless tabs under a page title, as the desktop app's sub-navigation. */
@Composable
fun SegTabs(options: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val c = LocalArgos.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEachIndexed { index, text ->
            val active = index == selected
            Box(
                Modifier
                    .heightIn(min = 36.dp)
                    .clip(ControlShape)
                    .background(if (active) c.bg2 else Color.Transparent)
                    .selectable(selected = active, role = Role.Tab) { onSelect(index) }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text,
                    color = if (active) c.text0 else c.text2,
                    fontSize = 14.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun Chip(text: String, mono: Boolean = false, color: Color? = null, modifier: Modifier = Modifier) {
    val c = LocalArgos.current
    Text(
        text,
        color = color ?: c.text1,
        fontSize = 11.5.sp,
        lineHeight = 16.sp,
        fontWeight = if (mono) FontWeight.Normal else FontWeight.SemiBold,
        fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .background(if (color == null) c.bg2 else Color.Transparent, ChipShape)
            .border(1.dp, color?.copy(alpha = 0.55f) ?: c.border, ChipShape)
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/** What its colour says is also said in words, for who cannot see it. */
@Composable
fun StatusDot(color: Color, modifier: Modifier = Modifier) {
    val c = LocalArgos.current
    val said = when (color) {
        c.success -> stringResource(R.string.a11y_active)
        c.warn -> stringResource(R.string.a11y_attention)
        c.error -> stringResource(R.string.a11y_problem)
        else -> null
    }
    Box(
        modifier.size(8.dp).background(color, CircleShape)
            .then(if (said != null) Modifier.semantics { contentDescription = said } else Modifier),
    )
}

/** The small uppercase heading over a group of rows. */
@Composable
fun Eyebrow(text: String, modifier: Modifier = Modifier, count: Int? = null) {
    val c = LocalArgos.current
    Text(
        if (count == null) text.uppercase() else "${text.uppercase()} · $count",
        color = c.text2,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.12.em,
        modifier = modifier
            .padding(start = LocalMetrics.current.gutter, end = LocalMetrics.current.gutter, bottom = 6.dp)
            .semantics {
                heading()
                // As it was written: words in capitals may be spelled out.
                contentDescription = if (count == null) text else "$text, $count"
            },
    )
}

@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(LocalArgos.current.border))
}

class RowHold(val label: String, val onAct: () -> Unit)

/** A flat row: title, an optional second line, something at the right. Rows never sit inside cards. */
@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleMono: Boolean = false,
    /** A line of figures under the subtitle. */
    figures: String? = null,
    figuresTint: Color = LocalArgos.current.text2,
    meta: String? = null,
    divider: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    badge: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    /** What holding the row down does, and what that is called for who cannot see it. */
    onHold: RowHold? = null,
    onClick: (() -> Unit)? = null,
) {
    val c = LocalArgos.current
    val actions = LocalRowActions.current
    val m = LocalMetrics.current
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .then(
                    when {
                        onClick == null -> Modifier
                        onHold == null -> Modifier.clickable(onClick = onClick)
                        else -> Modifier.combinedClickable(onLongClickLabel = onHold.label, onLongClick = onHold.onAct, onClick = onClick)
                    },
                )
                .then(
                    if (onClick == null || actions.isEmpty()) {
                        Modifier
                    } else {
                        Modifier.semantics {
                            customActions = actions.map { action ->
                                CustomAccessibilityAction(action.label) {
                                    action.onAct()
                                    true
                                }
                            }
                        }
                    },
                )
                .heightIn(min = if (subtitle != null) m.row + 8.dp else m.row)
                .padding(horizontal = m.gutter, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) {
                Box(Modifier.width(22.dp), contentAlignment = Alignment.CenterStart) { leading() }
                Spacer(Modifier.width(6.dp))
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        color = c.text0,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (badge != null) {
                        Spacer(Modifier.width(8.dp))
                        badge()
                    }
                }
                if (subtitle != null) {
                    Text(
                        subtitle,
                        color = c.text2,
                        fontSize = if (subtitleMono) 12.sp else 13.sp,
                        fontFamily = if (subtitleMono) FontFamily.Monospace else FontFamily.Default,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (figures != null) {
                    Text(
                        figures,
                        color = figuresTint,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            if (meta != null) {
                Spacer(Modifier.width(12.dp))
                Text(meta, color = c.text2, fontSize = 13.sp, maxLines = 1)
            }
            if (trailing != null) {
                Spacer(Modifier.width(8.dp))
                trailing()
            }
        }
        if (divider) Hairline(Modifier.padding(horizontal = m.gutter))
    }
}

/** A settings row: one line, the label at the left, its control at the right. */
@Composable
fun SettingRow(
    label: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    indent: Boolean = false,
    onClick: (() -> Unit)? = null,
    control: @Composable RowScope.() -> Unit,
) {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .heightIn(min = m.row)
                .padding(start = m.gutter + if (indent) 18.dp else 0.dp, end = m.gutter, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(label, color = c.text0, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (hint != null) {
                    Text(hint, color = c.text2, fontSize = 12.5.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 1.dp))
                }
            }
            control()
        }
        Hairline(Modifier.padding(horizontal = m.gutter))
    }
}

enum class BlockKind { Plain, Warn, Error }

/** A flat note. Warn and error tint it lightly; neither is ever a solid colour. */
@Composable
fun Block(modifier: Modifier = Modifier, kind: BlockKind = BlockKind.Plain, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalArgos.current
    val tint = when (kind) {
        BlockKind.Plain -> null
        BlockKind.Warn -> c.warn
        BlockKind.Error -> c.error
    }
    Column(
        modifier
            .fillMaxWidth()
            .background(tint?.copy(alpha = 0.06f) ?: c.bg2, SurfaceShape)
            .then(if (tint != null) Modifier.border(1.dp, tint.copy(alpha = 0.45f), SurfaceShape) else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        content = content,
    )
}

@Composable
fun Helper(text: String, modifier: Modifier = Modifier) {
    Text(text, color = LocalArgos.current.text2, fontSize = 12.5.sp, lineHeight = 17.sp, modifier = modifier)
}

@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = LocalArgos.current.text2,
        fontSize = 14.sp,
        modifier = modifier.padding(horizontal = LocalMetrics.current.gutter, vertical = 10.dp),
    )
}

/** The head of a tab: the big title, one line under it, and at most a couple of actions. */
@Composable
fun PageHeader(title: String, subtitle: String?, actions: @Composable RowScope.() -> Unit = {}) {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    Row(
        Modifier.fillMaxWidth().padding(start = m.gutter, end = m.gutter, top = 18.dp, bottom = 16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                title, color = c.text0, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = Bold, letterSpacing = (-0.01).em,
                modifier = Modifier.semantics { heading() },
            )
            if (subtitle != null) {
                Text(subtitle, color = c.text1, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 3.dp))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), content = actions)
    }
}

/** The head of a screen opened on top of a tab: back, its name, its actions. */
@Composable
fun TopBar(
    title: String,
    onBack: () -> Unit,
    chip: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val c = LocalArgos.current
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 4.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBtn(Icons.Back, androidx.compose.ui.res.stringResource(R.string.action_back), tint = c.text0, onClick = onBack)
            Row(Modifier.weight(1f).padding(start = 2.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    color = c.text0,
                    fontSize = 16.sp,
                    fontWeight = Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).semantics { heading() },
                )
                if (chip != null) {
                    Spacer(Modifier.width(8.dp))
                    Chip(chip, mono = true, modifier = Modifier.widthIn(max = 130.dp))
                }
            }
            actions()
        }
        Hairline()
    }
}

/** What the field around says it is, for the text input inside it: read out, since only the eye joins the two. */
private val LocalFieldLabel = compositionLocalOf<String?> { null }

/** A field with its label above, for forms. */
@Composable
fun Field(label: String, modifier: Modifier = Modifier, helper: String? = null, content: @Composable () -> Unit) {
    val c = LocalArgos.current
    Column(modifier.fillMaxWidth()) {
        Text(label, color = c.text1, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(bottom = 6.dp))
        CompositionLocalProvider(LocalFieldLabel provides label, content = content)
        if (helper != null) Helper(helper, Modifier.padding(top = 6.dp))
    }
}

/** A sheet from the bottom edge: what the desktop app opens instead of a modal. */
@Composable
fun Sheet(
    title: String,
    onDismiss: () -> Unit,
    badge: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = LocalArgos.current
    // The window reaches the screen's edges, so that the sheet itself stands on the keyboard:
    // left to the system, the keyboard covers the buttons under a sheet's text field.
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .imePadding()
                // Not a button: Back closes the sheet for who goes by what is read aloud.
                .pointerInput(onDismiss) { detectTapGestures { onDismiss() } },
            contentAlignment = Alignment.BottomCenter,
        ) {
            Column(
                Modifier
                    // As wide as a phone's, however wide the screen.
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .clip(SheetShape)
                    .background(c.bg1)
                    .border(1.dp, c.border, SheetShape)
                    .pointerInput(Unit) { detectTapGestures {} }
                    .semantics { paneTitle = title }
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp),
            ) {
                Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(width = 36.dp, height = 4.dp).background(c.bg3, RoundedCornerShape(2.dp)))
                }
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(title, color = c.text0, fontSize = 16.sp, fontWeight = Bold, modifier = Modifier.semantics { heading() })
                    if (badge != null) {
                        Spacer(Modifier.width(10.dp))
                        badge()
                    }
                }
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                    content = content,
                )
            }
        }
    }
}

class Option(val id: String, val label: String, val detail: String? = null, val icon: ImageVector? = null)

/** A sheet that picks one of a list. */
@Composable
fun OptionSheet(
    title: String,
    options: List<Option>,
    selected: String?,
    onDismiss: () -> Unit,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    onPick: (String) -> Unit,
) {
    val c = LocalArgos.current
    Sheet(title, onDismiss) {
        options.forEach { option ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .then(
                        if (selected == null) {
                            Modifier.clickable(role = Role.Button) { onPick(option.id) }
                        } else {
                            Modifier.selectable(selected = option.id == selected, role = Role.RadioButton) { onPick(option.id) }
                        },
                    )
                    .heightIn(min = 52.dp)
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (option.icon != null) {
                    Icon(option.icon, null, tint = c.text1, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(12.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(option.label, color = c.text0, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (option.detail != null) {
                        Text(option.detail, color = c.text2, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (option.id == selected) {
                    Icon(Icons.Check, null, tint = c.accent, modifier = Modifier.size(18.dp))
                }
            }
        }
        if (footer != null) footer()
    }
}

/** A question that must be answered before going on. */
@Composable
fun ConfirmSheet(
    title: String,
    body: String,
    confirm: String,
    onDismiss: () -> Unit,
    danger: Boolean = true,
    onConfirm: () -> Unit,
) {
    val c = LocalArgos.current
    Sheet(title, onDismiss) {
        Text(body, color = c.text1, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(horizontal = 16.dp))
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GhostButton(androidx.compose.ui.res.stringResource(R.string.action_cancel), Modifier.weight(1f), onClick = onDismiss)
            if (danger) {
                GhostButton(confirm, Modifier.weight(1f), danger = true, onClick = onConfirm)
            } else {
                PrimaryButton(confirm, Modifier.weight(1f), compact = true, onClick = onConfirm)
            }
        }
    }
}

@Composable
fun Stepper(value: Int, range: IntRange, label: String, onChange: (Int) -> Unit) {
    val c = LocalArgos.current
    Row(
        Modifier.border(1.dp, c.border, ControlShape).semantics { contentDescription = label },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBtn(Icons.Minus, stringResource(R.string.a11y_less), Modifier.size(40.dp)) { if (value > range.first) onChange(value - 1) }
        Text(
            value.toString(),
            color = c.text0,
            fontSize = 14.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.widthIn(min = 24.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        IconBtn(Icons.Plus, stringResource(R.string.a11y_more), Modifier.size(40.dp)) { if (value < range.last) onChange(value + 1) }
    }
}

/** What a slid row offers on one side. */
class RowAction(val icon: ImageVector, val label: String, val onAct: () -> Unit)

/**
 * A row that slides to the left and shows a red action under its right end
 * and, when it has one, to the right to show a second action, in the accent,
 * under its left end. A tap on the action does it, and the row slides back.
 */
@Composable
fun SwipeAction(end: RowAction, start: RowAction? = null, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalRowActions provides listOfNotNull(start, end)) { Swiped(end, start, content) }
}

/** What sliding a row offers, for its [ListRow] to offer in the menu of a screen reader too. */
private val LocalRowActions = compositionLocalOf<List<RowAction>> { emptyList() }

@Composable
private fun Swiped(end: RowAction, start: RowAction?, content: @Composable () -> Unit) {
    val c = LocalArgos.current
    val reveal = with(LocalDensity.current) { 76.dp.toPx() }
    val most = if (start != null) reveal else 0f
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Box(Modifier.fillMaxWidth().clipToBounds()) {
        val shown = if (offset.value > 0f && start != null) start else end
        // Only while it shows: behind the row, a screen reader would still read it out.
        if (offset.value != 0f) Box(
            Modifier.matchParentSize().background(if (shown === end) c.error else c.accent),
            contentAlignment = if (shown === end) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(
                Modifier
                    .width(76.dp)
                    .fillMaxHeight()
                    .clickable(role = Role.Button) {
                        scope.launch { offset.animateTo(0f) }
                        shown.onAct()
                    }
                    .semantics { contentDescription = shown.label },
                contentAlignment = Alignment.Center,
            ) {
                Icon(shown.icon, null, tint = if (shown === end) Color.White else c.onAccent, modifier = Modifier.size(22.dp))
            }
        }
        Box(
            Modifier
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .background(c.bg0)
                .draggable(
                    rememberDraggableState { moved ->
                        scope.launch { offset.snapTo((offset.value + moved).coerceIn(-reveal, most)) }
                    },
                    Orientation.Horizontal,
                    onDragStopped = {
                        offset.animateTo(
                            when {
                                offset.value < -reveal / 2 -> -reveal
                                offset.value > reveal / 2 -> most
                                else -> 0f
                            },
                        )
                    },
                ),
        ) { content() }
    }
}

/**
 * A session's row. A chat slid to the right is archived: its terminal closes
 * and it waits among the earlier chats, to be resumed. Slid to the left it is
 * deleted: closed and taken off the list. A server's terminal has no earlier
 * list to go to, so it only slides to the left, to be closed. What stops a
 * running program for good asks first.
 */
@Composable
fun EndableRow(session: Session, content: @Composable () -> Unit) {
    val context = LocalContext.current
    var asking by remember(session.id) { mutableStateOf(false) }
    val record = session.recordId

    fun end() {
        Sessions.close(context, session)
        if (record != null) History.remove(context, record)
    }

    SwipeAction(
        end = RowAction(
            if (record == null && session.running) Icons.Stop else Icons.Trash,
            stringResource(if (record != null) R.string.chat_delete else R.string.session_end),
        ) { if (session.running) asking = true else end() },
        start = if (record != null) {
            RowAction(Icons.Archive, stringResource(R.string.chat_archive)) { Sessions.close(context, session) }
        } else {
            null
        },
        content = content,
    )
    if (asking) {
        ConfirmSheet(
            stringResource(if (record != null) R.string.chat_delete_title else R.string.session_end_title),
            stringResource(if (record != null) R.string.chat_delete_body else R.string.session_end_body),
            stringResource(if (record != null) R.string.chat_delete else R.string.session_end),
            onDismiss = { asking = false },
        ) {
            asking = false
            end()
        }
    }
}

/** An earlier chat's row: slid to the left it can be taken off the list. */
@Composable
fun ForgettableRow(record: ChatRecord, content: @Composable () -> Unit) {
    val context = LocalContext.current
    SwipeAction(
        end = RowAction(Icons.Trash, stringResource(R.string.hist_forget)) { History.remove(context, record.id) },
        content = content,
    )
}
