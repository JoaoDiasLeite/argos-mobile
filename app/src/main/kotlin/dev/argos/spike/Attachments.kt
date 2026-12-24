package dev.argos.spike

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A file of the phone chosen for a message, before it is copied into a project. */
data class Attached(val uri: Uri, val name: String)

object Attachments {
    /** Where the files brought into a project go: hidden, and inside it, where its CLI may read. */
    fun folder(projectPath: String) = "$projectPath/.argos/attachments"

    /** The message with its files: their paths, one per line, which is how a CLI is pointed at a file. */
    fun message(text: String, paths: List<String>): String =
        (listOf(text.trim()).filter { it.isNotEmpty() } + paths.joinToString("\n")).joinToString("\n\n").trim()

    fun name(ctx: Context, uri: Uri): String = try {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
        }
    } catch (_: Exception) {
        null
    } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"

    /** Copies [files] into [projectPath], off the main thread, and answers there: their paths, or the names that failed. */
    fun bringIn(ctx: Context, files: List<Uri>, projectPath: String, then: (paths: List<String>, failed: Int) -> Unit) {
        val app = ctx.applicationContext
        // Not the queue of the guest's commands: an account check there may take its time.
        Background.net.execute {
            val paths = files.mapNotNull { GuestFiles.bringIn(app, it, folder(projectPath)) }
            Background.main { then(paths, files.size - paths.size) }
        }
    }
}

/** What another app shared with Argos. It waits in the box of Home until a chat starts with it. */
object Shared {
    var text by mutableStateOf<String?>(null)
    val files = mutableStateListOf<Attached>()

    /** Takes what a share brought; false when [intent] is not one. */
    fun take(ctx: Context, intent: Intent): Boolean {
        if (intent.action != Intent.ACTION_SEND && intent.action != Intent.ACTION_SEND_MULTIPLE) return false
        val streams = streams(intent)
        val body = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
        // A browser sends the page's title as the subject and its address as the text.
        val whole = if (subject.isEmpty() || subject in body) body else "$subject\n$body".trim()
        if (whole.isNotEmpty()) text = whole
        files.clear()
        files += streams.filter { lent(ctx, it) }.map { Attached(it, Attachments.name(ctx, it)) }
        return true
    }

    /** Another app wrote these: what is not an address where one should be is left out. */
    @Suppress("DEPRECATION")
    private fun streams(intent: Intent): List<Uri> = try {
        if (intent.action == Intent.ACTION_SEND) {
            listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        } else {
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty().filterNotNull()
        }
    } catch (_: RuntimeException) {
        emptyList()
    }

    /**
     * Whether the file is one the other app lends. Argos opens it with its own rights, so an
     * address of a file of Argos itself, which the other app could not read, is not taken.
     */
    private fun lent(ctx: Context, uri: Uri): Boolean =
        uri.scheme == "content" && uri.authority?.substringAfterLast('@')?.startsWith(ctx.packageName + ".") == false
}

/** The files chosen for a message, each with a cross that leaves it out. */
@Composable
fun FileChips(names: List<String>, modifier: Modifier = Modifier, onRemove: (Int) -> Unit) {
    val c = LocalArgos.current
    if (names.isEmpty()) return
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        names.forEachIndexed { index, name ->
            Row(
                Modifier.background(c.bg2, ControlShape).border(1.dp, c.border, ControlShape).padding(start = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Clip, null, tint = c.text2, modifier = Modifier.size(14.dp))
                Text(
                    name,
                    color = c.text0,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 6.dp).widthIn(max = 180.dp),
                )
                IconBtn(Icons.Close, stringResource(R.string.attach_remove, name), tint = c.text2) { onRemove(index) }
            }
        }
    }
}
