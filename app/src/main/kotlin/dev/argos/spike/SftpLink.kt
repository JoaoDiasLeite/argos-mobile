package dev.argos.spike

import android.content.Context
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

/**
 * A sign-in on a server that stays open for its files. ssh runs in a terminal of its own, as
 * [RemoteRun] has it, because that is where it asks for a password; the files themselves go
 * through two named pipes beside it, for a terminal would change their bytes.
 *
 * Both pipes are opened here to read and to write, so that opening never waits for ssh. The
 * price is that its end does not close them: [over] says it instead.
 */
class SftpLink private constructor(ctx: Context, server: Server, val line: String) {
    /** No connection, for the reason in [end]. */
    class Broken(val end: RemoteRun.End) : IOException()

    /** The server signs in, but has its file service turned off. */
    class NotOffered : IOException()

    private val folder = checkNotNull(GuestFiles.file(ctx, FOLDER)).apply { mkdirs() }
    private val name = UUID.randomUUID().toString()
    private val pipes = listOf("in", "out").map { File(folder, "$name.$it") }
    private val toServer: FileDescriptor
    private val fromServer: FileDescriptor

    /** ssh ended, and nothing more comes. */
    @Volatile
    var over = false
        private set

    @Volatile
    private var closing = false

    @Volatile
    private var stuck = false

    /** How long without a byte is too long. Longer at first than ssh takes to give up by itself. */
    @Volatile
    private var patience = 60_000L
    private val watch = SshWatch()
    private val said = StringBuffer()
    private var status = 0
    private val moving = Any()
    private val tender: Thread
    private val sftp: Sftp

    init {
        val opened = mutableListOf<FileDescriptor>()
        try {
            pipes.forEach { Os.mkfifo(it.path, OsConstants.S_IRUSR or OsConstants.S_IWUSR) }
            pipes.forEach { opened += Os.open(it.path, OsConstants.O_RDWR or OsConstants.O_NONBLOCK or OsConstants.O_CLOEXEC, 0) }
        } catch (e: ErrnoException) {
            opened.forEach { runCatching { Os.close(it) } }
            pipes.forEach { it.delete() }
            throw IOException(e)
        }
        toServer = opened[0]
        fromServer = opened[1]
        val guest = Guest(ctx)
        val argv = guest.argv("$line < $FOLDER/$name.in > $FOLDER/$name.out")
        val env = guest.env(mapOf("SHELL" to "/bin/bash")).map { (k, v) -> "$k=$v" }
        val started = Pty.spawn(argv.toTypedArray(), env.toTypedArray(), 24, 200)
        tender = thread(name = "sftp") { tend(ctx, server, started[0], started[1]) }
        sftp = try {
            synchronized(moving) { Sftp(FromServer(), ToServer()) }
        } catch (e: IOException) {
            // Whether ssh ended by itself is told by what it left, once it is gone.
            val ended = over
            closing = true
            tender.join(5000)
            throw reason(e, ended)
        }
        patience = 120_000L
    }

    private fun reason(e: IOException, ended: Boolean): IOException {
        val problem = watch.problem(status)
        return when {
            stuck || problem == SshWatch.Problem.NotTrusted -> Broken(RemoteRun.End.InTerminal)
            e is Sftp.Garbled -> e
            "subsystem request failed" in said -> NotOffered()
            ended -> Broken(RemoteRun.End.Broken(problem))
            else -> Broken(RemoteRun.End.Broken(SshWatch.Problem.Timeout))
        }
    }

    /** Reads ssh's own terminal to its end, answers its password there, and clears up after it. */
    private fun tend(ctx: Context, server: Server, fd: Int, pid: Int) {
        ParcelFileDescriptor.adoptFd(fd).use { master ->
            val out = FileOutputStream(master.fileDescriptor)
            val responder = RemoteRun.responder(ctx, server, { out.write(it.toByteArray()) }) {
                stuck = true
                closing = true
            }
            val input = FileInputStream(master.fileDescriptor)
            val buffer = ByteArray(4096)
            try {
                while (!closing) {
                    if (!wait(master.fileDescriptor, OsConstants.POLLIN)) continue
                    val n = input.read(buffer)
                    if (n < 0) break
                    val piece = String(buffer, 0, n, Charsets.UTF_8)
                    if (said.length < 16_000) said.append(piece)
                    responder.output(piece)
                    watch.output(piece)
                }
            } catch (_: IOException) {
                // The end of the program, as a pty says it.
            }
            if (closing) android.os.Process.killProcess(pid)
        }
        status = Pty.waitFor(pid)
        over = true
        // Not while they are being read: another file could take their number.
        synchronized(moving) {
            runCatching { Os.close(toServer) }
            runCatching { Os.close(fromServer) }
        }
        pipes.forEach { it.delete() }
    }

    /** Off the main thread; one at a time. */
    fun <T> use(what: (Sftp) -> T): T = synchronized(moving) {
        if (over || closing) throw IOException("closed")
        what(sftp)
    }

    /** Ends it, also under what is being done with it: that fails within half a second. */
    fun close() {
        closing = true
    }

    private inner class FromServer : InputStream() {
        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int = move(fromServer, OsConstants.POLLIN) { Os.read(fromServer, b, off, len) }
    }

    private inner class ToServer : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, off: Int, len: Int) {
            var at = 0
            while (at < len) {
                val n = move(toServer, OsConstants.POLLOUT) { Os.write(toServer, b, off + at, len - at) }
                if (n < 0) throw IOException("closed")
                at += n
            }
        }
    }

    /** Tries until something moves. -1 once ssh is over and nothing is left. */
    private fun move(fd: FileDescriptor, event: Int, attempt: () -> Int): Int {
        val since = SystemClock.elapsedRealtime()
        while (true) {
            if (closing) throw IOException("closed")
            // Read before the attempt: what ssh wrote last is still there after its end.
            val last = over
            val n = try {
                attempt()
            } catch (e: ErrnoException) {
                if (e.errno != OsConstants.EAGAIN && e.errno != OsConstants.EINTR) throw IOException(e)
                0
            }
            if (n > 0) return n
            if (last) return -1
            if (SystemClock.elapsedRealtime() - since > patience) {
                closing = true
                throw IOException("no answer")
            }
            wait(fd, event)
        }
    }

    companion object {
        private const val FOLDER = "/root/.argos/links"

        /** What a process of the app that was ended left behind. */
        private val cleared = ConcurrentHashMap<String, Boolean>()

        /** Waits half a second at most. */
        private fun wait(fd: FileDescriptor, event: Int): Boolean {
            val poll = StructPollfd().apply {
                this.fd = fd
                events = event.toShort()
            }
            return try {
                Os.poll(arrayOf(poll), 500) > 0
            } catch (e: ErrnoException) {
                if (e.errno != OsConstants.EINTR) throw IOException(e)
                false
            }
        }

        /** Signs in on [server] with [line], which was made on the main thread. Off it. */
        fun open(ctx: Context, server: Server, line: String): SftpLink {
            cleared.computeIfAbsent(FOLDER) {
                GuestFiles.file(ctx, it)?.listFiles()?.forEach(File::delete)
                true
            }
            return SftpLink(ctx, server, line)
        }
    }
}

/** The connections open for looking at files, one for each server, each closed after a minute of no use. */
object SftpLinks {
    /** A server with the way to it as it was when asked, on the main thread. */
    class Way(private val app: Context, private val server: Server, private val line: String?) {
        val id: String get() = server.id
        fun leads(link: SftpLink) = link.line == line
        fun open(): SftpLink = SftpLink.open(app, server, line ?: throw SftpLink.Broken(RemoteRun.End.Broken(null)))
    }

    private class Slot {
        val lock = ReentrantLock()
        var link: SftpLink? = null
        var usedAt = 0L
    }

    private const val IDLE_MS = 60_000L
    private val slots = ConcurrentHashMap<String, Slot>()
    private val threads: ExecutorService = Executors.newCachedThreadPool()
    private val clock: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()

    /** Call on the main thread, where the servers are changed. */
    fun way(ctx: Context, server: Server) = Way(ctx.applicationContext, server, Servers.sshFiles(server))

    /**
     * Does [what] on the server, off the main thread, and answers on it. [again]: it only looks, so
     * it may be done a second time when the connection turns out to have been lost meanwhile.
     */
    fun <T> ask(ctx: Context, server: Server, again: Boolean, what: (Sftp) -> T, then: (Result<T>) -> Unit) {
        val way = way(ctx, server)
        threads.execute {
            val end = runCatching { use(way, again, what) }
            // What has no words of its own is kept, to be read in a report.
            end.exceptionOrNull()?.let { if (it !is Sftp.Refused && it !is SftpLink.Broken) SpikeApp.recordFailure(ctx, "Files of a server", it) }
            Background.main { then(end) }
        }
    }

    private fun <T> use(way: Way, again: Boolean, what: (Sftp) -> T): T {
        val slot = slots.computeIfAbsent(way.id) { Slot() }
        slot.lock.withLock {
            try {
                val held = slot.link?.takeIf { !it.over && way.leads(it) }
                if (held == null) slot.link?.close()
                val link = held ?: way.open().also { slot.link = it }
                try {
                    return link.use(what)
                } catch (e: IOException) {
                    if (e is Sftp.Refused) throw e
                    link.close()
                    slot.link = null
                    if (held == null || !again) throw e
                }
                return way.open().also { slot.link = it }.use(what)
            } finally {
                slot.usedAt = SystemClock.elapsedRealtime()
                clock.schedule({ rest(slot) }, IDLE_MS + 500, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun rest(slot: Slot) {
        // In use: another look is due after that.
        if (!slot.lock.tryLock()) return
        try {
            if (SystemClock.elapsedRealtime() - slot.usedAt < IDLE_MS) return
            slot.link?.close()
            slot.link = null
        } finally {
            slot.lock.unlock()
        }
    }

    /** What went wrong, in words. */
    fun why(ctx: Context, e: Throwable): String = when (e) {
        is Sftp.Refused -> when (e.code) {
            Sftp.NO_FILE -> ctx.getString(R.string.sf_no_file)
            Sftp.DENIED -> ctx.getString(R.string.sf_denied)
            Sftp.EXISTS -> ctx.getString(R.string.sf_exists)
            Sftp.NOT_A_FILE -> ctx.getString(R.string.sf_not_a_file)
            else -> ctx.getString(R.string.sf_refused, e.message.orEmpty().ifEmpty { e.code.toString() })
        }
        is SftpLink.Broken -> when (val end = e.end) {
            RemoteRun.End.InTerminal -> ctx.getString(R.string.rs_terminal_first)
            is RemoteRun.End.Broken -> ctx.getString(end.problem?.let(::problemText) ?: R.string.rs_no_answer)
            is RemoteRun.End.Said -> ctx.getString(R.string.rs_no_answer)
        }
        is Sftp.Garbled -> ctx.getString(R.string.sf_garbled)
        is SftpLink.NotOffered -> ctx.getString(R.string.sf_not_offered)
        else -> ctx.getString(R.string.sf_lost)
    }
}
