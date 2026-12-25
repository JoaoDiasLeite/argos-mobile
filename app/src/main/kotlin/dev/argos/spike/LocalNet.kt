package dev.argos.spike

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The phone's local network. From Android 17 on an app reaches it only with the
 * user's permission; without one a connection to it just waits until it times out.
 * The rule holds for the whole app, the SSH client of its Linux system included.
 */
object LocalNet {
    /** By its name: older versions of Android do not know it. */
    const val PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"

    /** Changes when the user answers, so that a screen that asked looks again. */
    var answers by mutableStateOf(0)

    fun allowed(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 37 || ctx.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /**
     * Whether [host] is, by the way it is written, on the local network: a private or
     * link-local address, a ".local" name, or a name with no dot in it. A public name that
     * leads to a private address is only known once looked up; see [Servers.test].
     */
    fun isLocal(host: String): Boolean {
        val name = host.trim().removePrefix("[").removeSuffix("]").lowercase()
        if (name.isEmpty() || name == "localhost") return false
        val parts = name.split('.')
        val numbers = parts.mapNotNull { it.toIntOrNull()?.takeIf { n -> n in 0..255 } }
        if (parts.size == 4 && numbers.size == 4) {
            val (a, b) = numbers
            return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254) || (a == 100 && b in 64..127)
        }
        if (':' in name) return name.startsWith("fe80") || name.startsWith("fc") || name.startsWith("fd")
        return '.' !in name || name.endsWith(".local") || name.endsWith(".lan") || name.endsWith(".home.arpa")
    }
}
