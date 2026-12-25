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
import androidx.compose.ui.graphics.luminance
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
) {
    /** The accent where it is small text: taken towards the text's own colour as far as it needs to be read. */
    val accentText: Color by lazy(LazyThreadSafetyMode.PUBLICATION) { readable(accent, text0, listOf(bg0, bg1, bg2)) }

    companion object {
        /** What WCAG AA asks of text this size. */
        private const val ENOUGH = 4.5f

        fun contrast(a: Color, b: Color): Float {
            val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
            return (light + 0.05f) / (dark + 0.05f)
        }

        fun readable(wanted: Color, text: Color, over: List<Color>): Color {
            for (step in 0..20) {
                val part = step / 20f
                val mixed = Color(
                    wanted.red + (text.red - wanted.red) * part,
                    wanted.green + (text.green - wanted.green) * part,
                    wanted.blue + (text.blue - wanted.blue) * part,
                )
                if (over.all { contrast(mixed, it) >= ENOUGH }) return mixed
            }
            return text
        }
    }
}

/** One look for the terminal: what it paints behind and in the text that sets no colour of its own. */
class TerminalTheme(val id: String, val name: String, val background: Color, val foreground: Color, val accent: Color)

/** Every one is dark, whatever the app's theme: the CLIs draw for a dark background. */
object TerminalThemes {
    val all = listOf(
        TerminalTheme("argos", "Argos", Color(0xFF17140F), Color(0xFFE8E2D6), Color(0xFFDF7A52)),
        TerminalTheme("ink", "Ink", Color(0xFF0F1115), Color(0xFFD7DCE5), Color(0xFF7C83FF)),
        TerminalTheme("slate", "Slate", Color(0xFF1B1F27), Color(0xFFC9D1DC), Color(0xFF6FB3D9)),
        TerminalTheme("forest", "Forest", Color(0xFF101713), Color(0xFFCFE3D4), Color(0xFF5CB37E)),
        TerminalTheme("amber", "Amber", Color(0xFF14110A), Color(0xFFF1C27A), Color(0xFFD9A83C)),
        TerminalTheme("mono", "Mono", Color(0xFF000000), Color(0xFFE6E6E6), Color(0xFF9A9A9A)),
    )

    fun byId(id: String): TerminalTheme = all.firstOrNull { it.id == id } ?: all.first()
}

/** The colours of the terminal theme picked in Settings. */
object TerminalColors {
    val background: Color get() = TerminalThemes.byId(Settings.terminalTheme.value).background
    val foreground: Color get() = TerminalThemes.byId(Settings.terminalTheme.value).foreground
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
