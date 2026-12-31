package dev.argos.spike

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ServerFilesTest {
    private fun take(home: File, name: String, bytes: ByteArray, size: Long = bytes.size.toLong()): Pair<Int, String> {
        val process = ProcessBuilder("sh", "-c", ServerFiles.takeCommand(name, size)).redirectErrorStream(true)
            .apply { environment()["HOME"] = home.path }.start()
        process.outputStream.use { it.write(bytes) }
        val text = process.inputStream.bufferedReader().readText()
        return process.waitFor() to text
    }

    @Test
    fun aFileArrivesWholeAndReplacesNone() {
        val home = java.nio.file.Files.createTempDirectory("a home").toFile()
        try {
            val image = ByteArray(70_000) { it.toByte() }
            val folder = File(home, ".argos/attachments")
            assertEquals("$folder/it's.png", ServerFiles.path(take(home, "it's.png", image).second))
            assertEquals("$folder/it's-2.png", ServerFiles.path(take(home, "it's.png", image).second))
            assertArrayEquals(image, File(folder, "it's-2.png").readBytes())
            assertEquals("$folder/notes", ServerFiles.path(take(home, "notes", image).second))
        } finally {
            home.deleteRecursively()
        }
    }

    @Test
    fun halfAFileIsNotKept() {
        val home = java.nio.file.Files.createTempDirectory("home").toFile()
        try {
            val (status, text) = take(home, "a.png", ByteArray(10), size = 20)
            assertEquals(4, status)
            assertNull(ServerFiles.path(text))
            assertTrue(File(home, ".argos/attachments").list()!!.isEmpty())
        } finally {
            home.deleteRecursively()
        }
    }

    @Test
    fun thePathIsFoundAfterAGreeting() {
        assertEquals("/home/a/x.png", ServerFiles.path("Welcome\r\n\r\n@@argos file /home/a/x.png\r\n"))
        assertNull(ServerFiles.path("Welcome\r\n"))
    }
}
