package dev.argos.spike

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.random.Random

class SealedFileTest {
    private val piece = 64 * 1024
    private val start = 15 + 16

    private fun close(bytes: ByteArray): ByteArray = ByteArrayOutputStream().also { out ->
        SealedFile.writer(out, "frase").use { w -> bytes.toList().chunked(50_001).forEach { w.write(it.toByteArray()) } }
    }.toByteArray()

    private fun open(bytes: ByteArray, passphrase: String = "frase") = SealedFile.reader(bytes.inputStream(), passphrase).use { it.readBytes() }

    @Test
    fun givesBackWhatWasClosed() {
        // At the edges of a piece, where an end is easily taken for a middle.
        listOf(0, 1, piece - 1, piece, piece + 1, 2 * piece).forEach { size ->
            val bytes = Random(size).nextBytes(size)
            val closed = close(bytes)
            assertTrue(SealedFile.marked(closed))
            assertArrayEquals(bytes, open(closed))
        }
        assertFalse(SealedFile.marked(byteArrayOf(0x1f, 0x8b.toByte())))
    }

    @Test
    fun findsOutWhatWasChanged() {
        val closed = close(Random(1).nextBytes(2 * piece + 10))
        val whole = piece + 16
        fun refused(bytes: ByteArray, passphrase: String = "frase") {
            assertThrows(SealedFile.WrongPassphrase::class.java) { open(bytes, passphrase) }
        }
        refused(closed, "Frase")
        refused(closed.copyOf().also { it[start + 5] = (it[start + 5] + 1).toByte() })
        // Cut off between two pieces, and two pieces changed places.
        refused(closed.copyOf(start + whole))
        refused(closed.copyOf(start + 2 * whole))
        refused(closed.copyOf(start) + closed.copyOfRange(start + whole, start + 2 * whole) + closed.copyOfRange(start, start + whole) + closed.copyOfRange(start + 2 * whole, closed.size))
        refused(closed.copyOf(start))
    }
}
