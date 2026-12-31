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
    /** The group it is listed under; "" for none. */
    val groupId: String = "",
    /** Whose login it is. With any but its own, [user] and the four fields of the login here are not used; see [ServerBook]. */
    val source: LoginSource = LoginSource.Own,
    val loginId: String = "",
    /** The server it is reached through: null follows the group, "" is none. */
    val gatewayId: String? = null,
    /** Where a terminal or a CLI starts there; "" is the home folder. */
    val folder: String = "",
    /** Where a CLI is on the server, by the CLI's id, when its shell does not find it. */
    val clis: Map<String, String> = emptyMap(),
    /** The services its status shows; empty takes the usual ones. */
    val services: List<String> = emptyList(),
    val forwards: List<Forward> = emptyList(),
    /** What runs there is kept by tmux, and is found again when the connection is lost. */
    val tmux: Boolean = false,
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
    val logins = mutableStateListOf<SharedLogin>()
    val groups = mutableStateListOf<ServerGroup>()

    val book: ServerBook get() = ServerBook(list, logins, groups)

    /** "deploy@10.0.0.12:22", with the user name in force; without one when its shared login is gone. */
    fun address(server: Server): String = book.effective(server)?.address ?: "${server.host}:${server.port}"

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
            fun stored(key: String) = ServerText.objects(JSONArray(prefs(ctx).getString(key, "[]")))
            logins += stored("logins").mapNotNull(ServerText::login)
            groups += stored("groups").mapNotNull(ServerText::group)
            list += stored("servers").mapNotNull(ServerText::server)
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
        val own = server.source == LoginSource.Own
        if (!own || server.useKey) Secrets.forget(ctx, server.id, Secrets.Slot.Login)
        if (!own || server.sudo != Elevation.Other) Secrets.forget(ctx, server.id, Secrets.Slot.Elevation)
        if (index < 0) list += server else list[index] = server
        states.remove(server.id)
        store(ctx)
    }

    fun saveLogin(ctx: Context, login: SharedLogin) {
        val index = logins.indexOfFirst { it.id == login.id }
        if (index >= 0 && logins[index].user != login.user) Secrets.forget(ctx, login.id)
        if (login.useKey) Secrets.forget(ctx, login.id, Secrets.Slot.Login)
        if (login.elevation != Elevation.Other) Secrets.forget(ctx, login.id, Secrets.Slot.Elevation)
        if (index < 0) logins += login else logins[index] = login
        store(ctx)
    }

    fun removeLogin(ctx: Context, login: SharedLogin) {
        logins.removeAll { it.id == login.id }
        Secrets.forget(ctx, login.id)
        store(ctx)
    }

    fun saveGroup(ctx: Context, group: ServerGroup) {
        val index = groups.indexOfFirst { it.id == group.id }
        if (index < 0) groups += group else groups[index] = group
        store(ctx)
    }

    /** Its servers stay, in no group. One that took the group's login has none until it is edited. */
    fun removeGroup(ctx: Context, group: ServerGroup) {
        groups.removeAll { it.id == group.id }
        list.indices.forEach { if (list[it].groupId == group.id) list[it] = list[it].copy(groupId = "") }
        store(ctx)
    }

    /**
     * Takes in what a file brought. A saved password was given for the servers its login had
     * then: when a file adds one to them, or moves one, the password is forgotten, or the
     * file could have it sent to a machine of its choosing.
     */
    fun bringIn(ctx: Context, servers: List<Server>, logins: List<SharedLogin>, groups: List<ServerGroup>) {
        fun places() = book.let { b -> this.logins.associate { login -> login.id to b.using(login.id).map { "${it.id} ${it.host}:${it.port}" }.toSet() } }
        val before = places()
        logins.forEach { saveLogin(ctx, it) }
        groups.forEach { saveGroup(ctx, it) }
        servers.forEach { save(ctx, it) }
        places().forEach { (id, now) -> if ((now - before[id].orEmpty()).isNotEmpty()) Secrets.forget(ctx, id) }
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
        private fun now() = byId(id)?.let { book.effective(it) }
        private fun kept() = byId(id)?.let { book.secretsId(it) } ?: id
        override fun login() = Secrets.get(app, kept(), Secrets.Slot.Login)
        override fun elevation() = when (now()?.sudo) {
            Elevation.Login -> login()
            Elevation.Other -> Secrets.get(app, kept(), Secrets.Slot.Elevation)
            else -> null
        }
        override fun elevateCommand() = Servers.elevateCommand(now()?.elevateCommand)
    }

    /** Keeps what was typed for [kind] in the place it is read from next time. */
    fun saveSecret(ctx: Context, server: Server, kind: SecretPrompt.Kind, secret: String) {
        val sudo = book.effective(server)?.sudo ?: return
        val slot = when {
            kind == SecretPrompt.Kind.Login -> Secrets.Slot.Login
            sudo == Elevation.Login -> Secrets.Slot.Login
            else -> Secrets.Slot.Elevation
        }
        val login = book.login(server)
        if (slot == Secrets.Slot.Elevation && sudo != Elevation.Other) {
            if (login != null) saveLogin(ctx, login.copy(elevation = Elevation.Other)) else save(ctx, server.copy(elevation = Elevation.Other))
        }
        Secrets.put(ctx, book.secretsId(server), slot, secret)
    }

    /** A systemd unit's name, closely enough: nothing a shell would read. */
    fun validService(text: String) = Regex("[A-Za-z0-9][A-Za-z0-9_.@-]{0,62}").matches(text)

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

    /** Whether everything a connection to [server] needs is there: its login, and its gateway with a login too. */
    fun ready(server: Server): Boolean {
        val book = book
        return book.effective(server) != null && !book.gatewayGone(server) && book.gateway(server).let { it == null || book.effective(it) != null }
    }

    /** The guest command that opens a terminal on [server], or runs [cli] there. Null when it is not [ready]. */
    /** [remote] run there in a terminal. */
    fun sshRun(server: Server, remote: String): String? {
        if (!ready(server)) return null
        val book = book
        return "{ $NEED_SSH; } && ${SshLine.to(book.effective(server) ?: return null, book.gateway(server)?.let(book::effective), "-t")} ${Guest.quote(remote)}"
    }

    /** [remote] run there behind the screen; see [RemoteRun]. */
    fun sshQuiet(server: Server, remote: String): String? = quiet(server, remote, "-n")

    /** The same, with the file [from] of the guest as what [remote] reads. A password is asked on the terminal, not there. */
    fun sshTake(server: Server, remote: String, from: String): String? = quiet(server, remote, "-T")?.let { "$it < ${Guest.quote(from)}" }

    /** The file service of the server, on ssh's own two streams; see [SftpLink]. */
    fun sshFiles(server: Server): String? = quiet(server, "sftp", "-T -o ServerAliveInterval=15 -s")

    private fun quiet(server: Server, remote: String, extra: String): String? {
        if (!ready(server)) return null
        val book = book
        val to = book.effective(server) ?: return null
        val through = book.gateway(server)?.let(book::effective)
        // With a password somewhere on the way ssh must be let ask for it, to be answered.
        val keys = to.useKey && through?.useKey != false
        return "{ $NEED_SSH; } && ${SshLine.to(to, through, extra, batch = true, keys = keys)} ${Guest.quote(remote)}"
    }

    /** Holds [forward] open, on the phone's own address alone. */
    fun sshTunnel(server: Server, forward: Forward): String? {
        if (!ready(server)) return null
        val book = book
        val way = "-N -o ExitOnForwardFailure=yes -L 127.0.0.1:${forward.localPort}:${forward.host}:${forward.port}"
        return "{ $NEED_SSH; } && ${SshLine.to(book.effective(server) ?: return null, book.gateway(server)?.let(book::effective), way)}"
    }

    fun sshCommand(server: Server, cli: Cli? = null): String? {
        if (!ready(server)) return null
        val book = book
        val program = cli?.let { server.clis[it.id]?.takeIf(String::isNotBlank)?.let(SshLine::place) ?: it.command }
        val remote = SshLine.remote(server.folder, program, if (server.tmux) "argos" + cli?.let { "-" + it.id }.orEmpty() else null)
        val ssh = SshLine.to(book.effective(server) ?: return null, book.gateway(server)?.let(book::effective), if (remote == null) "" else "-t")
        return "{ $NEED_SSH; } && $ssh" + if (remote == null) "" else " " + Guest.quote(remote)
    }

    /** The file where ssh keeps the keys of the servers it knows, seen from outside the Linux environment. */
    private fun knownFile(ctx: Context) = File(Guest(ctx).rootfs, "root/.ssh/known_hosts")

    fun known(ctx: Context): List<KnownHosts.Entry> = try {
        KnownHosts.read(knownFile(ctx).readText())
    } catch (_: Exception) {
        emptyList()
    }

    /** Forgets the key of a server: the next connection shows the one it has and asks. */
    fun forgetKey(ctx: Context, name: String) {
        try {
            val file = knownFile(ctx)
            file.writeText(KnownHosts.without(file.readText(), name))
        } catch (_: Exception) {
            // Nothing known, nothing to forget.
        }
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
        fun <T> text(items: List<T>, write: (T) -> JSONObject) = JSONArray().also { all -> items.forEach { all.put(write(it)) } }.toString()
        prefs(ctx).edit()
            .putString("servers", text(list) { ServerText.write(it) })
            .putString("logins", text(logins) { ServerText.write(it) })
            .putString("groups", text(groups) { ServerText.write(it) })
            .apply()
    }
}
