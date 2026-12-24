package dev.argos.spike

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * The file a backup is: a .tar.gz with the lists first (argos.json), then what the
 * screen showed of each conversation (chats/), then, if asked for, the folders of the
 * projects (files/ and their path in the guest). It opens on any computer.
 *
 * What is read back was written by whoever had the file last. So a restore writes only
 * in the folders it is told to, never through a link, and never over what is there.
 */
object BackupFile {
    private const val LISTS = "argos.json"
    private const val CHATS = "chats/"
    private const val FILES = "files"
    private const val LISTS_LIMIT = 16 * 1024 * 1024
    private const val CHAT_LIMIT = 32L * 1024 * 1024
    val CHAT_ID = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")

    /** Left out of a project: it is large, and comes back with the project's own install command. */
    private const val SKIPPED = "node_modules"

    /** How proot names the files behind the hard links it imitates. */
    private const val HARD_LINK = ".l2s."

    class Written(val files: Int, val unread: Int)

    class Restored(val chats: Int, val files: Int, val left: Int)

    /** Writes a backup. [folders] are paths of the guest, whose files are under [root]. Closes [out]. */
    fun write(out: OutputStream, lists: String, chats: List<File>, root: File, folders: List<String>): Written {
        var files = 0
        var unread = 0
        TarArchiveOutputStream(GZIPOutputStream(out.buffered()), "UTF-8").use { tar ->
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
            tar.setAddPaxHeadersForNonAsciiNames(true)

            val bytes = lists.toByteArray()
            tar.putArchiveEntry(TarArchiveEntry(LISTS).apply { size = bytes.size.toLong() })
            tar.write(bytes)
            tar.closeArchiveEntry()

            fun file(name: String, source: File) {
                val input = try {
                    source.inputStream()
                } catch (_: IOException) {
                    unread++
                    return
                }
                input.use {
                    val length = source.length()
                    tar.putArchiveEntry(
                        TarArchiveEntry(name).apply {
                            size = length
                            mode = if (source.canExecute()) 0b111_101_101 else 0b110_100_100
                            setModTime(source.lastModified())
                        },
                    )
                    // Exactly as long as was said, though the file may be growing or shrinking meanwhile.
                    val buffer = ByteArray(1 shl 16)
                    var left = length
                    while (left > 0) {
                        val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                        if (n < 0) {
                            buffer.fill(0)
                            while (left > 0) {
                                val pad = minOf(left, buffer.size.toLong()).toInt()
                                tar.write(buffer, 0, pad)
                                left -= pad
                            }
                            break
                        }
                        tar.write(buffer, 0, n)
                        left -= n
                    }
                    tar.closeArchiveEntry()
                    files++
                }
            }

            fun walk(name: String, folder: File) {
                val inside = folder.listFiles()
                if (inside == null) {
                    unread++
                    return
                }
                tar.putArchiveEntry(TarArchiveEntry("$name/"))
                tar.closeArchiveEntry()
                for (child in inside.sortedBy { it.name }) {
                    if (child.name.startsWith(HARD_LINK) || child.name == SKIPPED) continue
                    val path = "$name/${child.name}"
                    when {
                        Files.isSymbolicLink(child.toPath()) -> {
                            val target = Files.readSymbolicLink(child.toPath()).toString()
                            // An imitated hard link points at a place of this installation: its content is what counts.
                            if (target.substringAfterLast('/').startsWith(HARD_LINK)) {
                                file(path, child)
                            } else {
                                tar.putArchiveEntry(TarArchiveEntry(path, TarConstants.LF_SYMLINK).apply { linkName = target })
                                tar.closeArchiveEntry()
                                files++
                            }
                        }
                        child.isDirectory -> walk(path, child)
                        // Sockets and pipes have no content to keep.
                        child.isFile -> file(path, child)
                    }
                }
            }

            chats.forEach { file(CHATS + it.name, it) }
            files = 0
            folders.forEach { path ->
                val folder = File(root, path.trimStart('/'))
                if (folder.isDirectory && !Files.isSymbolicLink(folder.toPath())) walk(FILES + path, folder)
            }
        }
        return Written(files, unread)
    }

    /** The lists of a backup, or null when [input] is no backup. Reads no further than them. */
    fun lists(input: InputStream): String? = try {
        TarArchiveInputStream(GZIPInputStream(input.buffered()), "UTF-8").use { tar ->
            val first = tar.nextEntry
            if (first == null || first.name != LISTS || first.size > LISTS_LIMIT) null else String(tar.readBytes())
        }
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    /** Puts back in [chats] the conversations named in [ids] and, under [root], the files of [folders] and of no other. */
    fun restore(input: InputStream, chats: File, ids: Set<String>, root: File, folders: List<String>): Restored {
        var restoredChats = 0
        var files = 0
        var left = 0
        // A thing of a project that is there already stays as it is, whole: half of one
        // repository in another would be neither.
        val there = folders.associateWith { File(root, it.trimStart('/')).list()?.toSet().orEmpty() }
        TarArchiveInputStream(GZIPInputStream(input.buffered()), "UTF-8").use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                val name = entry.name.trimEnd('/')
                if (name.startsWith(CHATS)) {
                    val id = name.removePrefix(CHATS).removeSuffix(".json")
                    val target = File(chats, "$id.json")
                    if (!entry.isFile || entry.size > CHAT_LIMIT || id !in ids || target.exists()) continue
                    chats.mkdirs()
                    target.outputStream().use { tar.copyTo(it) }
                    restoredChats++
                    continue
                }
                val path = name.removePrefix(FILES)
                if (path == name || path.split('/').any { it == ".." || it == "." }) continue
                val folder = folders.firstOrNull { path == it || path.startsWith("$it/") } ?: continue
                if (path != folder && path.removePrefix("$folder/").substringBefore('/') in there.getValue(folder)) {
                    if (!entry.isDirectory) left++
                    continue
                }
                val target = File(root, path.trimStart('/'))
                if (entry.isDirectory) {
                    enter(root, target)
                    continue
                }
                val parent = target.parentFile ?: continue
                if (!enter(root, parent) || Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                    left++
                    continue
                }
                when {
                    entry.isSymbolicLink -> Files.createSymbolicLink(target.toPath(), File(entry.linkName).toPath())
                    entry.isFile -> {
                        target.outputStream().use { tar.copyTo(it) }
                        if (entry.mode and 0b001_000_000 != 0) target.setExecutable(true)
                        target.setLastModified(entry.lastModifiedDate.time)
                    }
                    else -> continue
                }
                files++
            }
        }
        return Restored(restoredChats, files, left)
    }

    /** Makes [folder] and what leads to it, step by step from [root]; false where a link or a file is in the way. */
    private fun enter(root: File, folder: File): Boolean {
        var at = root
        for (step in folder.path.removePrefix(root.path).split('/').filter { it.isNotEmpty() }) {
            at = File(at, step)
            if (Files.isSymbolicLink(at.toPath())) return false
            if (!at.isDirectory && !at.mkdir()) return false
        }
        return true
    }
}
