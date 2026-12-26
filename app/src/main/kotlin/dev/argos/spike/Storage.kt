package dev.argos.spike

import android.content.Context
import android.net.ConnectivityManager
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.io.File
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/** What Argos takes of the phone's storage, and what of it can go. */
object Storage {
    class Report(val total: Long, val clis: Long, val projects: List<Pair<Project, Long>>, val attached: Long, val old: Long)

    /** Adds up a folder without following its links, which may lead out of it or round in circles. */
    internal fun size(folder: File): Long {
        var sum = 0L
        if (!folder.exists()) return 0
        Files.walkFileTree(
            folder.toPath(),
            object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (attrs.isRegularFile) sum += attrs.size()
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, e: java.io.IOException) = FileVisitResult.CONTINUE

                override fun postVisitDirectory(dir: Path, e: java.io.IOException?) = FileVisitResult.CONTINUE
            },
        )
        return sum
    }

    private fun attachments(ctx: Context, project: Project): File? =
        GuestFiles.file(ctx, Attachments.folder(project.path))?.takeIf { it.isDirectory && !Files.isSymbolicLink(it.toPath()) }

    /** Copies kept of conversations that are in no list any more. */
    private fun orphans(ctx: Context): List<File> {
        val known = History.list.map { it.id }.toSet() + Chats.list.map { it.id }
        return Chats.folder(ctx).listFiles().orEmpty().filter { it.name.removeSuffix(".new").removeSuffix(".json") !in known }
    }

    /** The versions of Claude Code left behind by updates; the last one stays, to go back to. */
    internal fun leftovers(claude: File): List<File> {
        val current = runCatching { File(claude, "current").canonicalFile.name }.getOrNull() ?: return emptyList()
        val others = claude.listFiles().orEmpty()
            .filter { it.isDirectory && !Files.isSymbolicLink(it.toPath()) && it.name != current && it.name.firstOrNull()?.isDigit() == true }
        val previous = others.filter { Updater.newer(current, it.name) }.maxWithOrNull { a, b -> if (Updater.newer(a.name, b.name)) 1 else -1 }
        return others.filter { it != previous }
    }

    /** Off the main thread. */
    fun report(ctx: Context, projects: List<Project>): Report {
        val root = Guest(ctx).rootfs
        val clis = File(root, "opt/argos/cli")
        return Report(
            size(ctx.dataDir),
            size(clis),
            projects.mapNotNull { p -> GuestFiles.file(ctx, p.path)?.let { p to size(it) } }.sortedByDescending { it.second },
            projects.sumOf { p -> attachments(ctx, p)?.let(::size) ?: 0 },
            leftovers(File(clis, "claude")).sumOf(::size) + orphans(ctx).sumOf { it.length() },
        )
    }

    /** Deletes the copies of the files that were sent along with messages. The phone's own files are not touched. */
    fun clearAttached(ctx: Context, projects: List<Project>) = projects.forEach { attachments(ctx, it)?.deleteInside() }

    fun clearOld(ctx: Context) {
        leftovers(File(Guest(ctx).rootfs, "opt/argos/cli/claude")).forEach(::wipe)
        orphans(ctx).forEach { it.delete() }
    }

    /** A folder and all in it. The one of Kotlin goes through links, and would empty what they lead to. */
    fun wipe(folder: File) {
        if (folder.isDirectory && !Files.isSymbolicLink(folder.toPath())) folder.deleteInside()
        folder.delete()
    }

    /** What is inside the folder. A link in it goes, and what it leads to stays. */
    private fun File.deleteInside() {
        listFiles().orEmpty().forEach {
            if (it.isDirectory && !Files.isSymbolicLink(it.toPath())) it.deleteInside()
            it.delete()
        }
    }
}

/** Large downloads wait for a network that is not paid by the megabyte, unless Settings says otherwise. */
object Metered {
    /** Whether a large download may start now. When not, the user is told why. */
    fun allows(ctx: Context): Boolean {
        if (!Settings.wifiOnly.value) return true
        val metered = now(ctx)
        if (metered) Toast.makeText(ctx, R.string.metered_blocked, Toast.LENGTH_LONG).show()
        return !metered
    }

    /** Whether the network in use is one of those. */
    fun now(ctx: Context): Boolean = ctx.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == true
}

fun megabytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1e9)
    bytes >= 1_000_000 -> "${bytes / 1_000_000} MB"
    else -> "${(bytes + 999) / 1000} KB"
}

@Composable
fun StorageScreen() {
    val m = LocalMetrics.current
    val context = LocalContext.current
    var report by remember { mutableStateOf<Storage.Report?>(null) }
    var asked by remember { mutableStateOf(0) }
    var clearing by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(asked) {
        val projects = Projects.list.toList()
        Background.net.execute {
            val found = runCatching { Storage.report(context, projects) }.getOrNull()
            Background.main { report = found }
        }
    }
    TopBar(stringResource(R.string.storage_title), onBack = { Nav.pop() })
    val now = report
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (now == null) {
            EmptyState(stringResource(R.string.storage_counting))
            return@Column
        }
        ListRow(stringResource(R.string.storage_total), meta = megabytes(now.total))
        ListRow(stringResource(R.string.set_clis), meta = megabytes(now.clis), divider = false)
        Eyebrow(stringResource(R.string.home_projects), Modifier.padding(top = m.sectionGap))
        now.projects.forEachIndexed { index, (project, size) ->
            ListRow(project.name, meta = megabytes(size), divider = index < now.projects.size - 1) { Nav.push(Route.Files(project.id)) }
        }
        Eyebrow(stringResource(R.string.storage_can_go), Modifier.padding(top = m.sectionGap))
        SettingRow(stringResource(R.string.storage_attached), hint = stringResource(R.string.storage_attached_hint)) {
            GhostButton(megabytes(now.attached), enabled = now.attached > 0) { clearing = "attached" }
        }
        SettingRow(stringResource(R.string.storage_old), hint = stringResource(R.string.storage_old_hint)) {
            GhostButton(megabytes(now.old), enabled = now.old > 0 && !Setup.running && Sessions.runningCount + Chats.busyCount == 0) { clearing = "old" }
        }
        Spacer(Modifier.fillMaxWidth().height(28.dp))
    }
    clearing?.let { what ->
        ConfirmSheet(
            stringResource(R.string.storage_clear), stringResource(if (what == "old") R.string.storage_old_hint else R.string.storage_attached_body),
            stringResource(R.string.storage_clear), onDismiss = { clearing = null },
        ) {
            clearing = null
            val projects = Projects.list.toList()
            Background.net.execute {
                if (what == "old") Background.main { Storage.clearOld(context) } else Storage.clearAttached(context, projects)
                Background.main { asked++ }
            }
        }
    }
}
