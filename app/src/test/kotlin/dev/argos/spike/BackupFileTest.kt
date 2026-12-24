package dev.argos.spike

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream

private const val CHAT = "11111111-1111-4111-8111-111111111111"
private const val APP = "/root/projects/app"

class BackupFileTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun File.has(path: String, text: String) = File(this, path).apply {
        parentFile!!.mkdirs()
        writeText(text)
    }

    private fun File.link(path: String, target: String) = File(this, path).also {
        it.parentFile!!.mkdirs()
        Files.createSymbolicLink(it.toPath(), File(target).toPath())
    }

    private fun backup(root: File, chats: List<File> = emptyList(), folders: List<String> = listOf(APP)): ByteArray =
        ByteArrayOutputStream().also { BackupFile.write(it, "{\"a\":1}", chats, root, folders) }.toByteArray()

    private fun archive(fill: TarArchiveOutputStream.() -> Unit): ByteArray = ByteArrayOutputStream().also { out ->
        TarArchiveOutputStream(GZIPOutputStream(out)).use(fill)
    }.toByteArray()

    private fun TarArchiveOutputStream.put(name: String, text: String) {
        putArchiveEntry(TarArchiveEntry(name, true).apply { size = text.length.toLong() })
        write(text.toByteArray())
        closeArchiveEntry()
    }

    @Test
    fun aProjectComesBackAsItWas() {
        val from = temp.newFolder("from")
        val long = "pasta-com-um-nome-comprido/".repeat(8) + "é.txt"
        from.has("$APP/a.txt", "olá")
        from.has("$APP/$long", "fundo")
        from.has("$APP/run.sh", "#!/bin/sh").setExecutable(true)
        from.has("$APP/node_modules/x/index.js", "grande")
        from.has("$APP/vazio", "")
        from.link("$APP/ligado", "../a.txt")
        // As proot leaves a hard link: two names that point at a third.
        val kept = from.has("$APP/.git/.l2s.obj0001", "objeto")
        from.link("$APP/.git/obj", kept.path)
        from.has("/root/projects/outro/b.txt", "fora")
        val chat = temp.newFolder("c").has("$CHAT.json", "[]")

        val bytes = backup(from, listOf(chat))
        assertEquals("{\"a\":1}", BackupFile.lists(bytes.inputStream()))
        val to = temp.newFolder("to")
        val chats = File(temp.root, "chats")
        val done = BackupFile.restore(bytes.inputStream(), chats, setOf(CHAT), to, listOf(APP))

        assertEquals("olá", File(to, "$APP/a.txt").readText())
        assertEquals("fundo", File(to, "$APP/$long").readText())
        assertTrue(File(to, "$APP/run.sh").canExecute())
        assertFalse(File(to, "$APP/a.txt").canExecute())
        assertEquals("", File(to, "$APP/vazio").readText())
        assertEquals("../a.txt", Files.readSymbolicLink(File(to, "$APP/ligado").toPath()).toString())
        assertEquals("objeto", File(to, "$APP/.git/obj").readText())
        assertFalse(Files.isSymbolicLink(File(to, "$APP/.git/obj").toPath()))
        assertFalse(File(to, "$APP/.git/.l2s.obj0001").exists())
        assertFalse(File(to, "$APP/node_modules").exists())
        assertFalse(File(to, "/root/projects/outro").exists())
        assertEquals("[]", File(chats, "$CHAT.json").readText())
        assertEquals(6, done.files)
        assertEquals(1, done.chats)
        assertEquals(0, done.left)
    }

    @Test
    fun whatIsThereStays() {
        val from = temp.newFolder("from")
        from.has("$APP/.git/HEAD", "velho")
        from.has("$APP/.git/config", "velho")
        from.has("$APP/novo.txt", "novo")
        val to = temp.newFolder("to")
        to.has("$APP/.git/HEAD", "meu")
        val chats = temp.newFolder("chats")
        chats.has("$CHAT.json", "meu")
        val done = BackupFile.restore(
            backup(from, listOf(temp.newFolder("c").has("$CHAT.json", "velho"))).inputStream(), chats, setOf(CHAT), to, listOf(APP),
        )
        assertEquals("meu", File(to, "$APP/.git/HEAD").readText())
        assertFalse(File(to, "$APP/.git/config").exists())
        assertEquals("novo", File(to, "$APP/novo.txt").readText())
        assertEquals("meu", File(chats, "$CHAT.json").readText())
        assertEquals(2, done.left)
    }

    @Test
    fun nothingIsWrittenElsewhere() {
        val to = temp.newFolder("to")
        val out = temp.newFolder("out")
        val bytes = archive {
            put("argos.json", "{}")
            put("chats/../../fora.json", "x")
            put("chats/nome.json", "x")
            put("chats/22222222-2222-4222-8222-222222222222.json", "x")
            put("files$APP/../../../../out/a", "x")
            put("files/etc/passwd", "x")
            put("files/root/projects/apple/a", "x")
            put("/files$APP/b", "x")
            // A link out, and then a file through it.
            putArchiveEntry(TarArchiveEntry("files$APP/porta", TarConstants.LF_SYMLINK).apply { linkName = out.path })
            closeArchiveEntry()
            put("files$APP/porta/c", "x")
            put("files$APP/porta", "x")
            put("files$APP/ok", "x")
        }
        val chats = File(temp.root, "chats")
        BackupFile.restore(bytes.inputStream(), chats, setOf(CHAT), to, listOf(APP))
        assertEquals(0, out.list()!!.size)
        assertFalse(chats.exists())
        assertFalse(File(temp.root, "fora.json").exists())
        assertEquals(listOf("root"), to.list()!!.toList())
        assertEquals(listOf("app"), File(to, "root/projects").list()!!.toList())
        assertEquals(setOf("porta", "ok"), File(to, APP).list()!!.toSet())
    }

    @Test
    fun knowsWhatIsNoBackup() {
        assertNull(BackupFile.lists("texto".byteInputStream()))
        assertNull(BackupFile.lists(ByteArray(0).inputStream()))
        assertNull(BackupFile.lists(archive { put("outro.json", "{}") }.inputStream()))
        assertNull(BackupFile.lists(ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(ByteArray(900) { 7 }) } }.toByteArray().inputStream()))
    }
}
