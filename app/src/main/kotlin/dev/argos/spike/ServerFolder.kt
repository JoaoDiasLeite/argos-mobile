package dev.argos.spike

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The most of a file that is read into the app; a longer one is fetched for another. */
private const val READABLE = 512 * 1024

/** A larger file is not fetched at a touch: what to do with it is asked. */
private const val AT_A_TOUCH = 5_000_000L

/** What was seen of a server's folders: shown at once on the way back, and looked at again behind it. */
class SeenFolder {
    /** Its full path, once the server said it. */
    var path by mutableStateOf<String?>(null)
    var entries by mutableStateOf<List<Sftp.Entry>?>(null)
    val scroll = LazyListState()

    companion object {
        private const val KEPT = 40
        private val all = object : LinkedHashMap<String, SeenFolder>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: Map.Entry<String, SeenFolder>) = size > KEPT
        }

        fun of(serverId: String, path: String): SeenFolder = all.getOrPut("$serverId $path") { SeenFolder() }
    }
}

/** A text file of a server, for [TextScreen]. */
class RemoteFile(private val ctx: Context, private val server: Server, private val path: String) : TextSource {
    override val id = "sftp:${server.id}:$path"
    override val name = Sftp.shown(Sftp.name(path))
    override val chip = server.name

    override fun load(then: (TextSource.Loaded) -> Unit) {
        val known = fetched?.takeIf { it.first == id }?.second
        fetched = null
        if (known != null) return then(TextSource.Loaded.Found(known, GuestText.stamp(known)))
        SftpLinks.ask(ctx, server, again = true, { it.read(path, READABLE) }) { end ->
            then(
                end.fold(
                    { if (it == null) TextSource.Loaded.Failed() else TextSource.Loaded.Found(it, GuestText.stamp(it)) },
                    { TextSource.Loaded.Failed(SftpLinks.why(ctx, it)) },
                ),
            )
        }
    }

    override fun save(bytes: ByteArray, seen: String?, then: (TextSource.Saved) -> Unit) =
        SftpLinks.ask(
            ctx, server, again = false,
            { sftp ->
                val same = seen == null || try {
                    sftp.read(path, READABLE)?.let(GuestText::stamp) == seen
                } catch (e: Sftp.Refused) {
                    if (e.code != Sftp.NO_FILE) throw e
                    false
                }
                if (same) put(sftp, bytes)
                same
            },
        ) { end ->
            then(
                end.fold(
                    { if (it) TextSource.Saved.Done(GuestText.stamp(bytes)) else TextSource.Saved.Changed },
                    { TextSource.Saved.Failed(SftpLinks.why(ctx, it)) },
                ),
            )
        }

    /** One that is gone by now, and is to be written anyway, is made again. */
    private fun put(sftp: Sftp, bytes: ByteArray) = try {
        sftp.overwrite(path, bytes)
    } catch (e: Sftp.Refused) {
        if (e.code != Sftp.NO_FILE) throw e
        sftp.create(path)
        sftp.overwrite(path, bytes)
    }

    companion object {
        /** What the folder read to know that it is a text, so that it is not fetched twice. */
        private var fetched: Pair<String, ByteArray>? = null

        fun open(server: Server, path: String, bytes: ByteArray) {
            fetched = "sftp:${server.id}:$path" to bytes
            Nav.push(Route.RemoteFile(server.id, path))
        }
    }
}

@Composable
fun RemoteFileScreen(server: Server, path: String) {
    val context = LocalContext.current
    val source = remember(server, path) { RemoteFile(context.applicationContext, server, path) }
    TextScreen(source)
}

/** The size of what is there, in the units of the rest of the app. */
private fun size(bytes: Long): String = if (bytes < 1000) "$bytes B" else megabytes(bytes)

/** A folder of a server. [path] is a full path, one that starts at "~", or "" for the server's own start. */
@Composable
fun ServerFolderScreen(server: Server, path: String) {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    val context = LocalContext.current
    val host = LocalHost.current
    val opener = rememberServerOpener { Nav.open(it) }
    val seen = remember(server.id, path) { SeenFolder.of(server.id, path) }
    var asking by remember { mutableStateOf(true) }
    var asked by remember { mutableStateOf(0) }
    var failure by remember { mutableStateOf<Throwable?>(null) }
    /** Of an act on one file; the folder itself is there. */
    var refused by remember { mutableStateOf<String?>(null) }
    var filter by rememberSaveable { mutableStateOf("") }
    var picked by remember { mutableStateOf<Sftp.Entry?>(null) }
    var removing by remember { mutableStateOf<Sftp.Entry?>(null) }
    var renaming by remember { mutableStateOf<Sftp.Entry?>(null) }
    var adding by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf<Boolean?>(null) }
    var going by remember { mutableStateOf(false) }
    var twice by remember { mutableStateOf<List<Attached>>(emptyList()) }
    var opening by remember { mutableStateOf<String?>(null) }
    // Kept as text: the picker may take the app's place in memory while it is open.
    var saving by rememberSaveable { mutableStateOf<String?>(null) }

    val here = seen.path
    val entries = seen.entries

    LaunchedEffect(asked, Transfers.arrived) {
        asking = true
        host.withNetwork(Servers.book.gateway(server)?.host ?: server.host) {
            SftpLinks.ask(
                context, server, again = true,
                { sftp ->
                    val real = start(sftp, server, path)
                    real to sftp.list(real)
                },
            ) { end ->
                asking = false
                failure = end.exceptionOrNull()
                end.onSuccess { (real, all) ->
                    seen.path = real
                    seen.entries = all
                }
            }
        }
    }

    /** Something changed on the server, or the reason it did not. */
    fun act(what: (Sftp) -> Unit, why: (Throwable) -> String = { SftpLinks.why(context, it) }) {
        refused = null
        SftpLinks.ask(context, server, again = false, what) { end ->
            end.exceptionOrNull()?.let { refused = why(it) }
            asked++
        }
    }

    fun send(files: List<Attached>, replace: Boolean) {
        if (here == null || files.isEmpty()) return
        host.askForNotifications()
        Transfers.add(context, files.map { Transfers.Job(server, Sftp.join(here, it.name), Transfers.Task.Up(it.uri, replace)) })
    }

    fun fetch(entry: Sftp.Entry, share: Boolean) {
        if (here == null) return
        Transfers.add(context, listOf(Transfers.Job(server, Sftp.join(here, entry.name), Transfers.Task.Lend(share))))
    }

    /** A text opens here, anything else in an app of the phone. */
    fun open(entry: Sftp.Entry) {
        if (here == null || opening != null) return
        val full = Sftp.join(here, entry.name)
        refused = null
        if (entry.attrs.size > READABLE) {
            if (entry.attrs.size > AT_A_TOUCH) picked = entry else fetch(entry, share = false)
            return
        }
        opening = entry.name
        SftpLinks.ask(context, server, again = true, { it.read(full, READABLE) }) { end ->
            opening = null
            // The screen may have been left meanwhile.
            if (Nav.stack.lastOrNull() != Route.ServerFolder(server.id, path)) return@ask
            end.fold(
                { if (it == null || PlainText.isBinary(it)) fetch(entry, share = false) else RemoteFile.open(server, full, it) },
                { refused = SftpLinks.why(context, it) },
            )
        }
    }

    val upload = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val files = uris.map { Attached(it, Attachments.name(context, it).replace('/', '-')) }.filter { Sftp.validName(it.name) }
        val taken = seen.entries.orEmpty().map { it.name }.toSet()
        val (old, new) = files.partition { it.name in taken }
        send(new, replace = false)
        twice = old
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { target ->
        val from = saving
        saving = null
        if (target != null && from != null) Transfers.add(context, listOf(Transfers.Job(server, from, Transfers.Task.Save(target))))
    }
    fun attempt(what: () -> Unit) = try {
        what()
    } catch (_: Exception) {
        Toast.makeText(context, R.string.add_none, Toast.LENGTH_LONG).show()
    }

    TopBar(
        here?.let { Sftp.shown(Sftp.name(it)).ifEmpty { "/" } } ?: stringResource(R.string.files_title),
        onBack = { Nav.pop() }, chip = server.name,
    ) {
        IconBtn(Icons.Refresh, stringResource(R.string.action_refresh), enabled = !asking) { asked++ }
        IconBtn(Icons.Plus, stringResource(R.string.sf_add), enabled = here != null) { adding = true }
    }
    if (here != null) {
        Text(
            Sftp.shown(here), color = c.text2, fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.StartEllipsis,
            modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = stringResource(R.string.sf_go)) { going = true }
                .padding(horizontal = m.gutter, vertical = 8.dp),
        )
    }
    Hairline()
    Moving(server)
    refused?.let { why ->
        Block(Modifier.padding(horizontal = m.gutter, vertical = 8.dp), kind = BlockKind.Error) { Text(why, color = c.text1, fontSize = 13.sp, lineHeight = 18.sp) }
    }
    failure?.let { e ->
        Block(Modifier.padding(horizontal = m.gutter, vertical = 8.dp), kind = BlockKind.Warn) {
            Text(SftpLinks.why(context, e), color = c.text1, fontSize = 13.sp, lineHeight = 19.sp)
            if ((e as? SftpLink.Broken)?.end == RemoteRun.End.InTerminal) {
                GhostButton(stringResource(R.string.srv_connect), Modifier.fillMaxWidth().padding(top = 10.dp)) { opener.open(server) }
            }
        }
    }
    if (entries == null || here == null) {
        if (asking) EmptyState(stringResource(R.string.changes_looking))
    } else {
        val wanted = filter.trim()
        val shown = remember(entries, wanted) { if (wanted.isEmpty()) entries else entries.filter { it.name.contains(wanted, ignoreCase = true) } }
        LazyColumn(Modifier.fillMaxSize(), state = seen.scroll, contentPadding = PaddingValues(bottom = 28.dp)) {
            if (entries.size > 20) {
                item("filter") {
                    TextInput(
                        filter, { filter = it }, stringResource(R.string.sf_filter),
                        Modifier.fillMaxWidth().padding(horizontal = m.gutter, vertical = 8.dp), leading = Icons.Search,
                    )
                }
            }
            if (here != "/") {
                item("up") {
                    ListRow(stringResource(R.string.sf_up), leading = { Icon(Icons.ArrowUp, null, tint = c.text2, modifier = Modifier.size(18.dp)) }) { up(server, here) }
                }
            }
            if (shown.isEmpty()) item("none") { EmptyState(stringResource(if (entries.isEmpty()) R.string.files_none else R.string.search_none)) }
            itemsIndexed(shown) { index, entry ->
                Entry(entry, opening == entry.name, index < shown.size - 1, onMore = { picked = entry }) {
                    when (entry.attrs.kind) {
                        Sftp.Kind.Folder -> Nav.push(Route.ServerFolder(server.id, Sftp.join(here, entry.name)))
                        Sftp.Kind.File -> open(entry)
                        Sftp.Kind.Other -> picked = entry
                    }
                }
            }
        }
    }
    if (here == null) return

    picked?.let { entry ->
        val full = Sftp.join(here, entry.name)
        Sheet(Sftp.shown(entry.name), onDismiss = { picked = null }) {
            if (entry.attrs.kind == Sftp.Kind.File) {
                MenuRow(stringResource(R.string.sf_open_with)) {
                    picked = null
                    fetch(entry, share = false)
                }
                MenuRow(stringResource(R.string.files_share)) {
                    picked = null
                    fetch(entry, share = true)
                }
                MenuRow(stringResource(R.string.sf_download)) {
                    picked = null
                    saving = full
                    attempt { save.launch(Sftp.shown(entry.name)) }
                }
            }
            if (entry.attrs.kind == Sftp.Kind.Folder) {
                MenuRow(stringResource(R.string.sf_terminal)) {
                    picked = null
                    // Not kept by tmux: that would bring back the terminal of before, wherever it is.
                    opener.open(server.copy(folder = full, tmux = false))
                }
            }
            MenuRow(stringResource(R.string.sf_copy_path)) {
                picked = null
                host.copy(full)
            }
            MenuRow(stringResource(R.string.action_rename)) {
                picked = null
                renaming = entry
            }
            MenuRow(stringResource(R.string.action_remove), danger = true) {
                picked = null
                removing = entry
            }
        }
    }
    removing?.let { entry ->
        // A link goes, and what it leads to stays.
        val folder = entry.attrs.kind == Sftp.Kind.Folder && !entry.attrs.link
        ConfirmSheet(
            stringResource(R.string.sf_remove_title, Sftp.shown(entry.name)),
            stringResource(if (folder) R.string.sf_remove_folder else R.string.sf_remove_file, server.name),
            stringResource(R.string.action_remove), onDismiss = { removing = null },
        ) {
            removing = null
            val full = Sftp.join(here, entry.name)
            act({ if (folder) it.removeFolder(full) else it.remove(full) }) {
                // OpenSSH has no code of its own for this one.
                if (folder && it is Sftp.Refused && it.code == Sftp.FAILURE) context.getString(R.string.sf_not_empty) else SftpLinks.why(context, it)
            }
        }
    }

    /** Why [name] cannot be given to something in this folder, or null. */
    fun wrong(name: String): String? = when {
        !Sftp.validName(name) -> context.getString(R.string.sf_bad_name)
        entries.orEmpty().any { it.name == name } -> context.getString(R.string.sf_exists)
        else -> null
    }
    renaming?.let { entry ->
        val old = Sftp.shown(entry.name)
        NameSheet(stringResource(R.string.action_rename), old, stringResource(R.string.action_save), { if (it == old) null else wrong(it) }, { renaming = null }) { name ->
            renaming = null
            if (name != old) act({ it.rename(Sftp.join(here, entry.name), Sftp.join(here, name)) })
        }
    }
    naming?.let { folder ->
        NameSheet(
            stringResource(if (folder) R.string.sf_new_folder else R.string.sf_new_file), "", stringResource(R.string.action_create), ::wrong, { naming = null },
        ) { name ->
            naming = null
            val full = Sftp.join(here, name)
            act({ if (folder) it.makeFolder(full) else it.create(full) })
        }
    }
    if (going) {
        NameSheet(stringResource(R.string.sf_go), Sftp.shown(here), stringResource(R.string.action_open), { null }, { going = false }) { to ->
            going = false
            if (to != here) Nav.push(Route.ServerFolder(server.id, to))
        }
    }
    if (adding) {
        Sheet(Sftp.shown(here), onDismiss = { adding = false }) {
            MenuRow(stringResource(R.string.sf_upload)) {
                adding = false
                attempt { upload.launch(arrayOf("*/*")) }
            }
            MenuRow(stringResource(R.string.sf_new_folder)) {
                adding = false
                naming = true
            }
            MenuRow(stringResource(R.string.sf_new_file)) {
                adding = false
                naming = false
            }
            MenuRow(stringResource(R.string.sf_go)) {
                adding = false
                going = true
            }
        }
    }
    if (twice.isNotEmpty()) {
        ConfirmSheet(
            stringResource(R.string.sf_replace_title), stringResource(R.string.sf_replace_body, server.name, twice.joinToString("\n") { it.name }),
            stringResource(R.string.sf_replace), onDismiss = { twice = emptyList() },
        ) {
            send(twice, replace = true)
            twice = emptyList()
        }
    }
}

/** The full path to look at. The server's own folder may be gone, which must not keep the user out. */
private fun start(sftp: Sftp, server: Server, path: String): String {
    fun full(text: String): String = when {
        text == "~" || text.isBlank() -> sftp.real(".")
        text.startsWith("~/") -> sftp.real(text.drop(2))
        // As it was written: a link in it stays in sight.
        text.startsWith("/") && text.split('/').none { it == ".." || it == "." } -> text.trimEnd('/').ifEmpty { "/" }
        else -> sftp.real(text)
    }
    if (path.isNotEmpty()) return full(path)
    return try {
        full(server.folder).also { if (sftp.stat(it).kind != Sftp.Kind.Folder) return sftp.real(".") }
    } catch (_: Sftp.Refused) {
        sftp.real(".")
    }
}

/** To the folder over [here]: back, when that is where one came from. */
private fun up(server: Server, here: String) {
    val over = Route.ServerFolder(server.id, Sftp.folder(here))
    val before = Nav.stack.getOrNull(Nav.stack.size - 2) as? Route.ServerFolder
    val same = before != null && before.serverId == server.id && (before == over || SeenFolder.of(server.id, before.path).path == over.path)
    if (same) Nav.pop() else Nav.push(over)
}

@Composable
private fun Entry(entry: Sftp.Entry, opening: Boolean, divider: Boolean, onMore: () -> Unit, onOpen: () -> Unit) {
    val c = LocalArgos.current
    val attrs = entry.attrs
    val folder = attrs.kind == Sftp.Kind.Folder
    val name = Sftp.shown(entry.name)
    ListRow(
        name,
        subtitle = when {
            opening -> stringResource(R.string.text_loading)
            folder -> null
            attrs.kind == Sftp.Kind.File -> size(attrs.size)
            attrs.link -> stringResource(R.string.sf_broken_link)
            else -> stringResource(R.string.sf_special)
        },
        meta = ago(attrs.modified),
        divider = divider,
        leading = { Icon(if (folder) Icons.Projects else Icons.File, null, tint = c.text2, modifier = Modifier.size(18.dp)) },
        trailing = { IconBtn(Icons.More, stringResource(R.string.sf_more, name), tint = c.text2, onClick = onMore) },
        onClick = onOpen,
    )
}

/** What is on its way to [server] or from it, and what arrived for another app to show. */
@Composable
private fun Moving(server: Server) {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    val context = LocalContext.current
    val jobs = Transfers.list.filter { it.server.id == server.id }

    fun lend(job: Transfers.Job) {
        val copy = job.copy ?: return
        val share = (job.task as? Transfers.Task.Lend)?.share == true
        if (if (share) GuestFiles.share(context, copy) else GuestFiles.open(context, copy)) {
            Transfers.drop(context, job)
        } else {
            job.why = context.getString(R.string.files_no_app, job.name)
            job.state = Transfers.State.Failed
        }
    }

    val ready = jobs.firstOrNull { it.state == Transfers.State.Ready }
    // Android lets no app open another from behind: then it waits here to be touched.
    LaunchedEffect(ready) { if (ready != null && Attention.front) lend(ready) }

    jobs.take(SHOWN).forEach { job ->
        val up = job.task is Transfers.Task.Up
        Row(
            Modifier.fillMaxWidth()
                .then(if (job.state == Transfers.State.Ready) Modifier.clickable(role = Role.Button) { lend(job) } else Modifier)
                .heightIn(min = 48.dp).padding(start = m.gutter, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (up) Icons.ArrowUp else Icons.ArrowDown, null, tint = if (job.state == Transfers.State.Failed) c.error else c.accentText, modifier = Modifier.size(18.dp))
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(job.name, color = c.text0, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val total = job.total
                Text(
                    when (job.state) {
                        Transfers.State.Waiting -> stringResource(R.string.sf_waiting)
                        Transfers.State.Ready -> stringResource(R.string.sf_ready)
                        Transfers.State.Failed -> job.why.orEmpty()
                        Transfers.State.Moving -> if (total == null || total <= 0) size(job.moved) else "${size(job.moved)} / ${size(total)} · ${(job.moved * 100 / total).coerceAtMost(100)}%"
                    },
                    color = if (job.state == Transfers.State.Failed) c.error else c.text2, fontSize = 12.5.sp, lineHeight = 17.sp,
                )
            }
            IconBtn(Icons.Close, stringResource(if (job.state == Transfers.State.Failed) R.string.action_close else R.string.talk_stop), tint = c.text2) { Transfers.drop(context, job) }
        }
    }
    if (jobs.size > SHOWN) Helper(stringResource(R.string.sf_more_waiting, jobs.size - SHOWN), Modifier.padding(horizontal = m.gutter, vertical = 6.dp))
    if (jobs.isNotEmpty()) Hairline()
}

private const val SHOWN = 3

/** A sheet for one name or path, which says at once when it will not do. */
@Composable
private fun NameSheet(title: String, current: String, confirm: String, wrong: (String) -> String?, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf(current) }
    val why = if (text.isBlank()) null else wrong(text.trim())
    Sheet(title, onDismiss) {
        TextInput(text, { text = it }, title, Modifier.fillMaxWidth().padding(horizontal = 16.dp), mono = true, keyboardType = KeyboardType.Uri, capitalize = false)
        why?.let { Helper(it, Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)) }
        PrimaryButton(
            confirm, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp), enabled = text.isNotBlank() && why == null,
        ) { onDone(text.trim()) }
    }
}
