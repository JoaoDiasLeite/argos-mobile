package dev.argos.spike

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.InputStream
import java.io.Reader
import java.util.zip.GZIPInputStream

/**
 * Reads a `.argos` file, the one the desktop Argos writes in Settings (export
 * profile, personal or team), and takes from it what a phone can use: the
 * servers, as an address and a user name, and the appearance.
 *
 * The file's closed part is opened only when the user gives its passphrase, and
 * only the servers' passwords are taken from it (see [Envelope]). No key and no
 * account travels: a server that signs in with a key on the desktop signs in
 * here with the phone's own key.
 */
object ProfileImport {
    /** What a file holds, read and waiting for a yes. */
    class Found(
        val servers: List<Server>,
        val logins: List<SharedLogin>,
        val groups: List<ServerGroup>,
        val skipped: Int,
        val mode: String?,
        val palette: String?,
        val compact: Boolean?,
        /** The passwords, closed; null when the file has none. */
        val sealed: JSONObject? = null,
    ) {
        val appearance: Boolean get() = mode != null || palette != null || compact != null
    }

    enum class Problem { NotArgos, Unreadable, Empty }

    var busy by mutableStateOf(false)
        private set
    var found by mutableStateOf<Found?>(null)
    var problem by mutableStateOf<Problem?>(null)

    /** How many servers the last import added or updated, for one message. */
    var done by mutableStateOf<Int?>(null)

    /** A profile line carries the sprints and the planner too: large, but never this large. */
    private const val LINE_LIMIT = 48 * 1024 * 1024

    fun read(open: () -> InputStream?) {
        if (busy) return
        busy = true
        Background.net.execute {
            var result: Found? = null
            var failure: Problem? = null
            try {
                val stream = open() ?: throw IllegalStateException()
                stream.use { raw ->
                    val reader = GZIPInputStream(raw).reader(Charsets.UTF_8).buffered()
                    val header = JSONObject(line(reader) ?: "")
                    if (header.optString("format") != "argos-profile") {
                        failure = Problem.NotArgos
                    } else {
                        // The profile line comes first; the chats and projects after it stay unread.
                        var profile: JSONObject? = null
                        for (i in 0 until 4) {
                            val text = line(reader) ?: break
                            val json = JSONObject(text)
                            if (json.optString("type") == "profile") {
                                profile = json
                                break
                            }
                        }
                        val picked = profile?.let(::pick)
                        if (picked == null || (picked.servers.isEmpty() && !picked.appearance)) {
                            failure = Problem.Empty
                        } else {
                            result = picked
                        }
                    }
                }
            } catch (_: java.util.zip.ZipException) {
                failure = Problem.NotArgos
            } catch (_: Exception) {
                failure = Problem.Unreadable
            }
            Background.main {
                busy = false
                found = result
                problem = failure
            }
        }
    }

    private fun line(reader: Reader): String? {
        val out = StringBuilder()
        while (true) {
            val c = reader.read()
            if (c < 0) return if (out.isEmpty()) null else out.toString()
            if (c == '\n'.code) return out.toString()
            if (out.length >= LINE_LIMIT) throw IllegalStateException("line too long")
            out.append(c.toChar())
        }
    }

    private fun pick(profile: JSONObject): Found {
        val hosts = ServerText.objects(profile.optJSONArray("sshHosts"))
        val servers = hosts.mapNotNull(ServerText::desktopServer).distinctBy { it.id }
        val logins = ServerText.objects(profile.optJSONArray("sshCredentials")).mapNotNull(ServerText::desktopLogin).distinctBy { it.id }
        val files = profile.optJSONObject("json")
        val groups = ServerText.objects(files?.optJSONObject("ssh-groups.json")?.optJSONArray("groups"))
            .mapNotNull(ServerText::desktopGroup).distinctBy { it.id }
        val ui = files?.optJSONObject("config.json")?.optJSONObject("ui")
        return Found(
            servers, logins, groups, hosts.size - servers.size,
            mode = ui?.optString("mode")?.takeIf { it in setOf("system", "light", "dark") },
            palette = ui?.optString("palette")?.takeIf { id -> Palettes.all.any { it.id == id } },
            compact = ui?.optString("density")?.takeIf { it.isNotEmpty() }?.let { it == "compact" },
            sealed = profile.optJSONObject("secrets"),
        )
    }

    /** The passphrase given does not open the file. */
    var wrong by mutableStateOf(false)

    /** As [apply], with the servers' passwords. Nothing is brought in when [passphrase] is not the one. */
    fun applyWith(ctx: Context, what: Found, appearance: Boolean, passphrase: String) {
        val sealed = what.sealed ?: return
        if (busy) return
        busy = true
        wrong = false
        val app = ctx.applicationContext
        Background.net.execute {
            val passwords = Envelope.open(sealed, passphrase)
            Background.main {
                busy = false
                wrong = passwords == null
                if (passwords == null || found !== what) return@main
                apply(app, what, appearance)
                // Only for what came in this file, and in the place each is looked for.
                val known = what.logins.map { it.id } + what.servers.filter { it.source == LoginSource.Own }.map { it.id }
                passwords.filterKeys { it in known }.forEach { (id, one) ->
                    if (one.login.isNotEmpty()) Secrets.put(app, id, Secrets.Slot.Login, one.login)
                    if (one.elevation.isNotEmpty()) Secrets.put(app, id, Secrets.Slot.Elevation, one.elevation)
                }
            }
        }
    }

    /** Adds the servers, replacing the ones a previous import brought, and the appearance if asked. */
    fun apply(ctx: Context, what: Found, appearance: Boolean) {
        val servers = what.servers.map { server ->
            // What was set on the phone stays: the rest follows the desktop.
            val mine = Servers.byId(server.id) ?: return@map server
            server.copy(
                useKey = mine.useKey, favourite = mine.favourite,
                elevation = mine.elevation ?: server.elevation,
                elevateCommand = if (mine.elevation != null) mine.elevateCommand else server.elevateCommand,
                folder = mine.folder.ifBlank { server.folder },
                clis = server.clis + mine.clis,
                services = mine.services.ifEmpty { server.services },
                forwards = mine.forwards.ifEmpty { server.forwards },
            )
        }
        val logins = what.logins.map { login ->
            val mine = Servers.logins.firstOrNull { it.id == login.id } ?: return@map login
            login.copy(useKey = mine.useKey, elevation = mine.elevation ?: login.elevation)
        }
        Servers.bringIn(ctx, servers, logins, what.groups)
        if (appearance) {
            what.mode?.let { Settings.themeMode.value = it }
            what.palette?.let { Settings.palette.value = it }
            what.compact?.let { Settings.compact.value = it }
        }
        done = what.servers.size
        found = null
    }
}
