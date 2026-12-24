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
 * It never opens the file's secrets envelope and never asks for its
 * passphrase: no password, key or login travels this way. A server that signs
 * in with a key on the desktop signs in here with the phone's own key.
 */
object ProfileImport {
    /** What a file holds, read and waiting for a yes. */
    class Found(val servers: List<Server>, val skipped: Int, val mode: String?, val palette: String?, val compact: Boolean?) {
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
        val servers = mutableListOf<Server>()
        var skipped = 0
        val hosts = profile.optJSONArray("sshHosts")
        for (i in 0 until (hosts?.length() ?: 0)) {
            val o = hosts?.optJSONObject(i) ?: continue
            val host = o.optString("host").trim()
            val user = o.optString("username").trim()
            val port = o.optInt("port", 22)
            val id = o.optString("id")
            // A server that takes its login from a shared credential has no user name of its own.
            if (id.isBlank() || !Servers.validHost(host) || !Servers.validUser(user) || port !in 1..65535) {
                skipped++
                continue
            }
            servers += Server(
                id, o.optString("name").trim().take(80).ifBlank { host }, host, port, user,
                useKey = o.optString("authType") != "password",
                favourite = o.optBoolean("favorite"),
                production = o.optBoolean("production"),
                notes = o.optString("notes").take(2000),
                elevation = Elevation.byId(o.optString("elevation")),
                elevateCommand = Servers.elevateCommand(o.optString("elevateCommand")),
            )
        }
        val ui = profile.optJSONObject("json")?.optJSONObject("config.json")?.optJSONObject("ui")
        return Found(
            servers, skipped,
            mode = ui?.optString("mode")?.takeIf { it in setOf("system", "light", "dark") },
            palette = ui?.optString("palette")?.takeIf { id -> Palettes.all.any { it.id == id } },
            compact = ui?.optString("density")?.takeIf { it.isNotEmpty() }?.let { it == "compact" },
        )
    }

    /** Adds the servers, replacing the ones a previous import brought, and the appearance if asked. */
    fun apply(ctx: Context, what: Found, appearance: Boolean) {
        what.servers.forEach { server ->
            // What was set on the phone stays: only the address and the name follow the desktop.
            val mine = Servers.byId(server.id)
            Servers.save(ctx, if (mine == null) server else server.copy(
                useKey = mine.useKey, favourite = mine.favourite,
                elevation = mine.elevation ?: server.elevation,
                elevateCommand = if (mine.elevation != null) mine.elevateCommand else server.elevateCommand,
            ))
        }
        if (appearance) {
            what.mode?.let { Settings.themeMode.value = it }
            what.palette?.let { Settings.palette.value = it }
            what.compact?.let { Settings.compact.value = it }
        }
        done = what.servers.size
        found = null
    }
}
