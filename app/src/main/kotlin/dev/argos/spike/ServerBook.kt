package dev.argos.spike

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64

/** Where a server's user name and password come from. The ids are those of the desktop Argos. */
enum class LoginSource(val id: String) {
    Own("own"), Shared("credential"), Group("group");

    companion object {
        fun byId(id: String?): LoginSource? = entries.firstOrNull { it.id == id }
    }
}

/** A login kept once and used by many servers. Its passwords, when saved, are in [Secrets] under its own id. */
data class SharedLogin(
    val id: String,
    val name: String,
    val user: String,
    val useKey: Boolean,
    val elevation: Elevation? = null,
    val elevateCommand: String = Servers.ELEVATE_COMMANDS.first(),
)

/** Servers that belong together. It may lend them its login, when they ask for it, and its gateway, unless they say otherwise. */
data class ServerGroup(val id: String, val name: String, val loginId: String = "", val gatewayId: String = "")

/** A port of the server's side reached at [localPort] of the phone, and only from the phone. */
data class Forward(val localPort: Int, val host: String, val port: Int, val name: String = "")

/** The servers with their logins and groups, and what a server comes to once those are looked up. */
class ServerBook(val servers: List<Server>, val logins: List<SharedLogin>, val groups: List<ServerGroup>) {
    fun group(server: Server): ServerGroup? = groups.firstOrNull { it.id == server.groupId }

    /** The shared login in force; null when the server has its own, or when the one it points at is gone. */
    fun login(server: Server): SharedLogin? = when (server.source) {
        LoginSource.Own -> null
        LoginSource.Shared -> logins.firstOrNull { it.id == server.loginId }
        LoginSource.Group -> group(server)?.let { g -> logins.firstOrNull { it.id == g.loginId } }
    }

    /** The server with the user name it is really signed in to as, or null when its shared login is gone. */
    fun effective(server: Server): Server? {
        if (server.source == LoginSource.Own) return server
        val login = login(server) ?: return null
        return server.copy(user = login.user, useKey = login.useKey, elevation = login.elevation, elevateCommand = login.elevateCommand)
    }

    /** Under which id the passwords in force are kept. */
    fun secretsId(server: Server): String = login(server)?.id ?: server.id

    /** The server to go through, or null for none. One step only: a gateway's own gateway is not followed. */
    fun gateway(server: Server): Server? {
        val id = server.gatewayId ?: group(server)?.gatewayId.orEmpty()
        if (id.isEmpty() || id == server.id) return null
        return servers.firstOrNull { it.id == id }
    }

    /** Whether the server should go through one that is no longer there: it is not reached directly instead. */
    fun gatewayGone(server: Server): Boolean {
        val id = server.gatewayId ?: group(server)?.gatewayId.orEmpty()
        return id.isNotEmpty() && id != server.id && servers.none { it.id == id }
    }

    /** The servers that sign in with [loginId], by themselves or through their group. */
    fun using(loginId: String): List<Server> = servers.filter { login(it)?.id == loginId }
}

/**
 * The servers as text, in the app's own list and in a backup. Whoever wrote it, what is
 * read goes on command lines, so an entry that Argos would not have made is left out.
 */
object ServerText {
    private fun line(text: String, max: Int = 80) = text.filter { !it.isISOControl() }.trim().take(max)

    fun validId(text: String) = text.isNotBlank() && text.length <= 128 && text.none { it.isISOControl() }

    /** A folder or a program on the server: any text, on one line; it is quoted where it is used. */
    fun path(text: String): String = line(text, 1024)

    fun write(s: Server): JSONObject = JSONObject().put("id", s.id).put("name", s.name).put("host", s.host).put("port", s.port)
        .put("user", s.user).put("useKey", s.useKey).put("favourite", s.favourite).put("production", s.production)
        .put("notes", s.notes).put("elevation", s.elevation?.id.orEmpty()).put("elevateCommand", s.elevateCommand)
        .put("group", s.groupId).put("source", s.source.id).put("login", s.loginId)
        .apply { s.gatewayId?.let { put("gateway", it) } }
        .put("tmux", s.tmux).put("folder", s.folder).put("clis", JSONObject(s.clis)).put("services", JSONArray(s.services))
        .put(
            "forwards",
            JSONArray().also { all ->
                s.forwards.forEach { all.put(JSONObject().put("localPort", it.localPort).put("host", it.host).put("port", it.port).put("name", it.name)) }
            },
        )

    fun server(o: JSONObject): Server? {
        val id = o.optString("id")
        val host = o.optString("host")
        val user = o.optString("user")
        val port = o.optInt("port", 22)
        val source = LoginSource.byId(o.optString("source")) ?: LoginSource.Own
        val good = validId(id) && Servers.validHost(host) && port in 1..65535 &&
            (Servers.validUser(user) || (user.isEmpty() && source != LoginSource.Own))
        if (!good) return null
        return Server(
            id, line(o.optString("name")).ifEmpty { host }, host, port, user, o.optBoolean("useKey", true),
            o.optBoolean("favourite"), o.optBoolean("production"), o.optString("notes").take(2000),
            Elevation.byId(o.optString("elevation")), Servers.elevateCommand(o.optString("elevateCommand")),
            groupId = o.optString("group"), source = source, loginId = o.optString("login"),
            gatewayId = if (o.has("gateway")) o.optString("gateway") else null,
            folder = path(o.optString("folder")),
            clis = o.optJSONObject("clis")?.let { c -> Cli.entries.map { it.id to path(c.optString(it.id)) }.filter { it.second.isNotEmpty() }.toMap() }.orEmpty(),
            services = strings(o.optJSONArray("services")).filter(Servers::validService).distinct().take(20),
            forwards = objects(o.optJSONArray("forwards")).mapNotNull(::forward).distinctBy { it.localPort },
            tmux = o.optBoolean("tmux"),
        )
    }

    fun forward(o: JSONObject): Forward? {
        val local = o.optInt("localPort")
        val port = o.optInt("port")
        val host = o.optString("host").ifEmpty { "localhost" }
        // Ports under 1024 are not an app's to open.
        if (local !in 1024..65535 || port !in 1..65535 || !Servers.validHost(host)) return null
        return Forward(local, host, port, line(o.optString("name")))
    }

    fun write(l: SharedLogin): JSONObject = JSONObject().put("id", l.id).put("name", l.name).put("user", l.user)
        .put("useKey", l.useKey).put("elevation", l.elevation?.id.orEmpty()).put("elevateCommand", l.elevateCommand)

    fun login(o: JSONObject): SharedLogin? {
        val id = o.optString("id")
        val user = o.optString("user")
        if (!validId(id) || !Servers.validUser(user)) return null
        return SharedLogin(
            id, line(o.optString("name")).ifEmpty { user }, user, o.optBoolean("useKey", true),
            Elevation.byId(o.optString("elevation")), Servers.elevateCommand(o.optString("elevateCommand")),
        )
    }

    fun write(g: ServerGroup): JSONObject = JSONObject().put("id", g.id).put("name", g.name).put("login", g.loginId).put("gateway", g.gatewayId)

    fun group(o: JSONObject): ServerGroup? {
        val name = line(o.optString("name"))
        if (!validId(o.optString("id")) || name.isEmpty()) return null
        return ServerGroup(o.optString("id"), name, o.optString("login"), o.optString("gateway"))
    }

    /** What the desktop calls these things, in the profile line of a `.argos` file. Null for a server a phone cannot use. */
    fun desktopServer(o: JSONObject): Server? {
        val source = LoginSource.byId(o.optString("authSource"))
            ?: if (o.optString("credentialId").isNotEmpty()) LoginSource.Shared else LoginSource.Own
        val clis = JSONObject().put("claude", o.optString("claudePath")).put("codex", o.optString("codexPath")).put("gemini", o.optString("agyPath"))
        val forwards = JSONArray()
        objects(o.optJSONArray("forwards")).forEach { f ->
            forwards.put(
                JSONObject().put("localPort", f.optInt("localPort")).put("host", f.optString("remoteHost"))
                    .put("port", f.optInt("remotePort")).put("name", f.optString("name")),
            )
        }
        val mine = JSONObject().put("id", o.optString("id")).put("name", o.optString("name")).put("host", o.optString("host").trim())
            .put("port", o.optInt("port", 22)).put("user", if (source == LoginSource.Own) o.optString("username").trim() else "")
            .put("useKey", o.optString("authType") != "password")
            .put("favourite", o.optBoolean("favorite")).put("production", o.optBoolean("production")).put("notes", o.optString("notes"))
            .put("elevation", o.optString("elevation")).put("elevateCommand", o.optString("elevateCommand"))
            .put("group", o.optString("groupId")).put("source", source.id).put("login", o.optString("credentialId"))
            .put("folder", o.optString("remotePath")).put("clis", clis)
            .put("services", o.optJSONArray("statusServices") ?: JSONArray()).put("forwards", forwards)
        if (o.has("jumpHostId")) mine.put("gateway", o.optString("jumpHostId").trim())
        return server(mine)
    }

    fun desktopLogin(o: JSONObject): SharedLogin? = login(
        JSONObject().put("id", o.optString("id")).put("name", o.optString("name")).put("user", o.optString("username").trim())
            .put("useKey", o.optString("authType") != "password")
            .put("elevation", o.optString("elevation")).put("elevateCommand", o.optString("elevateCommand")),
    )

    fun desktopGroup(o: JSONObject): ServerGroup? = group(
        JSONObject().put("id", o.optString("id")).put("name", o.optString("name"))
            .put("login", o.optString("credentialId")).put("gateway", o.optString("jumpHostId").trim()),
    )

    fun objects(array: JSONArray?): List<JSONObject> = array?.let { a -> (0 until a.length()).mapNotNull(a::optJSONObject) }.orEmpty()

    private fun strings(array: JSONArray?): List<String> = array?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
}

/** The ssh command lines. Pure, so that what goes on one can be tested. */
object SshLine {
    /**
     * Ask is ssh's own way with a server it does not know: it shows the key's
     * fingerprint and waits for a yes. One whose key changed it refuses.
     */
    private const val OPTIONS = "-o StrictHostKeyChecking=ask -o HashKnownHosts=no -o ServerAliveInterval=30 -o ConnectTimeout=20"

    /** For what runs behind the screen: a server whose key is not known yet is refused, and not asked about. */
    private const val BATCH = "-o StrictHostKeyChecking=yes -o ConnectTimeout=12"

    private fun way(server: Server, options: String): String =
        "ssh $options -p ${server.port}" + if (server.useKey) " -i ${Servers.KEY_PATH}" else ""

    /** The part up to and including the address. Both servers come with their login already looked up. */
    fun to(server: Server, gateway: Server?, extra: String = "", batch: Boolean = false, keys: Boolean = true): String = buildString {
        val options = if (!batch) OPTIONS else if (keys) "$BATCH -o BatchMode=yes" else BATCH
        append(way(server, options))
        if (gateway != null) {
            // Written out and not left to -J, which would not hand these options on to the first step.
            append(" -o ").append(Guest.quote("ProxyCommand=${way(gateway, options)} -W [%h]:%p ${gateway.user}@${gateway.host}"))
        }
        if (extra.isNotEmpty()) append(" ").append(extra)
        append(" ").append(server.user).append("@").append(server.host)
    }

    /** What to run on the server: [program], or a shell, in the server's folder. Null for a plain sign-in. */
    fun remote(folder: String, program: String?, tmux: String? = null): String? {
        if (tmux != null) {
            val start = if (folder.isBlank()) "" else "cd ${place(folder)}; "
            val inside = if (program == null) "" else " \"\$SHELL\" -lc ${Guest.quote(program)}"
            // Where there is no tmux it is as if it had not been asked for.
            return start + "command -v tmux >/dev/null 2>&1 && exec tmux new-session -A -s $tmux$inside; " +
                "exec \$SHELL -l" + if (program == null) "" else "c ${Guest.quote(program)}"
        }
        if (folder.isBlank() && program == null) return null
        val go = if (folder.isBlank()) "" else "cd ${place(folder)} && "
        // A login shell on the far side, so that a CLI is found wherever it was installed.
        if (program != null) return "exec \$SHELL -lc ${Guest.quote(go + program)}"
        // A folder that is not there must not keep the user out.
        return "cd ${place(folder)}; exec \$SHELL -l"
    }

    /** A path for the far shell: quoted, but for the "~" at its start, which only means home unquoted. */
    fun place(path: String): String = when {
        path == "~" -> "~"
        path.startsWith("~/") -> "~/" + Guest.quote(path.drop(2))
        else -> Guest.quote(path)
    }
}

/** The servers whose key the phone knows: ssh's own file, read and rewritten line by line. */
object KnownHosts {
    class Entry(val names: List<String>, val type: String, val fingerprint: String)

    /** As ssh names a server in the file. */
    fun name(host: String, port: Int): String = if (port == 22) host else "[$host]:$port"

    fun read(text: String): List<Entry> = text.lines().mapNotNull(::entry)

    private fun entry(line: String): Entry? {
        val parts = line.trim().split(Regex("\\s+"))
        if (parts.size < 3 || parts[0].startsWith("#") || parts[0].startsWith("@")) return null
        val print = try {
            fingerprint(Base64.getDecoder().decode(parts[2]))
        } catch (_: IllegalArgumentException) {
            return null
        }
        return Entry(parts[0].split(','), parts[1].removePrefix("ssh-").uppercase(), print)
    }

    private fun fingerprint(key: ByteArray): String =
        "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(key))

    /** The file without what it says of [name]. */
    fun without(text: String, name: String): String = text.lines().mapNotNull { line ->
        val names = entry(line)?.names ?: return@mapNotNull line
        if (name !in names) return@mapNotNull line
        val left = names - name
        if (left.isEmpty()) null else left.joinToString(",") + line.trimStart().substring(line.trimStart().indexOfFirst { it.isWhitespace() })
    }.joinToString("\n")
}
