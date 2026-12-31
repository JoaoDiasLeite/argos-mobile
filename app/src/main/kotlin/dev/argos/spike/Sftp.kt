package dev.argos.spike

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/**
 * The file side of SSH (SFTP, version 3: the one every server speaks), over the two
 * streams of an `ssh -s … sftp`. One thing at a time: whoever calls keeps to one thread.
 *
 * A path is a String all the way through. A name that is not UTF-8, as an old server may
 * have, keeps its bytes in it (see [text]), so that it can be opened and renamed all the same.
 */
class Sftp(private val from: InputStream, private val to: OutputStream) {
    /** The server said no, in one of the codes of the protocol. The connection is still good. */
    class Refused(val code: Int, message: String) : IOException(message)

    /** What came back is not SFTP: a shell on the server that writes when it starts, most often. */
    class Garbled : IOException("not SFTP")

    enum class Kind { Folder, File, Other }

    data class Attrs(val kind: Kind, val link: Boolean, val size: Long, val modified: Long, val mode: Int?, val owner: Pair<Int, Int>?) {
        /** Tells whether a file is still the one that was read. */
        val stamp: String get() = "$size $modified"
    }

    data class Entry(val name: String, val attrs: Attrs)

    private val extensions = mutableSetOf<String>()
    private var last = 0
    private val early = HashMap<Int, Packet>()

    init {
        send(INIT) { int(3) }
        val hello = receive()
        if (hello.type != VERSION) throw Garbled()
        hello.int()
        while (hello.left > 0) {
            extensions += text(hello.bytes())
            hello.bytes()
        }
    }

    /** The full path of [path]; of "." it is the folder one lands in, the user's own. */
    fun real(path: String): String = text(ask(REALPATH) { path(path) }.expect(NAME).run { int(); bytes() })

    fun stat(path: String): Attrs = ask(STAT) { path(path) }.expect(ATTRS).attrs()

    fun lstat(path: String): Attrs = ask(LSTAT) { path(path) }.expect(ATTRS).attrs()

    private fun there(path: String): Attrs? = try {
        lstat(path)
    } catch (e: Refused) {
        if (e.code == NO_FILE) null else throw e
    }

    /** What is in a folder: folders first, then by name. A link counts as what it leads to. */
    fun list(path: String): List<Entry> {
        val handle = ask(OPENDIR) { path(path) }.expect(HANDLE).bytes()
        val all = mutableListOf<Entry>()
        try {
            while (true) {
                val packet = ask(READDIR) { bytes(handle) }
                if (packet.type == STATUS && packet.status().code == END) break
                packet.expect(NAME)
                repeat(packet.int()) {
                    val name = text(packet.bytes())
                    packet.bytes()
                    val attrs = packet.attrs()
                    if (name != "." && name != "..") all += Entry(name, attrs)
                }
            }
        } finally {
            close(handle)
        }
        // All asked at once: one by one, a folder of links would take a trip to the server for each.
        val links = all.indices.filter { all[it].attrs.link }
        links.chunked(WINDOW).forEach { some ->
            some.map { at -> at to request(STAT) { path(join(path, all[at].name)) } }.forEach { (at, id) ->
                val packet = answer(id)
                // One that leads nowhere stays as it is.
                if (packet.type == ATTRS) all[at] = all[at].copy(attrs = packet.attrs().copy(link = true))
            }
        }
        return all.sortedWith(compareBy<Entry> { it.attrs.kind != Kind.Folder }.thenBy { it.name.lowercase() }.thenBy { it.name })
    }

    /** The bytes of a file, or null when there are more than [most]. */
    fun read(path: String, most: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        class TooLong : IOException()
        return try {
            download(path, object : OutputStream() {
                override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                override fun write(b: ByteArray, off: Int, len: Int) {
                    if (out.size() + len > most) throw TooLong()
                    out.write(b, off, len)
                }
            })
            out.toByteArray()
        } catch (_: TooLong) {
            null
        }
    }

    /**
     * Copies a file of the server into [out]. Several pieces are asked for ahead, or the
     * speed would be that of one piece for each trip to the server and back. To its end, and
     * not to its size: what is in /proc says that it has none.
     */
    fun download(path: String, out: OutputStream, moved: (Long) -> Unit = {}) {
        class Piece(val id: Int, val at: Long, val size: Int)

        val handle = ask(OPEN) { path(path); int(READ); int(0) }.expect(HANDLE).bytes()
        fun piece(at: Long, size: Int) = Piece(request(READ_DATA) { bytes(handle); long(at); int(size) }, at, size)
        val waiting = ArrayDeque<Piece>()
        try {
            var next = 0L
            var window = 2
            var done = 0L
            while (true) {
                while (waiting.size < window) {
                    waiting += piece(next, CHUNK)
                    next += CHUNK
                }
                val first = waiting.removeFirst()
                val packet = answer(first.id)
                if (packet.type == STATUS && packet.status().code == END) break
                val data = packet.expect(DATA).bytes()
                if (data.isEmpty()) break
                out.write(data)
                done += data.size
                moved(done)
                // Less than was asked for, and not the end: the rest of the piece comes before the others.
                if (data.size < first.size) waiting.addFirst(piece(first.at + data.size, first.size - data.size))
                if (window < WINDOW) window++
            }
        } finally {
            settle(waiting.map { it.id }, handle)
        }
    }

    /**
     * Puts [source] at [path]. It is written beside it, under another name, and takes its
     * place once whole: a connection lost half way leaves what was there. What it replaces
     * hands on its permissions, and its owner when the user may give files away.
     */
    fun upload(source: InputStream, path: String, replace: Boolean, moved: (Long) -> Unit = {}) {
        val old = there(path)
        if (old != null && !replace) throw Refused(EXISTS, "exists")
        // Through a link it is the file at its end that is replaced, and the link stays.
        val target = if (old?.link == true) real(path) else path
        val before = if (old?.link == true) stat(target) else old
        if (before != null && before.kind != Kind.File) throw Refused(NOT_A_FILE, "not a file")
        val part = join(folder(target), "." + name(target).take(100) + ".argos-" + java.util.UUID.randomUUID().toString().take(8))
        try {
            // One that replaces another may be meant for few eyes: nobody else reads it while it arrives.
            write(part, WRITE or CREATE or EXCLUSIVE, if (before == null) null else 0x180, source, moved)
            if (before != null) {
                before.owner?.let { (user, group) -> runCatching { set(part) { int(HAS_OWNER); int(user); int(group) } }.onFailure(::unlessRefused) }
                // After the owner: giving a file away takes its special bits.
                before.mode?.let { mode -> set(part) { int(HAS_MODE); int(mode and 0xFFF) } }
            }
            settleAt(part, target, before != null)
        } catch (e: IOException) {
            runCatching { remove(part) }
            throw e
        }
    }

    private fun unlessRefused(e: Throwable) {
        if (e !is Refused) throw e
    }

    private fun settleAt(part: String, target: String, replaces: Boolean) {
        when {
            !replaces -> rename(part, target)
            POSIX_RENAME in extensions -> done(ask(EXTENDED) { bytes(POSIX_RENAME.toByteArray()); path(part); path(target) })
            else -> {
                // A server that cannot do it in one step: the old one steps aside, and comes back if the new one cannot take its place.
                val aside = "$part.old"
                rename(target, aside)
                try {
                    rename(part, target)
                } catch (e: IOException) {
                    runCatching { rename(aside, target) }
                    throw e
                }
                remove(aside)
            }
        }
    }

    /**
     * Writes a file that is there from its start, and cuts it to its new length at the end. The
     * file itself and not a copy in its place: its owner, permissions, label and links stay.
     */
    fun overwrite(path: String, content: ByteArray) {
        val handle = ask(OPEN) { path(path); int(WRITE); int(0) }.expect(HANDLE).bytes()
        try {
            pour(handle, content.inputStream()) {}
            done(ask(FSETSTAT) { bytes(handle); int(HAS_SIZE); long(content.size.toLong()) })
        } finally {
            close(handle)
        }
    }

    /** A new file, empty. Refused when there is one by that name. */
    fun create(path: String) = write(path, WRITE or CREATE or EXCLUSIVE, null, ByteArray(0).inputStream()) {}

    private fun write(path: String, how: Int, mode: Int?, source: InputStream, moved: (Long) -> Unit) {
        val handle = ask(OPEN) {
            path(path)
            int(how)
            int(if (mode == null) 0 else HAS_MODE)
            mode?.let(::int)
        }.expect(HANDLE).bytes()
        var whole = false
        try {
            pour(handle, source, moved)
            whole = true
        } finally {
            // A disk that is full may only say so here.
            if (whole) done(ask(CLOSE) { bytes(handle) }) else close(handle)
        }
    }

    private fun pour(handle: ByteArray, source: InputStream, moved: (Long) -> Unit) {
        val waiting = ArrayDeque<Pair<Int, Int>>()
        var at = 0L
        var kept = 0L
        val buffer = ByteArray(CHUNK)
        fun take() {
            val (id, size) = waiting.first()
            val packet = answer(id)
            waiting.removeFirst()
            done(packet)
            kept += size
            moved(kept)
        }
        try {
            while (true) {
                val n = source.read(buffer)
                if (n < 0) break
                if (n == 0) continue
                waiting += request(WRITE_DATA) { bytes(handle); long(at); bytes(buffer, n) } to n
                at += n
                if (waiting.size >= WINDOW) take()
            }
            while (waiting.isNotEmpty()) take()
        } finally {
            settle(waiting.map { it.first }, null)
        }
    }

    fun makeFolder(path: String) = done(ask(MKDIR) { path(path); int(0) })

    fun rename(path: String, to: String) = done(ask(RENAME) { path(path); path(to) })

    fun remove(path: String) = done(ask(REMOVE) { path(path) })

    /** Only an empty one: the protocol has no way to remove a folder with what is in it. */
    fun removeFolder(path: String) = done(ask(RMDIR) { path(path) })

    private fun set(path: String, attrs: Writer.() -> Unit) = done(ask(SETSTAT) { path(path); attrs() })

    /** Reads what was asked for and is no longer wanted, so that it is not taken for the next answer. */
    private fun settle(ids: List<Int>, handle: ByteArray?) {
        try {
            ids.forEach { answer(it) }
            if (handle != null) close(handle)
        } catch (_: IOException) {
            // The connection is gone, and the next to use it will be told.
        }
    }

    private fun close(handle: ByteArray) {
        try {
            ask(CLOSE) { bytes(handle) }
        } catch (_: IOException) {
        }
    }

    private fun done(packet: Packet) {
        if (packet.type != STATUS) throw Garbled()
        val status = packet.status()
        if (status.code != OK) throw status
    }

    // The packets.

    private class Writer {
        val out = ByteArrayOutputStream()
        fun int(value: Int) = out.write(ByteBuffer.allocate(4).putInt(value).array(), 0, 4)
        fun long(value: Long) = out.write(ByteBuffer.allocate(8).putLong(value).array(), 0, 8)
        fun bytes(value: ByteArray, size: Int = value.size) {
            int(size)
            out.write(value, 0, size)
        }
        fun path(value: String) = bytes(raw(value))
    }

    private class Packet(val type: Int, body: ByteArray) {
        private val buffer = ByteBuffer.wrap(body)
        val left: Int get() = buffer.remaining()
        fun int(): Int = checked { buffer.getInt() }
        fun long(): Long = checked { buffer.getLong() }
        fun bytes(): ByteArray = checked {
            val size = buffer.getInt()
            if (size < 0 || size > buffer.remaining()) throw Garbled()
            ByteArray(size).also { buffer.get(it) }
        }

        private inline fun <T> checked(read: () -> T): T = try {
            read()
        } catch (_: java.nio.BufferUnderflowException) {
            throw Garbled()
        }

        fun status(): Refused {
            val code = int()
            return Refused(code, if (left > 0) text(bytes()) else "")
        }

        fun expect(type: Int): Packet {
            if (this.type == type) return this
            throw if (this.type == STATUS) status() else Garbled()
        }

        fun attrs(): Attrs {
            val flags = int()
            val size = if (flags and HAS_SIZE != 0) long() else 0
            val owner = if (flags and HAS_OWNER != 0) int() to int() else null
            val mode = if (flags and HAS_MODE != 0) int() else null
            var modified = 0L
            if (flags and HAS_TIMES != 0) {
                int()
                modified = (int().toLong() and 0xFFFFFFFFL) * 1000
            }
            if (flags and HAS_MORE != 0) repeat(int()) {
                bytes()
                bytes()
            }
            val type = mode?.and(0xF000)
            val kind = when (type) {
                0x4000 -> Kind.Folder
                0x8000, null -> Kind.File
                else -> Kind.Other
            }
            return Attrs(kind, type == 0xA000, size, modified, mode, owner)
        }
    }

    private fun send(type: Int, body: Writer.() -> Unit) {
        val bytes = Writer().apply(body).out.toByteArray()
        val packet = ByteBuffer.allocate(5 + bytes.size).putInt(1 + bytes.size).put(type.toByte()).put(bytes).array()
        to.write(packet)
        to.flush()
    }

    private fun request(type: Int, body: Writer.() -> Unit): Int {
        val id = ++last
        send(type) {
            int(id)
            body()
        }
        return id
    }

    private fun ask(type: Int, body: Writer.() -> Unit): Packet = answer(request(type, body))

    /** The answer to [id]. A server may answer in another order than it was asked. */
    private fun answer(id: Int): Packet {
        early.remove(id)?.let { return it }
        while (true) {
            val packet = receive()
            val of = packet.int()
            if (of == id) return packet
            early[of] = packet
        }
    }

    private fun receive(): Packet {
        val size = ByteBuffer.wrap(exactly(4)).getInt()
        // A greeting read as a length gives a huge one.
        if (size < 1 || size > MOST) throw Garbled()
        val body = exactly(size)
        return Packet(body[0].toInt() and 0xFF, body.copyOfRange(1, size))
    }

    private fun exactly(size: Int): ByteArray {
        val bytes = ByteArray(size)
        var at = 0
        while (at < size) {
            val n = from.read(bytes, at, size - at)
            if (n < 0) throw EOFException()
            at += n
        }
        return bytes
    }

    companion object {
        private const val INIT = 1
        private const val VERSION = 2
        private const val OPEN = 3
        private const val CLOSE = 4
        private const val READ_DATA = 5
        private const val WRITE_DATA = 6
        private const val LSTAT = 7
        private const val SETSTAT = 9
        private const val FSETSTAT = 10
        private const val OPENDIR = 11
        private const val READDIR = 12
        private const val REMOVE = 13
        private const val MKDIR = 14
        private const val RMDIR = 15
        private const val REALPATH = 16
        private const val STAT = 17
        private const val RENAME = 18
        private const val STATUS = 101
        private const val HANDLE = 102
        private const val DATA = 103
        private const val NAME = 104
        private const val ATTRS = 105
        private const val EXTENDED = 200

        private const val READ = 1
        private const val WRITE = 2
        private const val CREATE = 8
        private const val EXCLUSIVE = 32

        private const val HAS_SIZE = 1
        private const val HAS_OWNER = 2
        private const val HAS_MODE = 4
        private const val HAS_TIMES = 8
        private const val HAS_MORE = Int.MIN_VALUE

        const val OK = 0
        const val END = 1
        const val NO_FILE = 2
        const val DENIED = 3
        const val FAILURE = 4

        /** Two of ours, for what is seen before the server is asked. */
        const val EXISTS = -1
        const val NOT_A_FILE = -2

        private const val POSIX_RENAME = "posix-rename@openssh.com"

        /** What every server takes in one piece. */
        private const val CHUNK = 32 * 1024
        private const val WINDOW = 32
        private const val MOST = 1024 * 1024

        fun join(folder: String, name: String): String = folder.trimEnd('/') + "/" + name
        fun folder(path: String): String = path.trimEnd('/').substringBeforeLast('/').ifEmpty { "/" }
        fun name(path: String): String = path.trimEnd('/').substringAfterLast('/')

        /** A name typed by hand that can be one: a single step of a path. */
        fun validName(name: String): Boolean = name.isNotBlank() && name != "." && name != ".." && '/' !in name && '\u0000' !in name

        /**
         * The text of a name. One that is not UTF-8 is read byte by byte, those out of ASCII
         * each as a lone surrogate, which no real name has, and [raw] gives them back.
         */
        fun text(bytes: ByteArray): String = try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            String(CharArray(bytes.size) { if (bytes[it] >= 0) bytes[it].toInt().toChar() else (0xDC00 + (bytes[it].toInt() and 0xFF)).toChar() })
        }

        fun raw(text: String): ByteArray {
            val out = ByteArrayOutputStream()
            var at = 0
            while (at < text.length) {
                val one = text[at]
                if (one.code in 0xDC80..0xDCFF) {
                    out.write(one.code - 0xDC00)
                    at++
                } else {
                    val size = if (one.isHighSurrogate() && at + 1 < text.length) 2 else 1
                    out.write(text.substring(at, at + size).toByteArray())
                    at += size
                }
            }
            return out.toByteArray()
        }

        /** The same for the eye: a byte that could not be read is a mark. */
        fun shown(text: String): String = Regex("[\\uDC80-\\uDCFF]").replace(text, "\uFFFD")
    }
}
