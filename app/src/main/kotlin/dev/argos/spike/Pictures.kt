package dev.argos.spike

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The pictures an answer points at. Only files of the Linux environment are drawn:
 * a picture of the web would be asked for the moment the answer is, with whatever its
 * address was made to carry, so it stays a link for the user to open.
 */
object Pictures {
    /** The longest side drawn, in pixels. More only takes memory. */
    private const val SIDE = 1600
    private const val BYTES_LIMIT = 40L * 1024 * 1024

    /** The path in the guest of a picture an answer names, from the project's [folder]; null for an address. */
    fun path(folder: String, target: String): String? {
        val plain = target.removePrefix("file://")
        if (plain.isBlank() || "://" in plain || plain.startsWith("//") || plain.startsWith("data:")) return null
        val clean = unescape(plain)
        return if (clean.startsWith("/")) clean else "$folder/${clean.removePrefix("./")}"
    }

    /** "%20" and the like. What is not an escape stays as it is. */
    private fun unescape(text: String): String = try {
        java.net.URLDecoder.decode(text.replace("+", "%2B"), "UTF-8")
    } catch (_: IllegalArgumentException) {
        text
    }

    /** By how much to shrink a picture of these sides: a power of two, as the decoder wants it. */
    fun shrink(width: Int, height: Int, side: Int = SIDE): Int {
        var by = 1
        while (maxOf(width, height) / (by * 2) >= side) by *= 2
        return by
    }

    /** Off the main thread. Null for what is no picture. */
    fun read(file: File): Bitmap? {
        if (!file.isFile || file.length() > BYTES_LIMIT) return null
        return try {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, options)
            if (options.outWidth <= 0 || options.outHeight <= 0) return null
            options.inSampleSize = shrink(options.outWidth, options.outHeight)
            options.inJustDecodeBounds = false
            BitmapFactory.decodeFile(file.path, options)
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }
}

/** A picture of an answer, or its name where it cannot be drawn. A tap opens it in the phone's own app. */
@Composable
fun PictureView(folder: String?, picture: Markdown.Block.Picture) {
    val c = LocalArgos.current
    val context = LocalContext.current
    val file = remember(folder, picture.target) {
        folder?.let { Pictures.path(it, picture.target) }?.let { GuestFiles.file(context, it) }
    }
    var drawn by remember(file) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(file) {
        if (file != null) drawn = withContext(Dispatchers.IO) { Pictures.read(file)?.asImageBitmap() }
    }
    val bitmap = drawn
    if (bitmap == null) {
        val name = picture.target.substringAfterLast('/')
        Text(
            if (picture.label.isBlank() || picture.label == name) picture.target else "${picture.label} (${picture.target})",
            color = c.text2,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
        return
    }
    Column {
        Image(
            bitmap,
            contentDescription = picture.label.ifBlank { picture.target.substringAfterLast('/') },
            contentScale = ContentScale.Inside,
            modifier = Modifier
                .heightIn(max = 360.dp)
                .clip(SurfaceShape)
                .clickable { file?.let { GuestFiles.open(context, it) } },
        )
        if (picture.label.isNotBlank()) Helper(picture.label, Modifier.padding(top = 4.dp))
    }
}
