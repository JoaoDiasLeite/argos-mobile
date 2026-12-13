package dev.argos.spike

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The colours of Argos (global.css of the desktop app), dark and light. */
class ArgosColors(
    val dark: Boolean,
    val bg0: Color,
    val bg1: Color,
    val bg2: Color,
    val bg3: Color,
    val border: Color,
    val text0: Color,
    val text1: Color,
    val text2: Color,
    val accent: Color,
    val onAccent: Color,
    val success: Color,
    val warn: Color,
    val error: Color,
)

val DarkColors = ArgosColors(
    dark = true,
    bg0 = Color(0xFF141312),
    bg1 = Color(0xFF1C1B19),
    bg2 = Color(0xFF252320),
    bg3 = Color(0xFF302D29),
    border = Color(0xFF302C28),
    text0 = Color(0xFFEFECE8),
    text1 = Color(0xFFB3ADA4),
    text2 = Color(0xFF8F8981),
    accent = Color(0xFFDF7A52),
    onAccent = Color(0xFF141312),
    success = Color(0xFF5CB37E),
    warn = Color(0xFFD9A83C),
    error = Color(0xFFE36460),
)

val LightColors = ArgosColors(
    dark = false,
    bg0 = Color(0xFFF7F5F1),
    bg1 = Color(0xFFF1EEE7),
    bg2 = Color(0xFFEAE6DE),
    bg3 = Color(0xFFE2DDD3),
    border = Color(0xFFE0DAD0),
    text0 = Color(0xFF2A2622),
    text1 = Color(0xFF5D574F),
    text2 = Color(0xFF6C675F),
    accent = Color(0xFFBA5B42),
    onAccent = Color(0xFFFFFFFF),
    success = Color(0xFF2B754A),
    warn = Color(0xFF8B5E0C),
    error = Color(0xFFC22F2F),
)

val LocalArgos = staticCompositionLocalOf { DarkColors }

// Clickable things get 8, surfaces get 4.
val ControlShape = RoundedCornerShape(8.dp)
val SurfaceShape = RoundedCornerShape(4.dp)

@Composable
fun ArgosTheme(content: @Composable () -> Unit) {
    val c = if (isSystemInDarkTheme()) DarkColors else LightColors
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
    CompositionLocalProvider(LocalArgos provides c) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

/** The one filled button a screen may have. */
@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val c = LocalArgos.current
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        shape = ControlShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = c.accent,
            contentColor = c.onAccent,
            disabledContainerColor = c.bg2,
            disabledContentColor = c.text2,
        ),
    ) {
        Text(text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }
}

@Composable
fun SecondaryButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val c = LocalArgos.current
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 44.dp),
        shape = ControlShape,
        border = BorderStroke(1.dp, c.border),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = c.bg2,
            contentColor = if (danger) c.error else c.text0,
            disabledContainerColor = c.bg1,
            disabledContentColor = c.text2,
        ),
    ) {
        Text(text, fontSize = 14.sp)
    }
}

@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalArgos.current
    Column(
        modifier
            .fillMaxWidth()
            .background(c.bg1, SurfaceShape)
            .border(1.dp, c.border, SurfaceShape)
            .padding(14.dp),
        content = content,
    )
}

@Composable
fun ScreenTitle(title: String, subtitle: String) {
    val c = LocalArgos.current
    Text(title, color = c.text0, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
    Text(subtitle, color = c.text1, fontSize = 14.sp, modifier = Modifier.padding(top = 2.dp, bottom = 16.dp))
}

@Composable
fun SectionLabel(text: String) {
    Text(
        text,
        color = LocalArgos.current.text2,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(top = 12.dp, bottom = 8.dp),
    )
}
