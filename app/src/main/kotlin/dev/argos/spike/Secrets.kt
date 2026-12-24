package dev.argos.spike

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The passwords the user chose to save for their servers, each sealed with a key
 * that lives in the phone's Keystore and cannot be read out of it. They are not in
 * the servers' own list, and leave the phone only typed into the server's terminal.
 */
object Secrets {
    enum class Slot(val id: String) { Login("login"), Elevation("elevation") }

    private const val ALIAS = "argos-server-secrets"
    private const val CIPHER = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12

    fun has(ctx: Context, serverId: String, slot: Slot): Boolean = prefs(ctx).contains(name(serverId, slot))

    /** The password, or null when there is none or this phone can no longer open it. */
    fun get(ctx: Context, serverId: String, slot: Slot): String? {
        val name = name(serverId, slot)
        val stored = prefs(ctx).getString(name, null) ?: return null
        return try {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_BYTES))
            // Bound to its server and use: one cannot be put in the place of another.
            cipher.updateAAD(name.toByteArray())
            String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    /** Saves [secret]. False when the Keystore refused: nothing is kept then. */
    fun put(ctx: Context, serverId: String, slot: Slot, secret: String): Boolean {
        val name = name(serverId, slot)
        return try {
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            cipher.updateAAD(name.toByteArray())
            val sealed = cipher.iv + cipher.doFinal(secret.toByteArray(Charsets.UTF_8))
            prefs(ctx).edit().putString(name, Base64.encodeToString(sealed, Base64.NO_WRAP)).apply()
            true
        } catch (_: Exception) {
            forget(ctx, serverId, slot)
            false
        }
    }

    fun forget(ctx: Context, serverId: String, vararg slots: Slot = Slot.entries.toTypedArray()) {
        val editor = prefs(ctx).edit()
        slots.forEach { editor.remove(name(serverId, it)) }
        editor.apply()
    }

    private fun name(serverId: String, slot: Slot) = "$serverId:${slot.id}"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("secrets", Context.MODE_PRIVATE)

    @Synchronized
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
    }
}
