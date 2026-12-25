package dev.argos.spike

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/** Which password answers sudo on a server: the login's, one of its own, or whichever the user types. */
enum class Elevation(val id: String) {
    Login("login"), Other("other"), Ask("none");

    companion object {
        fun byId(id: String?): Elevation? = entries.firstOrNull { it.id == id }
    }
}

/** An SSH server: where it is and who to sign in as. Its passwords, when saved, are in [Secrets]. */
data class Server(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val user: String,
    /** True: sign in with the phone's key. False: with a password, saved or asked for by SSH. */
    val useKey: Boolean,
    val favourite: Boolean,
    val production: Boolean,
    val notes: String,
    /** As chosen; null takes the default of the sign-in. See [sudo]. */
    val elevation: Elevation? = null,
    val elevateCommand: String = Servers.ELEVATE_COMMANDS.first(),
) {
    val address: String get() = "$user@$host:$port"

    /** The choice in force: a server signed in to with a key has no login password to reuse. */
    val sudo: Elevation
        get() = when {
            elevation == null -> if (useKey) Elevation.Ask else Elevation.Login
            elevation == Elevation.Login && useKey -> Elevation.Ask
            else -> elevation
        }
}

enum class ServerState { Untested, Checking, Reachable, Failed }

object Servers {
    const val KEY_PATH = "/root/.ssh/id_ed25519"

    /** What Elevate may type. A fixed list, as on the desktop: it goes into a remote shell. */
    val ELEVATE_COMMANDS = listOf("sudo -i", "sudo su -", "su -")

    fun elevateCommand(text: String?): String = text?.takeIf { it in ELEVATE_COMMANDS } ?: ELEVATE_COMMANDS.first()

    /** What makes sure the SSH client exists before it is used. Installed once, on first use. */
    private const val NEED_SSH = "command -v ssh >/dev/null 2>&1 || apk add --no-cache openssh"

    val list = mutableStateListOf<Server>()
    val states = mutableStateMapOf<String, ServerState>()

    /** Names that were found to lead to an address of the local network. */
    val localHosts = mutableStateListOf<String>()

    /** The phone's public key, or null when there is none yet. */
    var publicKey by mutableStateOf<String?>(null)
        private set
    var keyBusy by mutableStateOf(false)
        private set
    var keyError by mutableStateOf<String?>(null)
        private set

    fun load(ctx: Context) {
        if (list.isNotEmpty()) return
        try {
            val array = JSONArray(prefs(ctx).getString("servers", "[]"))
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                list += Server(
                    o.getString("id"), o.getString("name"), o.getString("host"), o.optInt("port", 22),
                    o.getString("user"), o.optBoolean("useKey", true), o.optBoolean("favourite"),
                    o.optBoolean("production"), o.optString("notes"),
                    Elevation.byId(o.optString("elevation")), elevateCommand(o.optString("elevateCommand")),
                )
            }
        } catch (_: Exception) {
            list.clear()
        }
        refreshKey(ctx)
    }

    /** Favourites first, then by name. */
    val sorted: List<Server> get() = list.sortedWith(compareBy({ !it.favourite }, { it.name.lowercase() }))

    fun byId(id: String?): Server? = list.firstOrNull { it.id == id }

    fun save(ctx: Context, server: Server) {
        val index = list.indexOfFirst { it.id == server.id }
        // A saved password belongs to one login on one machine. It does not follow the name
        // to another address, which an imported file could otherwise make it do.
        if (index >= 0 && list[index].address != server.address) Secrets.forget(ctx, server.id)
        if (server.useKey) Secrets.forget(ctx, server.id, Secrets.Slot.Login)
        if (server.sudo != Elevation.Other) Secrets.forget(ctx, server.id, Secrets.Slot.Elevation)
        if (index < 0) list += server else list[index] = server
        states.remove(server.id)
        store(ctx)
    }

    fun remove(ctx: Context, server: Server) {
        list.removeAll { it.id == server.id }
        Secrets.forget(ctx, server.id)
        states.remove(server.id)
        store(ctx)
    }

    /** The saved passwords of a server, looked up each time: it may be edited while its terminal is open. */
    fun secrets(ctx: Context, id: String): SecretSource = object : SecretSource {
        private val app = ctx.applicationContext
        override fun login() = Secrets.get(app, id, Secrets.Slot.Login)
        override fun elevation() = when (byId(id)?.sudo) {
            Elevation.Login -> login()
            Elevation.Other -> Secrets.get(app, id, Secrets.Slot.Elevation)
            else -> null
        }
        override fun elevateCommand() = Servers.elevateCommand(byId(id)?.elevateCommand)
    }

    /** Keeps what was typed for [kind] in the place it is read from next time. */
    fun saveSecret(ctx: Context, server: Server, kind: SecretPrompt.Kind, secret: String) {
        val slot = when {
            kind == SecretPrompt.Kind.Login -> Secrets.Slot.Login
            server.sudo == Elevation.Login -> Secrets.Slot.Login
            else -> Secrets.Slot.Elevation
        }
        if (slot == Secrets.Slot.Elevation && server.sudo != Elevation.Other) save(ctx, server.copy(elevation = Elevation.Other))
        Secrets.put(ctx, server.id, slot, secret)
    }

    /** Only what an address or a user name is made of: these go on a command line. */
    fun validHost(text: String) = Regex("[A-Za-z0-9._:-]{1,253}").matches(text) && !text.startsWith("-")
    fun validUser(text: String) = Regex("[A-Za-z0-9._-]{1,64}").matches(text) && !text.startsWith("-")

    /** Asks the server's port whether anything answers there. Nothing is sent. */
    fun test(server: Server) {
        if (states[server.id] == ServerState.Checking) return
        states[server.id] = ServerState.Checking
        Background.net.execute {
            var local = false
            val ok = try {
                val address = InetSocketAddress(server.host, server.port)
                local = address.address?.let { it.isSiteLocalAddress || it.isLinkLocalAddress } == true
                Socket().use { it.connect(address, 6000) }
                true
            } catch (_: Exception) {
                false
            }
            Background.main {
                if (local && server.host !in localHosts) localHosts += server.host
                if (list.any { it.id == server.id }) {
                    states[server.id] = if (ok) ServerState.Reachable else ServerState.Failed
                }
            }
        }
    }

    /** The guest command that opens a terminal on [server], or runs [remote] there. */
    fun sshCommand(server: Server, remote: String? = null): String {
        val ssh = buildString {
            append("ssh -p ${server.port} -o StrictHostKeyChecking=accept-new -o ServerAliveInterval=30")
            if (server.useKey) append(" -i $KEY_PATH")
            if (remote != null) append(" -t")
            append(" ${server.user}@${server.host}")
            // A login shell on the far side, so the CLI is found wherever it was installed.
            if (remote != null) append(" ").append(Guest.quote("exec \$SHELL -lc ${Guest.quote(remote)}"))
        }
        return "{ $NEED_SSH; } && $ssh"
    }

    fun refreshKey(ctx: Context) {
        val file = File(Guest(ctx).rootfs, KEY_PATH.removePrefix("/") + ".pub")
        publicKey = try {
            if (file.isFile) file.readText().trim().ifEmpty { null } else null
        } catch (_: Exception) {
            null
        }
    }

    /** Makes the phone's key pair. The private half never leaves the phone's Linux system. */
    fun generateKey(ctx: Context) {
        if (keyBusy || publicKey != null) return
        val app = ctx.applicationContext
        keyBusy = true
        keyError = null
        Background.io.execute {
            val result = Guest(app).run(
                "{ command -v ssh-keygen >/dev/null 2>&1 || apk add --no-cache openssh; } && " +
                    "mkdir -p /root/.ssh && chmod 700 /root/.ssh && " +
                    "ssh-keygen -q -t ed25519 -N '' -C argos-android -f $KEY_PATH",
                timeoutSec = 300,
            )
            Background.main {
                keyBusy = false
                refreshKey(app)
                if (publicKey == null) keyError = result.output.lines().takeLast(6).joinToString("\n").trim()
            }
        }
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("servers", Context.MODE_PRIVATE)

    private fun store(ctx: Context) {
        val array = JSONArray()
        list.forEach {
            array.put(
                JSONObject().put("id", it.id).put("name", it.name).put("host", it.host).put("port", it.port)
                    .put("user", it.user).put("useKey", it.useKey).put("favourite", it.favourite)
                    .put("production", it.production).put("notes", it.notes)
                    .put("elevation", it.elevation?.id).put("elevateCommand", it.elevateCommand),
            )
        }
        prefs(ctx).edit().putString("servers", array.toString()).apply()
    }
}
