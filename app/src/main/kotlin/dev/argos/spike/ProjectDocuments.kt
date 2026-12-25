package dev.argos.spike

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import java.io.File
import java.io.FileNotFoundException

/**
 * The projects as a place in the phone's own file picker and Files app, to take a
 * file from or put one in. Only their folder is shown: neither the accounts' nor
 * the rest of the system. Android alone may call this, for what the user picked.
 */
class ProjectDocuments : DocumentsProvider() {
    override fun onCreate(): Boolean = true

    private fun top(): File = GuestFiles.file(context ?: throw FileNotFoundException(), TOP) ?: throw FileNotFoundException()

    /** An id is the path under the projects' folder; "" is not allowed for one, so that folder is "/". */
    private fun file(id: String): File {
        val top = top()
        val file = File(top, id.trimStart('/')).canonicalFile
        // A link inside a project may lead anywhere: what is outside is not lent.
        if (file != top && !file.path.startsWith(top.path + File.separator)) throw FileNotFoundException(id)
        return file
    }

    private fun id(file: File): String = "/" + file.path.removePrefix(top().path).trimStart('/')

    override fun queryRoots(projection: Array<String>?): Cursor {
        val cursor = MatrixCursor(projection ?: arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY, Root.COLUMN_FLAGS, Root.COLUMN_ICON))
        val ctx = context ?: return cursor
        // Behind the app's lock the files are too.
        if (Settings.appLock.value || !top().isDirectory) return cursor
        cursor.newRow().add(Root.COLUMN_ROOT_ID, "projects").add(Root.COLUMN_DOCUMENT_ID, "/")
            .add(Root.COLUMN_TITLE, ctx.getString(R.string.app_name)).add(Root.COLUMN_SUMMARY, ctx.getString(R.string.nav_projects))
            .add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_CREATE or Root.FLAG_SUPPORTS_IS_CHILD or Root.FLAG_LOCAL_ONLY)
            .add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
        return cursor
    }

    private fun locked() {
        if (Settings.appLock.value) throw FileNotFoundException()
    }

    private fun MatrixCursor.show(file: File) {
        val folder = file.isDirectory
        newRow().add(Document.COLUMN_DOCUMENT_ID, id(file)).add(Document.COLUMN_DISPLAY_NAME, file.name)
            .add(Document.COLUMN_MIME_TYPE, if (folder) Document.MIME_TYPE_DIR else GuestFiles.type(file.name))
            .add(Document.COLUMN_SIZE, if (folder) null else file.length()).add(Document.COLUMN_LAST_MODIFIED, file.lastModified())
            .add(Document.COLUMN_FLAGS, if (folder) Document.FLAG_DIR_SUPPORTS_CREATE else Document.FLAG_SUPPORTS_WRITE)
    }

    private fun columns(asked: Array<String>?) = asked ?: arrayOf(
        Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS,
    )

    override fun queryDocument(documentId: String, projection: Array<String>?): Cursor {
        locked()
        val file = file(documentId)
        if (!file.exists()) throw FileNotFoundException(documentId)
        return MatrixCursor(columns(projection)).apply { show(file) }
    }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<String>?, sortOrder: String?): Cursor {
        locked()
        val cursor = MatrixCursor(columns(projection))
        file(parentDocumentId).listFiles().orEmpty().filter { !it.name.startsWith(".l2s.") }.forEach { child ->
            // Shown by its own place, and only if that is inside.
            try {
                cursor.show(file(id(child)))
            } catch (_: FileNotFoundException) {
            }
        }
        return cursor
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean = try {
        val parent = file(parentDocumentId)
        val child = file(documentId)
        child == parent || child.path.startsWith(parent.path + File.separator)
    } catch (_: Exception) {
        false
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        locked()
        return ParcelFileDescriptor.open(file(documentId), ParcelFileDescriptor.parseMode(mode))
    }

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        locked()
        val parent = file(parentDocumentId)
        val name = displayName.replace('/', '-').trim().ifEmpty { "file" }
        if (name == "." || name == "..") throw FileNotFoundException(name)
        var target = File(parent, name)
        var n = 2
        val stem = name.substringBeforeLast('.', name)
        val ending = name.removePrefix(stem)
        while (target.exists()) target = File(parent, "$stem-${n++}$ending")
        val made = if (mimeType == Document.MIME_TYPE_DIR) target.mkdir() else target.createNewFile()
        if (!made) throw FileNotFoundException(name)
        return id(target)
    }

    private companion object {
        const val TOP = "/root/projects"
    }
}
