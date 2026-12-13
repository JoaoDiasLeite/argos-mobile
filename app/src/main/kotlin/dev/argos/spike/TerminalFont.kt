package dev.argos.spike

import android.content.Context
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily

/**
 * The terminal's typeface: DejaVu Sans Mono, then Noto Sans Symbols 2 for the
 * symbols it lacks (the CLI draws some that no font on the phone has), then the
 * system's own fonts.
 */
object TerminalFont {
    @Volatile
    private var cached: Typeface? = null

    fun get(ctx: Context): Typeface {
        cached?.let { return it }
        val built = try {
            val assets = ctx.assets
            val mono = FontFamily.Builder(Font.Builder(assets, "fonts/DejaVuSansMono.ttf").build())
                .addFont(Font.Builder(assets, "fonts/DejaVuSansMono-Bold.ttf").build())
                .build()
            val symbols = FontFamily.Builder(Font.Builder(assets, "fonts/NotoSansSymbols2-Symbols.ttf").build()).build()
            Typeface.CustomFallbackBuilder(mono)
                .addCustomFallback(symbols)
                .setSystemFallback("monospace")
                .build()
        } catch (e: Exception) {
            SpikeApp.recordFailure(ctx, "Could not load the terminal fonts", e)
            Typeface.MONOSPACE
        }
        cached = built
        return built
    }
}
