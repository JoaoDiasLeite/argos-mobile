package dev.argos.spike

import org.json.JSONObject
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Opens the part of a desktop `.argos` file that is closed with a passphrase, and
 * takes from it the servers' passwords alone. The key is made with scrypt, by the
 * numbers Node uses when given none, and the text is closed with AES-256-GCM.
 */
object Envelope {
    class Passwords(val login: String, val elevation: String)

    /** By the id of a server or of a shared login. Null when the passphrase is not the one. Slow on purpose. */
    fun open(sealed: JSONObject, passphrase: String): Map<String, Passwords>? = try {
        val base64 = Base64.getDecoder()
        fun part(name: String) = base64.decode(sealed.getString(name))
        val key = scrypt(passphrase.toByteArray(), part("salt"), 16_384, 8, 1, 32)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, part("iv")))
        val inside = JSONObject(String(cipher.doFinal(part("data") + part("tag"))))
        buildMap {
            listOf("ssh", "sshCredentials").mapNotNull(inside::optJSONObject).forEach { all ->
                all.keys().forEach { id ->
                    val one = all.optJSONObject(id) ?: return@forEach
                    val found = Passwords(one.optString("password"), one.optString("elevationPassword"))
                    if (found.login.isNotEmpty() || found.elevation.isNotEmpty()) put(id, found)
                }
            }
        }
    } catch (_: Exception) {
        null
    }

    /** RFC 7914. */
    internal fun scrypt(password: ByteArray, salt: ByteArray, n: Int, r: Int, p: Int, length: Int): ByteArray {
        val blocks = pbkdf2(password, salt, p * 128 * r)
        val words = 32 * r
        val x = IntArray(words)
        val y = IntArray(words)
        val v = IntArray(words * n)
        for (i in 0 until p) {
            val at = i * 128 * r
            for (w in 0 until words) {
                val b = at + w * 4
                x[w] = (blocks[b].toInt() and 255) or (blocks[b + 1].toInt() and 255 shl 8) or
                    (blocks[b + 2].toInt() and 255 shl 16) or (blocks[b + 3].toInt() shl 24)
            }
            for (k in 0 until n) {
                x.copyInto(v, k * words)
                mix(x, y, r)
            }
            for (k in 0 until n) {
                val j = (x[words - 16] and (n - 1)) * words
                for (w in 0 until words) x[w] = x[w] xor v[j + w]
                mix(x, y, r)
            }
            for (w in 0 until words) for (b in 0 until 4) blocks[at + w * 4 + b] = (x[w] ushr (8 * b)).toByte()
        }
        return pbkdf2(password, blocks, length)
    }

    /** PBKDF2 with HMAC-SHA-256 and one round. */
    private fun pbkdf2(password: ByteArray, salt: ByteArray, length: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(password.ifEmpty { ByteArray(1) }, "HmacSHA256"))
        val out = ByteArray(length)
        var done = 0
        var block = 1
        while (done < length) {
            mac.update(salt)
            val part = mac.doFinal(byteArrayOf((block ushr 24).toByte(), (block ushr 16).toByte(), (block ushr 8).toByte(), block.toByte()))
            part.copyInto(out, done, 0, minOf(part.size, length - done))
            done += part.size
            block++
        }
        return out
    }

    private fun ByteArray.ifEmpty(other: () -> ByteArray) = if (isEmpty()) other() else this

    private fun mix(x: IntArray, y: IntArray, r: Int) {
        val t = x.copyOfRange(x.size - 16, x.size)
        for (i in 0 until 2 * r) {
            for (w in 0 until 16) t[w] = t[w] xor x[i * 16 + w]
            salsa(t)
            // The even blocks first, then the odd ones.
            t.copyInto(y, (if (i % 2 == 0) i / 2 else r + i / 2) * 16)
        }
        y.copyInto(x)
    }

    /** Salsa20/8. */
    private fun salsa(b: IntArray) {
        val s = b.copyOf()
        fun quarter(a: Int, c: Int, d: Int, e: Int) {
            s[c] = s[c] xor (s[a] + s[e]).rotateLeft(7)
            s[d] = s[d] xor (s[c] + s[a]).rotateLeft(9)
            s[e] = s[e] xor (s[d] + s[c]).rotateLeft(13)
            s[a] = s[a] xor (s[e] + s[d]).rotateLeft(18)
        }
        repeat(4) {
            quarter(0, 4, 8, 12)
            quarter(5, 9, 13, 1)
            quarter(10, 14, 2, 6)
            quarter(15, 3, 7, 11)
            quarter(0, 1, 2, 3)
            quarter(5, 6, 7, 4)
            quarter(10, 11, 8, 9)
            quarter(15, 12, 13, 14)
        }
        for (i in 0 until 16) b[i] += s[i]
    }
}
