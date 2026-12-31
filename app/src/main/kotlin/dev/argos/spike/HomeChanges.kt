package dev.argos.spike

import android.content.Context
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * The projects with work that is in no commit yet, for Home. What was last seen is
 * kept, so that it is there at once the next time, while git is asked again.
 * [known], [look] and what they hold are for the main thread only.
 */
object Uncommitted {
    /** [lines] is what was added and taken away, or null when it could not be counted. */
    data class Work(val branch: String?, val files: Int, val lines: Pair<Int, Int>?, val failed: Boolean = false)

    /** By the project's id. A project with nothing to commit is not in it. */
    val known = mutableStateMapOf<String, Work>()

    /** Git takes its time under proot: only the projects used last are looked at. */
    private const val PROJECTS = 12

    private const val COUNTS = "# counts"
    private const val COUNTED = "# counted"

    /** What is read to count the lines of new files, which git does not count: of one file, and of them all. */
    private const val FILE_LIMIT = 1L shl 20
    private const val TOTAL_LIMIT = 16L shl 20

    private var loaded = false
    private var looking = false
    private var again = false

    /** Asks git about each project, one after the other. Asked meanwhile, it looks once more at the end. */
    fun look(ctx: Context) {
        val app = ctx.applicationContext
        load(app)
        if (looking) {
            again = true
            return
        }
        looking = true
        val projects = Projects.recent.take(PROJECTS)
        known.keys.retainAll(projects.map { it.id }.toSet())
        Background.repositories.execute {
            try {
                projects.forEach { project ->
                    val asked = ask(app, project) ?: return@forEach
                    Background.main {
                        if (asked.files > 0 || asked.failed) known[project.id] = asked else known.remove(project.id)
                    }
                }
            } finally {
                Background.main {
                    looking = false
                    save(app)
                    if (again) {
                        again = false
                        look(app)
                    }
                }
            }
        }
    }

    /** Null when git could not even be started, which says nothing of the project. */
    private fun ask(ctx: Context, project: Project): Work? {
        val guest = Guest(ctx)
        // Most projects may be in no repository: that is seen without starting anything.
        val top = repository(guest.rootfs, project.path) ?: return Work(null, 0, null)
        val result = guest.run(command(project.path), timeoutSec = 60)
        return when (result.code) {
            0 -> read(result.output, top)
            -1 -> null
            else -> Work(null, 0, null, failed = true)
        }
    }

    /** The folder of the repository [path] is in, as the app sees it. */
    internal fun repository(rootfs: File, path: String): File? =
        generateSequence(File(rootfs, path)) { it.parentFile }
            .takeWhile { it != rootfs }
            .firstOrNull { Files.exists(File(it, ".git").toPath(), LinkOption.NOFOLLOW_LINKS) }

    /** The status, and after it the lines of each file that git already knows. */
    internal fun command(folder: String) =
        "${Changes.statusCommand(folder)} 2>/dev/null && printf '$COUNTS\\0' && " +
            "{ ${Changes.countCommand()} 2>/dev/null && printf '$COUNTED\\0'; true; }"

    internal fun read(text: String, top: File): Work {
        val parts = text.trimEnd('\n').split("$COUNTS\u0000", limit = 2)
        val report = Changes.read(parts[0])
        val counts = parts.getOrElse(1) { "" }
        val old = if (counts.endsWith("$COUNTED\u0000")) sum(counts.removeSuffix("$COUNTED\u0000")) else null
        val new = newLines(top, report.files.filter { it.kind == Changes.Kind.New }.map { it.path })
        return Work(report.branch, report.files.size, if (old == null || new == null) null else (old.first + new) to old.second)
    }

    /** Adds up `git diff --numstat -z`. A file that is not text has "-" for its lines. */
    private fun sum(text: String): Pair<Int, Int> {
        var added = 0
        var deleted = 0
        val parts = text.split('\u0000')
        var i = 0
        while (i < parts.size) {
            val fields = parts[i++].split('\t', limit = 3)
            if (fields.size < 3) continue
            added += fields[0].toIntOrNull() ?: 0
            deleted += fields[1].toIntOrNull() ?: 0
            // The two names of a renamed file are parts of their own, after it.
            if (fields[2].isEmpty()) i += 2
        }
        return added to deleted
    }

    /** The lines of the files at [paths]; one that is big or not text has none. Null when there is too much to read. */
    private fun newLines(top: File, paths: List<String>): Int? {
        var lines = 0
        var total = 0L
        for (path in paths) {
            val file = File(top, path)
            // A link may lead out of the Linux environment: it is not followed.
            if (!Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS) || file.length() > FILE_LIMIT) continue
            total += file.length()
            if (total > TOTAL_LIMIT) return null
            val bytes = try {
                file.readBytes()
            } catch (_: java.io.IOException) {
                continue
            }
            if (bytes.isEmpty() || bytes.take(8000).any { it == 0.toByte() }) continue
            lines += bytes.count { it == '\n'.code.toByte() } + if (bytes.last() == '\n'.code.toByte()) 0 else 1
        }
        return lines
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("uncommitted", Context.MODE_PRIVATE)

    private fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        try {
            val all = JSONObject(prefs(ctx).getString("projects", "{}") ?: "{}")
            all.keys().forEach { id ->
                val o = all.getJSONObject(id)
                val lines = if (o.has("added")) o.getInt("added") to o.getInt("deleted") else null
                known[id] = Work(o.optString("branch").ifEmpty { null }, o.getInt("files"), lines)
            }
        } catch (_: org.json.JSONException) {
            known.clear()
        }
    }

    private fun save(ctx: Context) {
        val all = JSONObject()
        known.filterValues { !it.failed }.forEach { (id, work) ->
            val o = JSONObject().put("branch", work.branch).put("files", work.files)
            work.lines?.let { o.put("added", it.first).put("deleted", it.second) }
            all.put(id, o)
        }
        prefs(ctx).edit().putString("projects", all.toString()).apply()
    }
}

/** How many projects are shown before the rest is asked for. */
private const val SHOWN = 4

/** The projects with changes to commit, each opening its changes. Nothing at all when there are none. */
@Composable
fun UncommittedSection() {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    val context = LocalContext.current
    var whole by rememberSaveable { mutableStateOf(false) }

    // Again when what is over Home closes, when a chat starts or ends, and slowly while one works.
    val working = Sessions.running.size + Chats.busyCount
    LaunchedEffect(Attention.front, Nav.stack.isEmpty(), working) {
        if (!Attention.front) return@LaunchedEffect
        Uncommitted.look(context)
        while (working > 0) {
            delay(60_000)
            Uncommitted.look(context)
        }
    }

    val found = Projects.recent.mapNotNull { project -> Uncommitted.known[project.id]?.let { project to it } }
    if (found.isEmpty()) return
    val shown = if (whole || found.size <= SHOWN + 1) found else found.take(SHOWN)
    Spacer(Modifier.height(m.sectionGap))
    Eyebrow(stringResource(R.string.home_changes), count = found.size)
    shown.forEachIndexed { index, (project, work) ->
        val files = when {
            work.failed -> stringResource(R.string.home_changes_failed)
            work.files == 1 -> stringResource(R.string.home_changes_file)
            else -> stringResource(R.string.home_changes_files, work.files)
        }
        ListRow(
            project.name,
            subtitle = listOfNotNull(files, work.branch).joinToString(" · "),
            divider = index < found.size - 1,
            trailing = {
                work.lines?.let { (added, deleted) ->
                    if (added > 0) Text("+$added", color = c.success, fontSize = 13.sp, maxLines = 1)
                    if (added > 0 && deleted > 0) Text(" ", fontSize = 13.sp)
                    if (deleted > 0) Text("−$deleted", color = c.error, fontSize = 13.sp, maxLines = 1)
                }
            },
        ) { Nav.push(Route.Changes(project.id)) }
    }
    if (shown.size < found.size) {
        ListRow(stringResource(R.string.home_changes_more, found.size - shown.size), divider = false) { whole = true }
    }
}
