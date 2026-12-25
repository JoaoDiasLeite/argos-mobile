package dev.argos.spike

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * A file closed with a passphrase, written and read as it goes: a mark, a salt, and
 * then pieces of 64 KB, each closed on its own with AES-256-GCM. The number of a
 * piece, and whether it is the last, are in its nonce: a piece moved, left out or
 * cut off at the end is found out, and nothing of a piece is given before it checks.
 */
object SealedFile {
    private val MARK = "ARGOS-SEALED-1\n".toByteArray()
    private const val SALT = 16
    private const val PIECE = 64 * 1024
    private const val TAG = 16

    class WrongPassphrase : IOException("wrong passphrase, or a damaged file")

    /** Whether what [head] begins is one of these files. */
    fun marked(head: ByteArray): Boolean = head.size >= MARK.size && head.copyOf(MARK.size).contentEquals(MARK)

    /** The beginning of [input], enough for [marked]. */
    fun head(input: InputStream): ByteArray = input.upTo(MARK.size)

    private fun key(passphrase: String, salt: ByteArray) =
        SecretKeySpec(Envelope.scrypt(passphrase.toByteArray(), salt, 16_384, 8, 1, 32), "AES")

    private fun cipher(mode: Int, key: SecretKeySpec, number: Long, last: Boolean): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            // The key is made anew for each file, from its own salt: a nonce never comes twice under one.
            init(mode, key, GCMParameterSpec(TAG * 8, ByteBuffer.allocate(12).putInt(if (last) 1 else 0).putLong(number).array()))
        }

    fun writer(out: OutputStream, passphrase: String): OutputStream {
        val salt = ByteArray(SALT).also { SecureRandom().nextBytes(it) }
        val key = key(passphrase, salt)
        out.write(MARK)
        out.write(salt)
        return object : OutputStream() {
            private val piece = ByteArray(PIECE)
            private var filled = 0
            private var number = 0L
            private var closed = false

            private fun put(last: Boolean) {
                out.write(cipher(Cipher.ENCRYPT_MODE, key, number++, last).doFinal(piece, 0, filled))
                filled = 0
            }

            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

            override fun write(b: ByteArray, off: Int, len: Int) {
                var at = off
                val end = off + len
                while (at < end) {
                    // A full piece waits for the next byte: only then is it known not to be the last.
                    if (filled == PIECE) put(last = false)
                    val n = minOf(PIECE - filled, end - at)
                    b.copyInto(piece, filled, at, at + n)
                    filled += n
                    at += n
                }
            }

            override fun close() {
                if (closed) return
                closed = true
                out.use { put(last = true) }
            }
        }
    }

    /** Reads what [writer] wrote. Throws [WrongPassphrase] at the first piece that does not open. */
    fun reader(input: InputStream, passphrase: String): InputStream {
        if (!marked(head(input))) throw IOException("not a sealed file")
        val key = key(passphrase, input.upTo(SALT))
        return object : InputStream() {
            private var ahead = input.upTo(PIECE + TAG)
            private var piece = ByteArray(0)
            private var at = 0
            private var number = 0L
            private var over = false

            private fun next(): Boolean {
                while (at == piece.size) {
                    if (over) return false
                    val now = ahead
                    ahead = if (now.size == PIECE + TAG) input.upTo(PIECE + TAG) else ByteArray(0)
                    over = ahead.isEmpty()
                    piece = try {
                        cipher(Cipher.DECRYPT_MODE, key, number++, over).doFinal(now)
                    } catch (_: java.security.GeneralSecurityException) {
                        throw WrongPassphrase()
                    }
                    at = 0
                }
                return true
            }

            override fun read(): Int = if (next()) piece[at++].toInt() and 255 else -1

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                if (!next()) return -1
                val n = minOf(len, piece.size - at)
                piece.copyInto(b, off, at, at + n)
                at += n
                return n
            }

            override fun close() = input.close()
        }
    }

    private fun InputStream.upTo(size: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val part = ByteArray(minOf(size, 8192))
        while (out.size() < size) {
            val n = read(part, 0, minOf(part.size, size - out.size()))
            if (n < 0) break
            out.write(part, 0, n)
        }
        return out.toByteArray()
    }
}
