package dev.argos.spike

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Files on their way to a server or from one. One after the other, over a connection apart
 * from the one the folders are looked at with, so that a long file does not hold that up.
 * They go on when their screen is left. [list] is of the main thread.
 */
object Transfers {
    enum class State { Waiting, Moving, Ready, Failed }

    sealed interface Task {
        /** [source], a file of the phone, into the folder of [Job.path]. */
        class Up(val source: Uri, val replace: Boolean) : Task

        /** Into a file the user made with the phone's own picker. */
        class Save(val target: Uri) : Task

        /** To be shown by another app, or sent with one. */
        class Lend(val share: Boolean) : Task
    }

    class Job(val server: Server, val path: String, val task: Task) {
        val name = Sftp.shown(Sftp.name(path))
        var state by mutableStateOf(State.Waiting)
        var moved by mutableStateOf(0L)
        var total by mutableStateOf<Long?>(null)
        var why by mutableStateOf<String?>(null)

        /** The copy to lend, once it is here. */
        var copy: File? = null

        @Volatile
        internal var stopped = false

        @Volatile
        internal var link: SftpLink? = null
    }

    private class Stopped : IOException()

    /** The file of the phone, and not the server, is what failed. */
    private class Unreadable : IOException()

    val list = mutableStateListOf<Job>()

    /** Goes up with each file that reached a server, for its folder to be looked at again. */
    var arrived by mutableStateOf(0)
        private set

    val busy: Boolean get() = list.any { it.state == State.Waiting || it.state == State.Moving }

    private val line = Executors.newSingleThreadExecutor()
    private val clock = Executors.newSingleThreadScheduledExecutor()

    /** Of the thread of [line]: kept from one file to the next, when they go to the same server. */
    private var link: SftpLink? = null

    private const val COPIES = "/root/.argos/from-servers"
    private const val COPY_KEPT_MS = 24 * 3_600_000L

    fun add(ctx: Context, jobs: List<Job>) {
        val app = ctx.applicationContext
        list += jobs
        KeepAlive.update(app)
        jobs.forEach { job ->
            val way = SftpLinks.way(app, job.server)
            line.execute { run(app, job, way) }
        }
    }

    /** Takes [job] off the list, and stops it if it is on its way: what was half done is removed. */
    fun drop(ctx: Context, job: Job) {
        job.stopped = true
        // It stops by itself at the next piece; a connection that no longer answers has none.
        job.link?.let { clock.schedule({ if (job.link === it) it.close() }, 5, TimeUnit.SECONDS) }
        list -= job
        KeepAlive.update(ctx.applicationContext)
    }

    private fun run(app: Context, job: Job, way: SftpLinks.Way) {
        if (job.stopped) return rest()
        Background.main { job.state = State.Moving }
        val failure = try {
            move(app, job, way)
            null
        } catch (e: Exception) {
            if (e !is Sftp.Refused && e !is Unreadable && e !is Stopped) {
                link?.close()
                link = null
            }
            e
        }
        job.link = null
        Background.main { end(app, job, failure) }
        rest()
    }

    /** Closes the connection when nothing else waits for it. */
    private fun rest() = Background.main {
        if (!busy) {
            line.execute {
                link?.close()
                link = null
            }
        }
    }

    private fun end(app: Context, job: Job, failure: Exception?) {
        when {
            job.stopped -> job.copy?.delete()
            failure != null -> {
                job.why = if (failure is Unreadable) app.getString(R.string.attach_unreadable) else SftpLinks.why(app, failure)
                job.state = State.Failed
            }
            job.task is Task.Lend -> job.state = State.Ready
            else -> {
                list -= job
                if (job.task is Task.Save) Toast.makeText(app, app.getString(R.string.sf_saved, job.name), Toast.LENGTH_SHORT).show()
            }
        }
        if (job.task is Task.Up) arrived++
        KeepAlive.update(app)
    }

    private fun connected(job: Job, way: SftpLinks.Way): SftpLink {
        val held = link?.takeIf { !it.over && way.leads(it) }
        if (held == null) {
            link?.close()
            link = null
        }
        return (held ?: way.open()).also {
            link = it
            job.link = it
        }
    }

    private fun move(app: Context, job: Job, way: SftpLinks.Way) {
        var told = 0L
        val moved = { bytes: Long ->
            if (job.stopped) throw Stopped()
            val now = SystemClock.elapsedRealtime()
            if (now - told > 200) {
                told = now
                Background.main { job.moved = bytes }
            }
        }
        when (val task = job.task) {
            is Task.Up -> {
                val size = size(app, task.source)
                Background.main { job.total = size }
                val source = try {
                    app.contentResolver.openInputStream(task.source)
                } catch (_: Exception) {
                    null
                } ?: throw Unreadable()
                source.use { from -> connected(job, way).use { it.upload(from, job.path, task.replace, moved) } }
            }
            is Task.Save -> try {
                val out = app.contentResolver.openOutputStream(task.target) ?: throw Unreadable()
                out.use { to -> down(job, way, to, moved) }
            } catch (e: Exception) {
                // Half a file, under the name of a whole one.
                runCatching { DocumentsContract.deleteDocument(app.contentResolver, task.target) }
                throw e
            }
            is Task.Lend -> {
                val folder = GuestFiles.file(app, COPIES) ?: throw Unreadable()
                // Another app may still be showing one of a while ago.
                folder.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > COPY_KEPT_MS }?.forEach { it.deleteRecursively() }
                val copy = File(File(folder, UUID.randomUUID().toString().take(8)).apply { mkdirs() }, job.name)
                job.copy = copy
                try {
                    copy.outputStream().use { to -> down(job, way, to, moved) }
                } catch (e: Exception) {
                    copy.parentFile?.deleteRecursively()
                    throw e
                }
            }
        }
    }

    private fun down(job: Job, way: SftpLinks.Way, to: java.io.OutputStream, moved: (Long) -> Unit) = connected(job, way).use { sftp ->
        val size = sftp.stat(job.path).size
        Background.main { job.total = size }
        sftp.download(job.path, to, moved)
    }

    private fun size(ctx: Context, uri: Uri): Long? = try {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null
        }
    } catch (_: Exception) {
        null
    }
}
