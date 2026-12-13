package dev.argos.spike

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The colour tokens of Argos (global.css of the desktop app), for one palette and one mode. */
class ArgosColors(
    val dark: Boolean,
    val bg0: Color,
    val bg1: Color,
    val bg2: Color,
    val bg3: Color,
    val border: Color,
    val borderLight: Color,
    val text0: Color,
    val text1: Color,
    val text2: Color,
    val accent: Color,
    val accentDim: Color,
    val onAccent: Color,
    val success: Color,
    val warn: Color,
    val error: Color,
)

/** The terminal is always dark, whatever the theme: the CLIs draw for a dark background. */
object TerminalColors {
    val background = Color(0xFF17140F)
    val foreground = Color(0xFFE8E2D6)
}

/** Sizes that change with the density setting. */
class Metrics(val row: Dp, val gutter: Dp, val sectionGap: Dp)

val ComfortableMetrics = Metrics(row = 54.dp, gutter = 16.dp, sectionGap = 28.dp)
val CompactMetrics = Metrics(row = 46.dp, gutter = 16.dp, sectionGap = 22.dp)

val LocalArgos = staticCompositionLocalOf { Palettes.all.first().dark }
val LocalMetrics = staticCompositionLocalOf { ComfortableMetrics }

// Rounded means clickable: controls get 8, surfaces 4, chips 3.
val ControlShape = RoundedCornerShape(8.dp)
val SurfaceShape = RoundedCornerShape(4.dp)
val ChipShape = RoundedCornerShape(3.dp)
val SheetShape = RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)

/** True when the app draws dark right now, from the Mode setting. */
@Composable
fun argosIsDark(): Boolean = when (Settings.themeMode.value) {
    "light" -> false
    "dark" -> true
    else -> isSystemInDarkTheme()
}

@Composable
fun ArgosTheme(content: @Composable () -> Unit) {
    val palette = Palettes.byId(Settings.palette.value)
    val c = if (argosIsDark()) palette.dark else palette.light
    val scheme = if (c.dark) {
        darkColorScheme(
            primary = c.accent, onPrimary = c.onAccent, background = c.bg0, onBackground = c.text0,
            surface = c.bg1, onSurface = c.text0, surfaceVariant = c.bg2, onSurfaceVariant = c.text1,
            outline = c.border, error = c.error,
        )
    } else {
        lightColorScheme(
            primary = c.accent, onPrimary = c.onAccent, background = c.bg0, onBackground = c.text0,
            surface = c.bg1, onSurface = c.text0, surfaceVariant = c.bg2, onSurfaceVariant = c.text1,
            outline = c.border, error = c.error,
        )
    }
    CompositionLocalProvider(
        LocalArgos provides c,
        LocalMetrics provides if (Settings.compact.value) CompactMetrics else ComfortableMetrics,
    ) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
