package dev.argos.spike

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the chats of this phone published, in [project] or in all; null until it was read. Read again when one of them stops. */
@Composable
fun madeArtifacts(project: Project? = null): List<Artifacts.Entry>? {
    val context = LocalContext.current
    var made by remember(project?.id) { mutableStateOf<List<Artifacts.Entry>?>(null) }
    LaunchedEffect(project?.id, Chats.busyCount, Sessions.runningCount) {
        val accounts = Accounts.list.toList()
        made = withContext(Dispatchers.IO) { Artifacts.made(context, accounts, project) }
    }
    return made
}

/** Every artifact of the accounts of Claude Code, with the chat it is from where that was on this phone. */
@Composable
fun ArtifactsScreen() {
    val m = LocalMetrics.current
    val c = LocalArgos.current
    val context = LocalContext.current
    val host = LocalHost.current
    var query by rememberSaveable { mutableStateOf("") }
    val accounts = Accounts.list.filter { it.cli == Cli.CLAUDE }
    val signedIn = accounts.filter { Accounts.auth[it.id] is AuthState.SignedIn }
    LaunchedEffect(signedIn.map { it.id }) { signedIn.forEach { Artifacts.ask(context, it, force = false) } }

    val made = madeArtifacts()
    val listed = accounts.mapNotNull { Artifacts.of(it) }
    val all = remember(made, listed) { Artifacts.merge(made.orEmpty() + listed.flatMap { it.entries }) }
    val shown = Artifacts.filter(all, query) { listOfNotNull(projectOf(it)?.name, chatOf(it)?.title) }
    val busy = accounts.any { Artifacts.reading(it) }

    TopBar(stringResource(R.string.art_title), onBack = { Nav.pop() }) {
        IconBtn(Icons.Refresh, stringResource(R.string.limits_refresh), tint = if (busy) c.text2 else c.text1, enabled = !busy) {
            signedIn.forEach { Artifacts.ask(context, it, force = true) }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp)) {
        item {
            Column(Modifier.padding(horizontal = m.gutter)) {
                TextInput(query, { query = it }, stringResource(R.string.art_search), Modifier.fillMaxWidth(), leading = Icons.Search)
                accounts.forEach { AccountLine(it, named = accounts.size > 1) }
                GhostButton(stringResource(R.string.art_gallery), Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp)) { host.openUrl(Artifacts.GALLERY) }
            }
        }
        if (shown.isEmpty() && made != null && !busy) {
            item { EmptyState(stringResource(if (all.isEmpty()) R.string.art_none else R.string.art_no_match)) }
        }
        itemsIndexed(shown, key = { _, entry -> entry.url }) { index, entry -> ArtifactRow(entry, wide = true, divider = index < shown.size - 1) }
    }
}

/** How the list of [account] stands: being read, read some time ago, or why not. */
@Composable
private fun AccountLine(account: Account, named: Boolean) {
    val failure = Artifacts.failure(account)
    val listing = Artifacts.of(account)
    val text = when {
        Artifacts.reading(account) -> stringResource(R.string.art_reading)
        Accounts.auth[account.id] !is AuthState.SignedIn && listing == null -> stringResource(R.string.art_signed_out)
        failure is Artifacts.Answer.Unavailable -> stringResource(R.string.art_unavailable)
        failure is Artifacts.Answer.Failed -> stringResource(R.string.art_failed, failure.why)
        listing != null -> stringResource(R.string.art_read, ago(listing.at))
        else -> return
    }
    Helper(if (named) "${account.name}: $text" else text, Modifier.padding(top = 10.dp))
}

private fun chatOf(entry: Artifacts.Entry): ChatRecord? = entry.session?.let { id -> History.list.firstOrNull { it.id == id } }

private fun projectOf(entry: Artifacts.Entry): Project? =
    chatOf(entry)?.let { Projects.byId(it.projectId) } ?: entry.folder?.let { folder -> Projects.list.firstOrNull { DesktopChats.folderName(it.path) == folder } }

/** One artifact: a tap opens it in the browser. [wide] is for a list of more than one project, which then says each one's. */
@Composable
fun ArtifactRow(entry: Artifacts.Entry, wide: Boolean, divider: Boolean) {
    val context = LocalContext.current
    val host = LocalHost.current
    var menu by remember { mutableStateOf(false) }
    val chat = chatOf(entry)
    val title = entry.title.ifEmpty { stringResource(R.string.art_untitled) }
    val from = when {
        entry.session == null -> stringResource(R.string.art_elsewhere)
        wide -> listOfNotNull(projectOf(entry)?.name, chat?.title).joinToString(" · ").ifEmpty { stringResource(R.string.art_here) }
        else -> chat?.title ?: stringResource(R.string.art_here)
    }
    ListRow(
        title,
        subtitle = from,
        meta = ago(entry.at).ifEmpty { null },
        divider = divider,
        trailing = { IconBtn(Icons.More, stringResource(R.string.art_more, title)) { menu = true } },
    ) { host.openUrl(entry.url) }
    if (menu) {
        Sheet(title, onDismiss = { menu = false }) {
            MenuRow(stringResource(R.string.art_open)) {
                menu = false
                host.openUrl(entry.url)
            }
            MenuRow(stringResource(R.string.art_copy)) {
                menu = false
                host.copy(entry.url)
            }
            if (chat != null) {
                MenuRow(stringResource(R.string.art_chat)) {
                    menu = false
                    Attention.open(context, chat.id)
                }
            }
        }
    }
}
