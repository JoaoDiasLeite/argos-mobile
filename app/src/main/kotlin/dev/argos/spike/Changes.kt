package dev.argos.spike

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * What changed in a project since its last commit, to look at. Nothing here
 * changes the repository: committing and pushing are done in a terminal, or by
 * the CLI.
 */
object Changes {
    enum class Kind(val letter: String) { New("+"), Changed("~"), Deleted("−"), Renamed("→"), Conflict("!") }

    /** [path] and [from] are written from the repository's root. */
    data class Entry(val path: String, val kind: Kind, val from: String? = null)

    data class Report(val branch: String?, val ahead: Int, val behind: Int, val files: List<Entry>)

    /** A repository may name programs for git to run while it only looks; none of them is. */
    private const val GIT = "GIT_OPTIONAL_LOCKS=0 git -c core.fsmonitor=false -c core.quotePath=false --no-pager"

    /** The diff of a repository without commits is against nothing at all. */
    private const val EMPTY = "4b825dc642cb6eb9a060e54bf8d69288fbee4904"

    internal fun statusCommand(folder: String) =
        "cd ${Guest.quote(folder)} && $GIT status --porcelain=v2 --branch -z --untracked-files=all"

    internal fun diffCommand(folder: String, entry: Entry): String {
        val show = "$GIT diff --no-color --no-ext-diff --no-textconv"
        val path = Guest.quote(entry.path)
        val into = "cd ${Guest.quote(folder)} && cd \"\$(git rev-parse --show-toplevel)\" && "
        if (entry.kind == Kind.New) return "$into$show --no-index -- /dev/null $path"
        val paths = listOfNotNull(entry.from, entry.path).joinToString(" ") { Guest.quote(":(literal)$it") }
        return "${into}B=\$(git rev-parse -q --verify HEAD || echo $EMPTY); $show -M \$B -- $paths"
    }

    /** The lines added to and taken from each file git knows, in the whole repository of the current folder. */
    internal fun countCommand() =
        "B=\$(git rev-parse -q --verify HEAD || echo $EMPTY); $GIT diff --numstat -z --no-relative --no-ext-diff --no-textconv -M \$B --"

    /** Reads `git status --porcelain=v2 --branch -z`. */
    internal fun read(text: String): Report {
        var branch: String? = null
        var ahead = 0
        var behind = 0
        val files = mutableListOf<Entry>()
        val parts = text.trimEnd('\n').split('\u0000')
        var i = 0
        while (i < parts.size) {
            val part = parts[i++]
            when {
                part.startsWith("# branch.head ") -> branch = part.substringAfter("# branch.head ").takeIf { it != "(detached)" }
                part.startsWith("# branch.ab ") -> part.split(' ').let {
                    ahead = it.getOrNull(2)?.toIntOrNull() ?: 0
                    behind = -(it.getOrNull(3)?.toIntOrNull() ?: 0)
                }
                part.startsWith("? ") -> files += Entry(part.drop(2), Kind.New)
                part.startsWith("u ") -> files += Entry(part.split(' ', limit = 11).last(), Kind.Conflict)
                part.startsWith("1 ") -> {
                    val fields = part.split(' ', limit = 9)
                    val kind = when {
                        'D' in fields[1] -> Kind.Deleted
                        else -> Kind.Changed
                    }
                    files += Entry(fields.last(), kind)
                }
                // The name it had is a part of its own, after it.
                part.startsWith("2 ") -> files += Entry(part.split(' ', limit = 10).last(), Kind.Renamed, parts.getOrNull(i++))
            }
        }
        return Report(branch, ahead, behind, files.sortedBy { it.path.lowercase() })
    }

    /** Null when the folder is in no repository, or git could not say. Off the main thread. */
    fun of(ctx: Context, project: Project): Report? {
        val result = Guest(ctx).run(statusCommand(project.path), timeoutSec = 60)
        return if (result.code == 0) read(result.output) else null
    }

    /** The lines of what changed in a file. Off the main thread. */
    fun diff(ctx: Context, project: Project, entry: Entry): List<String> =
        body(Guest(ctx).run(diffCommand(project.path, entry), timeoutSec = 60).output)

    /** Without the lines git puts before the first change; whole when it has no change to show, as for an image. */
    internal fun body(diff: String): List<String> {
        val lines = diff.trimEnd('\n').lines()
        val first = lines.indexOfFirst { it.startsWith("@@") }
        return if (first < 0) lines.filter { it.isNotBlank() } else lines.drop(first)
    }
}

@Composable
fun ChangesScreen(project: Project) {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    val context = LocalContext.current
    var report by remember { mutableStateOf<Changes.Report?>(null) }
    var asked by remember { mutableStateOf(0) }
    var looking by remember { mutableStateOf(true) }

    // Seen again after a file was read, or the app was left: a CLI may have changed more.
    LaunchedEffect(asked, Attention.front) {
        looking = true
        Background.io.execute {
            val found = Changes.of(context, project)
            Background.main {
                report = found
                looking = false
            }
        }
    }
    TopBar(stringResource(R.string.changes_title), onBack = { Nav.pop() }, chip = project.name) {
        IconBtn(Icons.Refresh, stringResource(R.string.action_refresh)) { asked++ }
    }
    val now = report
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (now == null) {
            EmptyState(stringResource(if (looking) R.string.changes_looking else R.string.changes_no_repository))
            return@Column
        }
        val away = listOfNotNull(
            stringResource(R.string.changes_ahead, now.ahead).takeIf { now.ahead > 0 },
            stringResource(R.string.changes_behind, now.behind).takeIf { now.behind > 0 },
        )
        ListRow(
            now.branch ?: stringResource(R.string.changes_detached),
            subtitle = away.joinToString(" · ").ifEmpty { null },
            divider = now.files.isNotEmpty(),
        )
        if (now.files.isEmpty()) EmptyState(stringResource(R.string.changes_none))
        now.files.forEachIndexed { index, entry ->
            ListRow(
                entry.path.substringAfterLast('/'),
                subtitle = (entry.from?.let { "$it → " } ?: "") + entry.path,
                subtitleMono = true,
                divider = index < now.files.size - 1,
                leading = {
                    Text(
                        entry.kind.letter,
                        color = when (entry.kind) {
                            Changes.Kind.New -> c.success
                            Changes.Kind.Deleted, Changes.Kind.Conflict -> c.error
                            else -> c.warn
                        },
                        fontSize = 15.sp, fontFamily = FontFamily.Monospace,
                    )
                },
            ) { Nav.push(Route.Change(project.id, entry)) }
        }
        Helper(stringResource(R.string.changes_helper), Modifier.padding(horizontal = m.gutter, vertical = 14.dp))
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
fun ChangeScreen(project: Project, entry: Changes.Entry) {
    val context = LocalContext.current
    var lines by remember(entry) { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(entry) {
        Background.io.execute {
            val found = Changes.diff(context, project, entry)
            Background.main { lines = found }
        }
    }
    TopBar(entry.path.substringAfterLast('/'), onBack = { Nav.pop() })
    val shown = lines
    if (shown == null) EmptyState(stringResource(R.string.changes_looking)) else TextLines(shown, diff = true)
}

/** Lines of a file or of a diff, each drawn only when it is on screen: a file may have many. */
@Composable
fun TextLines(
    lines: List<String>,
    diff: Boolean,
    state: LazyListState = rememberLazyListState(),
    /** A line with its colours, by its number, when it has any. */
    coloured: ((Int) -> AnnotatedString)? = null,
) {
    val c = LocalArgos.current
    SelectionContainer {
        LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(vertical = 8.dp)) {
            itemsIndexed(lines) { index, line ->
                val color: Color = when {
                    !diff -> c.text0
                    line.startsWith("+") -> c.success
                    line.startsWith("-") -> c.error
                    line.startsWith("@@") -> c.text2
                    else -> c.text1
                }
                val back = if (diff && (line.startsWith("+") || line.startsWith("-"))) color.copy(alpha = 0.10f) else Color.Transparent
                Box(Modifier.fillMaxWidth().background(back).padding(horizontal = 12.dp)) {
                    // A line without end, as of a file made by a program, is not laid out whole.
                    val shown = if (coloured == null || line.isEmpty()) AnnotatedString(line.take(2000).ifEmpty { " " }) else coloured(index)
                    Text(shown.subSequence(0, minOf(shown.length, 2000)), color = color, fontSize = 12.sp, lineHeight = 17.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}
