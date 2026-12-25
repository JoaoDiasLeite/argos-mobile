package dev.argos.spike

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream

/**
 * What a backup lists: the projects, the conversations and the servers. Accounts,
 * passwords and the phone's SSH key are never in it, so it can be kept anywhere
 * the user would keep the texts themselves.
 */
class BackupLists(
    val projects: List<Project>,
    val chats: List<ChatRecord>,
    val servers: List<Server>,
    val logins: List<SharedLogin> = emptyList(),
    val groups: List<ServerGroup> = emptyList(),
    val tasks: List<Task> = emptyList(),
) {
    fun write(): String = JSONObject()
        .put("format", FORMAT)
        .put("version", VERSION)
        .put(
            "projects",
            array(projects) { put("id", it.id).put("name", it.name).put("path", it.path).put("lastUsed", it.lastUsed) },
        )
        .put(
            "chats",
            array(chats) {
                put("id", it.id).put("title", it.title).put("cli", it.cliId).put("account", it.accountId)
                    .put("project", it.projectId).put("lastUsed", it.lastUsed).put("tags", JSONArray(it.tags))
            },
        )
        .put(
            "servers",
            JSONArray().also { all -> servers.forEach { all.put(ServerText.write(it)) } },
        )
        .put("tasks", JSONArray(Tasks.write(tasks)))
        .put("logins", JSONArray().also { all -> logins.forEach { all.put(ServerText.write(it)) } })
        .put("groups", JSONArray().also { all -> groups.forEach { all.put(ServerText.write(it)) } })
        .toString()

    companion object {
        private const val FORMAT = "argos-android-backup"
        private const val VERSION = 1
        private val PATH = Regex("/root/projects/[a-z0-9-]{1,200}")
        private const val GENERAL_PATH = "/root/work"

        private fun <T> array(items: List<T>, fill: JSONObject.(T) -> JSONObject) =
            JSONArray().also { array -> items.forEach { array.put(JSONObject().fill(it)) } }

        private fun JSONObject.each(key: String): List<JSONObject> =
            optJSONArray(key)?.let { array -> (0 until array.length()).mapNotNull(array::optJSONObject) }.orEmpty()

        /** One line, as a name is drawn. */
        private fun JSONObject.name(key: String) = optString(key).filter { !it.isISOControl() }.trim().take(80)

        /**
         * The lists of a backup, or null when [text] is none. The file may have been written
         * by anyone: ids and paths end up in file names and on command lines, so an entry with
         * one that Argos would not have made is left out.
         */
        fun read(text: String): BackupLists? = try {
            val json = JSONObject(text)
            if (json.optString("format") != FORMAT || json.optInt("version") != VERSION) null else from(json)
        } catch (_: Exception) {
            null
        }

        private fun from(json: JSONObject): BackupLists {
            val projects = json.each("projects").mapNotNull { o ->
                val id = o.optString("id")
                val path = o.optString("path")
                val good = if (id == Projects.GENERAL_ID) path == GENERAL_PATH else BackupFile.CHAT_ID.matches(id) && PATH.matches(path)
                if (!good) null else Project(id, o.name("name").ifEmpty { path.substringAfterLast('/') }, path, o.optLong("lastUsed"))
            }.distinctBy { it.id }.distinctBy { it.path }
            val chats = json.each("chats").mapNotNull { o ->
                val id = o.optString("id")
                val cli = Cli.byId(o.optString("cli"))
                val project = o.optString("project")
                if (!BackupFile.CHAT_ID.matches(id) || cli == null || projects.none { it.id == project }) {
                    null
                } else {
                    val tags = o.optJSONArray("tags")?.let { all -> (0 until all.length()).map(all::optString) }.orEmpty()
                    ChatRecord(
                        id, o.name("title"), cli.id, o.optString("account"), project, o.optLong("lastUsed"),
                        chat = true, tags = Tags.clean(tags),
                    )
                }
            }.distinctBy { it.id }
            val servers = json.each("servers").mapNotNull(ServerText::server).distinctBy { it.id }
            val logins = json.each("logins").mapNotNull(ServerText::login).distinctBy { it.id }
            val groups = json.each("groups").mapNotNull(ServerText::group).distinctBy { it.id }
            val tasks = Tasks.read(json.optJSONArray("tasks")?.toString()).filter { BackupFile.CHAT_ID.matches(it.id) }.distinctBy { it.id }
            return BackupLists(projects, chats, servers, logins, groups, tasks)
        }
    }
}

/** Makes a backup file and puts one back. See [BackupFile] for the file itself. */
object Backup {
    class Found(val uri: Uri, val lists: BackupLists, val passphrase: String? = null)

    /** How the last one ended, for one message. */
    sealed interface End {
        data class Made(val files: Int, val unread: Int) : End
        data class PutBack(val chats: Int, val files: Int, val left: Int) : End
        data object NotMade : End
        data object NotPutBack : End
        data object NoBackup : End
    }

    var busy by mutableStateOf(false)
        private set

    /** A file read and waiting for a yes. */
    var found by mutableStateOf<Found?>(null)
    var end by mutableStateOf<End?>(null)

    /** Asked for in the sheet, before the phone asks where to save. */
    var withFiles = true

    /** What to close the next backup with; null leaves it open to anyone who has the file. */
    var passphrase: String? = null

    /** A file closed with a passphrase, waiting for it. */
    var closed by mutableStateOf<Uri?>(null)

    /** The passphrase given last did not open it. */
    var wrong by mutableStateOf(false)

    fun fileName(): String = "argos-" + java.time.LocalDate.now() + if (passphrase == null) ".tar.gz" else ".tar.gz.sealed"

    /** One thing at a time, off the main thread, with the app kept alive until it ends. */
    private fun work(app: Context, failed: End, block: () -> End?) {
        if (busy) return
        busy = true
        end = null
        KeepAlive.update(app)
        Background.net.execute {
            val result = try {
                block()
            } catch (e: Exception) {
                SpikeApp.recordFailure(app, "Backup", e)
                failed
            }
            Background.main {
                busy = false
                end = result
                KeepAlive.update(app)
            }
        }
    }

    /** For the automatic one, which has no screen: false while another is at work. Main thread, as [finish]. */
    internal fun begin(): Boolean {
        if (busy) return false
        busy = true
        return true
    }

    internal fun finish() {
        busy = false
    }

    /** Writes a backup into [target]. Off the main thread. */
    internal fun save(app: Context, target: Uri, withFiles: Boolean, secret: String?, stop: () -> Boolean = { false }): BackupFile.Written {
        // A chat in a terminal is all in its CLI's own memory, which stays behind with its account.
        val chats = History.list.toList().filter { it.chat }
        val lists = BackupLists(Projects.list.toList(), chats, Servers.list.toList(), Servers.logins.toList(), Servers.groups.toList(), Tasks.list.toList())
        val folders = if (withFiles) lists.projects.map { it.path } else emptyList()
        val copies = chats.map { File(Chats.folder(app), "${it.id}.json") }.filter { it.isFile }
        val out = app.contentResolver.openOutputStream(target) ?: throw java.io.IOException("no output")
        val told = object : java.io.FilterOutputStream(out) {
            override fun write(b: ByteArray, off: Int, len: Int) {
                if (stop()) throw java.io.InterruptedIOException("stopped")
                out.write(b, off, len)
            }
        }
        return told.use {
            BackupFile.write(if (secret == null) it else SealedFile.writer(it, secret), lists.write(), copies, Guest(app).rootfs, folders)
        }
    }

    fun make(ctx: Context, target: Uri) {
        val app = ctx.applicationContext
        val files = withFiles
        val secret = passphrase
        passphrase = null
        work(app, End.NotMade) {
            try {
                val written = save(app, target, files, secret)
                End.Made(written.files, written.unread)
            } catch (e: Exception) {
                // Half a backup must not be taken for one.
                try {
                    DocumentsContract.deleteDocument(app.contentResolver, target)
                } catch (_: Exception) {
                }
                throw e
            }
        }
    }

    private fun open(app: Context, source: Uri, passphrase: String? = null): InputStream {
        val input = app.contentResolver.openInputStream(source) ?: throw java.io.IOException("no input")
        return try {
            if (passphrase == null) input else SealedFile.reader(input, passphrase)
        } catch (e: Exception) {
            input.close()
            throw e
        }
    }

    fun look(ctx: Context, source: Uri, passphrase: String? = null) {
        val app = ctx.applicationContext
        wrong = false
        work(app, End.NoBackup) {
            if (passphrase == null && open(app, source).use { SealedFile.marked(SealedFile.head(it)) }) {
                Background.main { closed = source }
                return@work null
            }
            val lists = try {
                // One byte first: the passphrase is told from a file that is no backup.
                if (passphrase != null) open(app, source, passphrase).use { it.read() }
                open(app, source, passphrase).use { BackupFile.lists(it) }?.let(BackupLists::read)
            } catch (_: SealedFile.WrongPassphrase) {
                Background.main { wrong = true }
                return@work null
            }
            if (lists != null) Background.main { found = Found(source, lists, passphrase) }
            Background.main { closed = null }
            if (lists == null) End.NoBackup else null
        }
    }

    /** Adds what the backup has and the phone has not. What is on the phone stays as it is. */
    fun putBack(ctx: Context, what: Found) {
        val app = ctx.applicationContext
        found = null
        if (busy) return
        val lists = what.lists
        // The same folder is the same project, whatever its id was on the other phone.
        val projects = lists.projects.associate { it.id to Projects.restore(app, it) }
        Servers.bringIn(
            app,
            lists.servers.filter { Servers.byId(it.id) == null },
            lists.logins.filter { login -> Servers.logins.none { it.id == login.id } },
            lists.groups.filter { group -> Servers.groups.none { it.id == group.id } },
        )
        lists.tasks.filter { task -> Tasks.list.none { it.id == task.id } }.forEach { Tasks.put(app, it) }
        val chats = History.restore(app, lists.chats.map { it.copy(projectId = projects.getValue(it.projectId).id) })
        work(app, End.NotPutBack) {
            val done = open(app, what.uri, what.passphrase).use {
                BackupFile.restore(it, Chats.folder(app), chats, Guest(app).rootfs, lists.projects.map { project -> project.path })
            }
            End.PutBack(done.chats, done.files, done.left)
        }
    }
}
