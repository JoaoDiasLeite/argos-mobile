package dev.argos.spike

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Line icons on a 24 grid with a 2 px round stroke, drawn from the same path data
 * as the desktop app's inline SVGs. No icon library, no emoji.
 */
object Icons {
    val Home = stroke("M3 11.5 12 4l9 7.5M5 10v10a1 1 0 0 0 1 1h4v-6h4v6h4a1 1 0 0 0 1-1V10")
    val Chat = stroke(
        "M21 11.5a8.38 8.38 0 0 1-.9 3.8 8.5 8.5 0 0 1-7.6 4.7 8.38 8.38 0 0 1-3.8-.9L3 21l1.9-5.7" +
            "a8.38 8.38 0 0 1-.9-3.8 8.5 8.5 0 0 1 4.7-7.6 8.38 8.38 0 0 1 3.8-.9h.5a8.48 8.48 0 0 1 8 8v.5z",
    )
    val Projects = stroke("M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z")
    val Planner = stroke("M5 4h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2zM3 9h18M16 2v4M8 2v4M8 14h.01M12 14h4M8 18h4")
    val Servers = stroke("M5 9l-3 3 3 3M19 9l3 3-3 3M14 4l-4 16")
    val Settings = stroke(
        "M12 9a3 3 0 1 0 0 6a3 3 0 1 0 0-6z" +
            "M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 0 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33" +
            " 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33" +
            "l-.06.06a2 2 0 0 1-2.83-2.83l.06-.06A1.65 1.65 0 0 0 4.68 15a1.65 1.65 0 0 0-1.51-1H3a2 2 0 0 1 0-4" +
            "h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 0 1 2.83-2.83l.06.06A1.65 1.65 0 0 0 9 4.68" +
            "a1.65 1.65 0 0 0 1-1.51V3a2 2 0 0 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06" +
            "a2 2 0 0 1 2.83 2.83l-.06.06A1.65 1.65 0 0 0 19.4 9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 0 1 0 4h-.09" +
            "a1.65 1.65 0 0 0-1.51 1z",
    )

    val Back = stroke("M15 5l-7 7 7 7")
    val Close = stroke("M6 6l12 12M18 6L6 18")
    val ChevronDown = stroke("M6 9l6 6 6-6")
    val ChevronRight = stroke("M9 6l6 6-6 6")
    val Plus = stroke("M12 5v14M5 12h14")
    val Minus = stroke("M5 12h14")
    val Check = stroke("M5 12.5l4.5 4.5L19 7.5")
    val More = stroke("M5 12h.01M12 12h.01M19 12h.01")
    val Play = fill("M7 4.5v15l12.5-7.5z")
    val Send = stroke("M12 19V5M5.5 11.5 12 5l6.5 6.5")
    val Search = stroke("M11 4a7 7 0 1 0 0 14a7 7 0 1 0 0-14zM20 20l-4-4")
    val Tool = stroke("M14.7 6.3a1 1 0 0 0 0 1.4l1.6 1.6a1 1 0 0 0 1.4 0l3.77-3.77a6 6 0 0 1-7.94 7.94l-6.91 6.91a2.12 2.12 0 0 1-3-3l6.91-6.91a6 6 0 0 1 7.94-7.94l-3.76 3.76z")
    val Key = stroke("M15.5 3a5.5 5.5 0 1 0 0 11a5.5 5.5 0 1 0 0-11zM11.6 12.4 3 21M7 17l3 3M4.5 19.5l2 2")
    /** A shield with an arrow up: the way to root on a server. */
    val Elevate = stroke("M12 3l7 3v5c0 4.6-3 8-7 10c-4-2-7-5.4-7-10V6zM12 15.5V9M9 11.7l3-3 3 3")
    val Refresh = stroke("M20 5v5h-5M4 19v-5h5M19.4 10A8 8 0 0 0 5.2 7.5M4.6 14a8 8 0 0 0 14.2 2.5")
    val Gauge = stroke("M4.5 18a9 9 0 1 1 15 0M12 13l3.5-4")
    val Copy = stroke("M10 8h9a1 1 0 0 1 1 1v11a1 1 0 0 1-1 1h-9a1 1 0 0 1-1-1V9a1 1 0 0 1 1-1zM5 16H4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1h11a1 1 0 0 1 1 1v1")
    val Keyboard = stroke("M4 6h16a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2zM6 10h.01M10 10h.01M14 10h.01M18 10h.01M7 14h10")
    val KeyboardHide = stroke("M4 3h16a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zM6 7h.01M10 7h.01M14 7h.01M18 7h.01M7 10.5h10M9 18l3 3 3-3")
    val ArrowLeft = stroke("M19 12H5M11 6l-6 6 6 6")
    val ArrowRight = stroke("M5 12h14M13 6l6 6-6 6")
    val ArrowUp = stroke("M12 19V5M6 11l6-6 6 6")
    val ArrowDown = stroke("M12 5v14M6 13l6 6 6-6")
    val Enter = stroke("M20 5v6a3 3 0 0 1-3 3H5M10 9l-5 5 5 5")
    val Archive = stroke("M3 5h18v4H3zM5 9v10h14V9M10 13h4")
    val Clip = stroke("M20 11.5 12 19.5a5 5 0 0 1-7-7l8.5-8.5a3.3 3.3 0 0 1 4.7 4.7L9.7 17.2a1.7 1.7 0 0 1-2.4-2.4L15 7")
    val Trash = stroke("M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v6M14 11v6")
    val Stop = stroke("M7 7h10v10H7z")
    val Download = stroke("M12 4v11M7 11l5 5 5-5M5 20h14")
    val User = stroke("M12 4a4 4 0 1 0 0 8a4 4 0 1 0 0-8zM4 21c0-4 4-6 8-6s8 2 8 6")
    val Terminal = stroke("M4 17l6-5-6-5M12 19h8")
    val Grid = stroke("M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h6v6h-6z")
    val Braces = stroke(
        "M8 3H7a2 2 0 0 0-2 2v5a2 2 0 0 1-2 2a2 2 0 0 1 2 2v5a2 2 0 0 0 2 2h1" +
            "M16 3h1a2 2 0 0 1 2 2v5a2 2 0 0 0 2 2a2 2 0 0 0-2 2v5a2 2 0 0 1-2 2h-1",
    )
    val Sliders = stroke("M4 6h9M17 6h3M4 12h3M11 12h9M4 18h11M19 18h1M15 4v4M9 10v4M17 16v4")
    val Edit = stroke("M4 20h4L19 9l-4-4L4 16zM13 7l4 4")
    val File = stroke("M6 3h8l4 4v14H6zM14 3v4h4")
    val Undo = stroke("M9 14L4 9l5-5M4 9h10a6 6 0 0 1 0 12h-3")
    val Redo = stroke("M15 14l5-5-5-5M20 9H10a6 6 0 0 0 0 12h3")
    val Tab = stroke("M3 12h13M11 7l5 5-5 5M20 6v12")
    val Paste = stroke("M9 3h6v4H9zM9 5H6a1 1 0 0 0-1 1v14a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1V6a1 1 0 0 0-1-1h-3")

    // The agents, as in the desktop app: one colour, never the vendor's own.
    val Claude = stroke("M12 4v16M5 8l14 8M19 8l-14 8")
    val Codex = stroke("M12 3l8 4.5v9L12 21l-8-4.5v-9z")
    val Gemini = stroke("M12 3c0 4.5-4.5 9-9 9 4.5 0 9 4.5 9 9 0-4.5 4.5-9 9-9-4.5 0-9-4.5-9-9z")

    /** The dog's head of the brand, a filled shape on its own grid. */
    val Mark: ImageVector = ImageVector.Builder(
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = MARK_VIEWBOX_SIZE,
        viewportHeight = MARK_VIEWBOX_SIZE,
    ).apply {
        addGroup(translationX = -MARK_VIEWBOX_X, translationY = -MARK_VIEWBOX_Y)
        addPath(pathData = addPathNodes(MARK_PATH), fill = SolidColor(Color.Black))
        clearGroup()
    }.build()

    fun of(cli: Cli): ImageVector = when (cli) {
        Cli.CLAUDE -> Claude
        Cli.CODEX -> Codex
        Cli.GEMINI -> Gemini
    }

    private fun builder() = ImageVector.Builder(
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    )

    private fun stroke(d: String): ImageVector = builder().apply {
        addPath(
            pathData = addPathNodes(d),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }.build()

    private fun fill(d: String): ImageVector = builder().apply {
        addPath(
            pathData = addPathNodes(d),
            fill = SolidColor(Color.Black),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineJoin = StrokeJoin.Round,
        )
    }.build()
}
