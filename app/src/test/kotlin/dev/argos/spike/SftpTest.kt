package dev.argos.spike

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

/** Most of it against OpenSSH's own server, where there is one: it is a program that speaks over its two streams. */
class SftpTest {
    private val program = listOf("/usr/lib/openssh/sftp-server", "/usr/libexec/openssh/sftp-server", "/usr/libexec/sftp-server").map(::File).firstOrNull(File::canExecute)
    private val folder: File = Files.createTempDirectory("sftp").toFile()
    private var server: Process? = null

    private fun open(): Sftp {
        assumeTrue("no sftp-server here", program != null)
        val process = ProcessBuilder(program!!.path).directory(folder).start()
        server = process
        return Sftp(process.inputStream, process.outputStream)
    }

    @After
    fun end() {
        server?.destroy()
        server?.waitFor(5, TimeUnit.SECONDS)
        folder.deleteRecursively()
    }

    private val path get() = folder.path
    private fun mode(file: File) = PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath()))
    private fun noise(size: Int) = ByteArray(size) { (it * 31 + it / 7919).toByte() }
    private fun refused(code: Int, act: () -> Unit) {
        try {
            act()
        } catch (e: Sftp.Refused) {
            assertEquals(code, e.code)
            return
        }
        throw AssertionError("not refused")
    }

    @Test
    fun aFolderIsListedWithItsLinksFollowed() {
        val sftp = open()
        File(folder, "b dir").mkdir()
        File(folder, "Zed").writeText("12345")
        sftp.create("$path/ação.txt")
        Files.createSymbolicLink(File(folder, "to dir").toPath(), File(folder, "b dir").toPath())
        Files.createSymbolicLink(File(folder, "nowhere").toPath(), File("/no/such").toPath())
        assertEquals(folder.canonicalPath, sftp.real("."))
        val all = sftp.list(path)
        assertEquals(listOf("b dir", "to dir", "ação.txt", "nowhere", "Zed"), all.map { it.name })
        assertEquals(listOf(false, true, false, true, false), all.map { it.attrs.link })
        assertEquals(Sftp.Kind.Folder, all[1].attrs.kind)
        assertEquals(Sftp.Kind.Other, all[3].attrs.kind)
        assertEquals(5L, all[4].attrs.size)
        assertTrue(kotlin.math.abs(all[4].attrs.modified - System.currentTimeMillis()) < 60_000)
        refused(Sftp.NO_FILE) { sftp.list("$path/none") }
        // Many more than come in one answer, and links beyond what is asked at once.
        val many = File(folder, "many").apply { mkdir() }
        repeat(700) { File(many, "f$it").createNewFile() }
        repeat(100) { Files.createSymbolicLink(File(many, "l$it").toPath(), many.toPath()) }
        assertEquals(800, sftp.list(many.path).size)
    }

    @Test
    fun aFileGoesAndComesWhole() {
        val sftp = open()
        val content = noise(5_000_003)
        var said = 0L
        sftp.upload(content.inputStream(), "$path/big", replace = false) { said = it }
        assertEquals(content.size.toLong(), said)
        assertArrayEquals(content, File(folder, "big").readBytes())
        val out = ByteArrayOutputStream()
        sftp.download("$path/big", out) { said = it }
        assertArrayEquals(content, out.toByteArray())
        assertNull(sftp.read("$path/big", 1000))
        // Still in step after giving up half way.
        assertEquals("big", sftp.list(path).single().name)
        sftp.upload(ByteArray(0).inputStream(), "$path/empty", replace = false)
        assertEquals(0, sftp.read("$path/empty", 10)!!.size)
        // It says that it is empty.
        assertTrue(sftp.read("/proc/version", 100_000)!!.isNotEmpty())
    }

    @Test
    fun whatIsReplacedKeepsItsPermissionsAndItsLink() {
        val sftp = open()
        val real = File(folder, "real.conf").apply { writeText("old") }
        Files.setPosixFilePermissions(real.toPath(), PosixFilePermissions.fromString("rwxr-x---"))
        Files.createSymbolicLink(File(folder, "link.conf").toPath(), real.toPath())
        refused(Sftp.EXISTS) { sftp.upload("new".byteInputStream(), "$path/link.conf", replace = false) }
        assertEquals("old", real.readText())
        sftp.upload("new".byteInputStream(), "$path/link.conf", replace = true)
        assertEquals("new", real.readText())
        assertEquals("rwxr-x---", mode(real))
        assertTrue(Files.isSymbolicLink(File(folder, "link.conf").toPath()))
        assertEquals(setOf("real.conf", "link.conf"), folder.list()!!.toSet())
    }

    @Test
    fun aFileThatStopsHalfWayLeavesWhatWasThere() {
        val sftp = open()
        File(folder, "a").writeText("old")
        val broken = object : InputStream() {
            var left = 3_000_000
            override fun read(): Int = if (left-- > 0) 7 else throw IOException("gone")
        }
        assertTrue(runCatching { sftp.upload(broken, "$path/a", replace = true) }.isFailure)
        assertEquals("old", File(folder, "a").readText())
        assertEquals(listOf("a"), sftp.list(path).map { it.name })
    }

    @Test
    fun aTextIsWrittenInItsPlace() {
        val sftp = open()
        val file = File(folder, "a.txt").apply { writeText("a long line of before") }
        val twin = File(folder, "twin").toPath()
        Files.createLink(twin, file.toPath())
        sftp.overwrite(file.path, "short".toByteArray())
        assertEquals("short", Files.readAllBytes(twin).decodeToString())
        refused(Sftp.NO_FILE) { sftp.overwrite("$path/none", ByteArray(1)) }
    }

    @Test
    fun filesAreMadeRenamedAndRemoved() {
        val sftp = open()
        sftp.makeFolder("$path/new")
        sftp.create("$path/new/a")
        refused(Sftp.FAILURE) { sftp.create("$path/new/a") }
        sftp.create("$path/new/b")
        refused(Sftp.FAILURE) { sftp.rename("$path/new/a", "$path/new/b") }
        sftp.rename("$path/new/a", "$path/new/c d")
        refused(Sftp.FAILURE) { sftp.removeFolder("$path/new") }
        sftp.remove("$path/new/b")
        sftp.remove("$path/new/c d")
        sftp.removeFolder("$path/new")
        assertFalse(File(folder, "new").exists())
    }

    @Test
    fun aNameThatIsNotUtf8KeepsItsBytes() {
        for (bytes in listOf("caf\u00e9".toByteArray(Charsets.ISO_8859_1), "café 😀".toByteArray(), "plain".toByteArray())) {
            assertArrayEquals(bytes, Sftp.raw(Sftp.text(bytes)))
        }
        assertEquals("caf\uFFFD", Sftp.shown(Sftp.text("caf\u00e9".toByteArray(Charsets.ISO_8859_1))))
        assertEquals("café 😀", Sftp.shown("café 😀"))
        assertArrayEquals("/ã/".toByteArray() + byteArrayOf(-23), Sftp.raw(Sftp.join("/ã", Sftp.text(byteArrayOf(-23)))))
    }

    @Test
    fun aGreetingIsNotTakenForFiles() {
        try {
            Sftp("Welcome to the server\n".byteInputStream(), ByteArrayOutputStream())
        } catch (_: Sftp.Garbled) {
            return
        }
        throw AssertionError("taken")
    }

    @Test
    fun pathsAreTakenApart() {
        assertEquals("/", Sftp.folder("/etc"))
        assertEquals("/etc", Sftp.folder("/etc/ssh/"))
        assertEquals("/etc", Sftp.join("/", "etc"))
        assertEquals("ssh", Sftp.name("/etc/ssh"))
        assertFalse(Sftp.validName("a/b") || Sftp.validName("..") || Sftp.validName(" "))
    }
}
