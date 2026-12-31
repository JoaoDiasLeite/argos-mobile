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
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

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

/** The bytes of a file, or null for one that is not text or is too long. */
internal fun readable(file: File): ByteArray? {
    if (!file.isFile || file.length() > READABLE) return null
    return try {
        file.readBytes().takeUnless(PlainText::isBinary)
    } catch (_: Exception) {
        null
    }
}

/** A text file of the guest, for [TextScreen]. */
class GuestText(private val ctx: Context, private val path: String) : TextSource {
    override val id = "guest:$path"
    override val name = path.substringAfterLast('/')
    override val chip: String? = null

    override fun load(then: (TextSource.Loaded) -> Unit) = Background.files.execute {
        val bytes = GuestFiles.file(ctx, path)?.let(::readable)
        val end = if (bytes == null) TextSource.Loaded.Failed() else TextSource.Loaded.Found(bytes, stamp(bytes))
        Background.main { then(end) }
    }

    override fun save(bytes: ByteArray, seen: String?, then: (TextSource.Saved) -> Unit) = Background.files.execute {
        val end = GuestFiles.file(ctx, path)?.let { put(it, bytes, seen) } ?: TextSource.Saved.Failed()
        Background.main { then(end) }
    }

    internal companion object {
        /** All of what it holds, not its time: a CLI may write twice in the same second. */
        fun stamp(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        /**
         * Writes a file beside [file] and puts it in its place: with no room left, or
         * the app closed half way, the old one is still whole. What may be done with
         * it (to run it, above all) stays as it was.
         */
        fun put(file: File, bytes: ByteArray, seen: String?): TextSource.Saved {
            var part: File? = null
            return try {
                val there = file.isFile
                if (seen != null && (!there || stamp(file.readBytes()) != seen)) return TextSource.Saved.Changed
                if (there && !file.canWrite()) return TextSource.Saved.Failed()
                part = File.createTempFile(".argos-", null, file.parentFile)
                part.outputStream().use {
                    it.write(bytes)
                    it.fd.sync()
                }
                if (there) Files.setPosixFilePermissions(part.toPath(), Files.getPosixFilePermissions(file.toPath()))
                Files.move(part.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE)
                TextSource.Saved.Done(stamp(bytes))
            } catch (e: Exception) {
                part?.delete()
                TextSource.Saved.Failed(e.message)
            }
        }
    }
}

@Composable
fun ReadScreen(path: String) {
    val context = LocalContext.current
    val source = remember(path) { GuestText(context.applicationContext, path) }
    TextScreen(source, onShare = { GuestFiles.file(context, path)?.let { GuestFiles.share(context, it) } })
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
