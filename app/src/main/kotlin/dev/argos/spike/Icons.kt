package dev.argos.spike

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Line icons on a 24 grid with a 2 px stroke, as in the desktop app. */
object Icons {
    val Conversations = icon {
        moveTo(4f, 5f)
        lineTo(20f, 5f)
        lineTo(20f, 16f)
        lineTo(9f, 16f)
        lineTo(4f, 20f)
        close()
    }
    val Accounts = icon {
        moveTo(8f, 8f)
        arcToRelative(4f, 4f, 0f, true, false, 8f, 0f)
        arcToRelative(4f, 4f, 0f, true, false, -8f, 0f)
        moveTo(4f, 21f)
        curveTo(4f, 17f, 8f, 15f, 12f, 15f)
        curveTo(16f, 15f, 20f, 17f, 20f, 21f)
    }
    val System = icon {
        moveTo(6f, 6f)
        lineTo(18f, 6f)
        lineTo(18f, 18f)
        lineTo(6f, 18f)
        close()
        for (x in listOf(9f, 15f)) {
            moveTo(x, 2f)
            lineTo(x, 6f)
            moveTo(x, 18f)
            lineTo(x, 22f)
            moveTo(2f, x)
            lineTo(6f, x)
            moveTo(18f, x)
            lineTo(22f, x)
        }
    }
    val Back = icon {
        moveTo(15f, 5f)
        lineTo(8f, 12f)
        lineTo(15f, 19f)
    }
    val Close = icon {
        moveTo(6f, 6f)
        lineTo(18f, 18f)
        moveTo(18f, 6f)
        lineTo(6f, 18f)
    }

    private fun icon(shape: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = shape,
            )
        }.build()
}
