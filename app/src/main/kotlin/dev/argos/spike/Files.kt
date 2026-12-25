package dev.argos.spike

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.FileNotFoundException

/**
 * The files of the Linux environment, seen from Android. They are plain files
 * in the app's own storage, under the guest's root, so a file is brought in by
 * copying it there and handed out through [FilesProvider].
 */
object GuestFiles {
    private fun root(ctx: Context) = File(ctx.filesDir, "rootfs")

    /** The file on the phone behind a path of the guest, or null for a path that leaves the guest. */
    fun file(ctx: Context, guestPath: String): File? {
        val root = root(ctx).canonicalFile
        val file = File(root, guestPath.trimStart('/')).canonicalFile
        return file.takeIf { it == root || it.path.startsWith(root.path + File.separator) }
    }

    /** What is in a folder of the guest: folders first, then files, by name. */
    fun list(ctx: Context, guestPath: String): List<File> {
        val all = file(ctx, guestPath)?.listFiles() ?: return emptyList()
        // proot keeps hard links as files of its own with this prefix; they are not the user's.
        return all.filter { !it.name.startsWith(".l2s.") }
            .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
    }

    /**
     * Copies what [source] points at into [guestFolder] and returns its path in
     * the guest, or null when it could not be read. Call off the main thread.
     */
    fun bringIn(ctx: Context, source: Uri, guestFolder: String): String? {
        val folder = file(ctx, guestFolder) ?: return null
        return try {
            var name = "file"
            ctx.contentResolver.query(source, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) name = cursor.getString(0)
            }
            if ('.' !in name) {
                MimeTypeMap.getSingleton().getExtensionFromMimeType(ctx.contentResolver.getType(source))
                    ?.let { name = "$name.$it" }
            }
            // A name that is one plain word, so the path can be typed into a terminal as it is.
            val clean = name.map { if (it.isLetterOrDigit() || it in "._-") it else '-' }.joinToString("").trim('-', '.')
                .ifEmpty { "file" }
            folder.mkdirs()
            var target = File(folder, clean)
            var n = 2
            val stem = clean.substringBeforeLast('.')
            val ending = if ('.' in clean) "." + clean.substringAfterLast('.') else ""
            while (target.exists()) target = File(folder, stem + "-" + n++ + ending)
            val input = ctx.contentResolver.openInputStream(source) ?: return null
            input.use { from -> target.outputStream().use { to -> from.copyTo(to) } }
            guestFolder.trimEnd('/') + "/" + target.name
        } catch (e: Exception) {
            SpikeApp.recordFailure(ctx, "Could not bring a file in", e)
            null
        }
    }

    fun type(name: String): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "*/*"

    private fun uri(ctx: Context, file: File): Uri = Uri.Builder().scheme("content")
        .authority(ctx.packageName + ".files")
        .path(file.path.removePrefix(root(ctx).canonicalPath))
        .build()

    /** Opens the file in whatever app of the phone takes its kind; false when none does. */
    fun open(ctx: Context, file: File): Boolean = start(
        ctx,
        Intent(Intent.ACTION_VIEW).setDataAndType(uri(ctx, file), type(file.name)),
    )

    fun share(ctx: Context, file: File): Boolean = start(
        ctx,
        Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType(type(file.name)).putExtra(Intent.EXTRA_STREAM, uri(ctx, file))
                // The grant travels with the clip, not with the extra.
                .apply { clipData = ClipData.newRawUri(null, uri(ctx, file)) }
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            null,
        ).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(ctx, AppActivity::class.java))),
    )

    private fun start(ctx: Context, intent: Intent): Boolean = try {
        ctx.startActivity(intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}

/**
 * Lends one file of the guest to another app, to read, for as long as that app
 * shows it. Not exported: an app only gets a file the user opened or shared.
 */
class FilesProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    private fun file(uri: Uri): File {
        val ctx = context ?: throw FileNotFoundException()
        val file = GuestFiles.file(ctx, uri.path.orEmpty())
        if (file == null || !file.isFile) throw FileNotFoundException(uri.path)
        return file
    }

    override fun getType(uri: Uri): String = GuestFiles.type(uri.lastPathSegment.orEmpty())

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY)

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val file = file(uri)
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns).apply {
            addRow(
                columns.map {
                    when (it) {
                        OpenableColumns.DISPLAY_NAME -> file.name
                        OpenableColumns.SIZE -> file.length()
                        else -> null
                    }
                },
            )
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
}

private fun size(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
}

/** The most of a file that is read into the app; a longer one opens in another. */
private const val READABLE = 512 * 1024

/** The text of a file, or null for one that is not text or is too long. */
internal fun readable(file: File): String? {
    if (!file.isFile || file.length() > READABLE) return null
    val bytes = try {
        file.readBytes()
    } catch (_: Exception) {
        return null
    }
    // As git tells them apart: what is not text has a zero near its start.
    if (bytes.take(8000).any { it == 0.toByte() }) return null
    return bytes.toString(Charsets.UTF_8)
}

@Composable
fun ReadScreen(path: String) {
    val context = LocalContext.current
    val host = LocalHost.current
    val file = remember(path) { GuestFiles.file(context, path) }
    val text = remember(path) { file?.let(::readable) }
    TopBar(path.substringAfterLast('/'), onBack = { Nav.pop() }) {
        if (text != null) IconBtn(Icons.Copy, stringResource(R.string.action_copy)) { host.copy(text) }
        if (file != null) IconBtn(Icons.Send, stringResource(R.string.files_share)) { GuestFiles.share(context, file) }
    }
    if (text == null) EmptyState(stringResource(R.string.files_gone)) else TextLines(text.trimEnd('\n').lines(), diff = false)
}

/** A folder of a project: its folders and texts open here, its other files in the phone's own apps. */
@Composable
fun FilesScreen(project: Project, sub: String) {
    val c = LocalArgos.current
    val context = LocalContext.current
    val path = project.path + sub
    var failed by remember { mutableStateOf<String?>(null) }
    val entries = remember(path) { GuestFiles.list(context, path) }

    TopBar(
        if (sub.isEmpty()) stringResource(R.string.files_title) else sub.substringAfterLast('/'),
        onBack = { Nav.pop() },
        chip = project.shortPath + sub,
    )
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (entries.isEmpty()) EmptyState(stringResource(R.string.files_none))
        failed?.let { Helper(stringResource(R.string.files_no_app, it), Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) }
        entries.forEachIndexed { index, file ->
            if (file.isDirectory) {
                ListRow(
                    file.name,
                    divider = index < entries.size - 1,
                    leading = { Icon(Icons.Projects, null, tint = c.text2, modifier = Modifier.size(18.dp)) },
                    trailing = { Icon(Icons.ChevronRight, null, tint = c.text2, modifier = Modifier.size(18.dp)) },
                ) { Nav.push(Route.Files(project.id, sub + "/" + file.name)) }
            } else {
                ListRow(
                    file.name,
                    subtitle = size(file.length()),
                    meta = ago(file.lastModified()),
                    divider = index < entries.size - 1,
                    trailing = {
                        IconBtn(Icons.Send, stringResource(R.string.files_share)) { GuestFiles.share(context, file) }
                    },
                ) {
                    if (readable(file) != null) {
                        failed = null
                        Nav.push(Route.Read(path + "/" + file.name))
                    } else {
                        failed = if (GuestFiles.open(context, file)) null else file.name
                    }
                }
            }
        }
        Spacer(Modifier.height(28.dp))
    }
}
