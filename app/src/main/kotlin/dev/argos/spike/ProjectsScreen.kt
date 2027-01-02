package dev.argos.spike

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
fun ProjectsScreen() {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    val context = LocalContext.current
    var filter by rememberSaveable { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    val cloneTitle = stringResource(R.string.proj_clone_title)

    val shown = Projects.recent.filter { filter.isBlank() || it.name.contains(filter.trim(), ignoreCase = true) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageHeader(stringResource(R.string.proj_title), stringResource(R.string.proj_subtitle)) {
            GhostButton(stringResource(R.string.art_title), Modifier.padding(end = 8.dp)) { Nav.push(Route.Artifacts) }
            GhostButton(stringResource(R.string.action_new), icon = Icons.Plus) { creating = true }
        }
        TextInput(
            filter, { filter = it }, stringResource(R.string.proj_filter),
            Modifier.fillMaxWidth().padding(horizontal = m.gutter), leading = Icons.Search,
        )
        Spacer(Modifier.height(8.dp))
        if (shown.isEmpty()) EmptyState(stringResource(R.string.proj_none))
        shown.forEachIndexed { index, project ->
            val chats = Sessions.list.count { it.project?.id == project.id } + Chats.list.count { it.project.id == project.id } +
                History.list.count { h ->
                    h.projectId == project.id && Sessions.list.none { it.recordId == h.id } && Chats.byId(h.id) == null
                }
            ListRow(
                project.name,
                subtitle = project.shortPath,
                subtitleMono = true,
                meta = if (chats > 0) stringResource(R.string.proj_chats, chats) else null,
                divider = index < shown.size - 1,
                leading = { Icon(Icons.Projects, null, tint = c.text2, modifier = Modifier.size(16.dp)) },
            ) { Nav.push(Route.ProjectDetail(project.id)) }
        }
        Spacer(Modifier.height(28.dp))
    }

    if (creating) {
        NewProjectSheet(onDismiss = { creating = false }) { name, repository ->
            creating = false
            val project = Projects.add(context, name)
            if (repository.isNotBlank()) {
                // git runs in a terminal the user can watch; it asks there for whatever it needs.
                Nav.open(
                    Sessions.openShell(
                        context, cloneTitle, "git clone ${Guest.quote(repository.trim())} .", project.path,
                    ),
                )
            } else {
                Nav.push(Route.ProjectDetail(project.id))
            }
        }
    }
}

@Composable
private fun NewProjectSheet(onDismiss: () -> Unit, onCreate: (String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var repository by remember { mutableStateOf("") }
    Sheet(stringResource(R.string.proj_new), onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Field(stringResource(R.string.field_name)) {
                TextInput(name, { name = it }, stringResource(R.string.proj_name_hint), Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(14.dp))
            Field(stringResource(R.string.proj_repo), helper = stringResource(R.string.proj_repo_helper)) {
                TextInput(
                    repository, { repository = it }, "https://github.com/…", Modifier.fillMaxWidth(),
                    mono = true, keyboardType = KeyboardType.Uri,
                )
            }
            PrimaryButton(
                stringResource(R.string.action_create),
                Modifier.fillMaxWidth().padding(top = 20.dp),
                enabled = name.isNotBlank(),
            ) { onCreate(name, repository) }
        }
    }
}

@Composable
fun ProjectScreen(project: Project) {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    val context = LocalContext.current
    val host = LocalHost.current
    var tab by rememberSaveable { mutableStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var paging by remember { mutableStateOf(false) }
    val untitled = stringResource(R.string.chat_untitled)
    val shellTitle = stringResource(R.string.alpha_shell)

    val active = Sessions.list.filter { it.project?.id == project.id }
    val talks = Chats.list.filter { it.project.id == project.id }
    val open = active.mapNotNull { it.recordId }.toSet() + talks.map { it.id }
    val earlier = History.list.filter { it.projectId == project.id && it.id !in open }
    LookForConversations()

    val artifacts = madeArtifacts(project).orEmpty()
    // The choice is there only with something behind it.
    val page = if (tab == 2 && artifacts.isEmpty()) 0 else tab

    TopBar(project.name, onBack = { Nav.pop() }, chip = project.shortPath) {
        IconBtn(Icons.More, stringResource(R.string.action_more)) { menu = true }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Column(Modifier.padding(horizontal = m.gutter, vertical = 16.dp)) {
            PrimaryButton(stringResource(R.string.chat_new), Modifier.fillMaxWidth(), icon = Icons.Plus) { creating = true }
            Segmented(
                listOfNotNull(
                    stringResource(R.string.proj_active, active.size + talks.size),
                    stringResource(R.string.proj_history, earlier.size),
                    if (artifacts.isEmpty()) null else stringResource(R.string.proj_artifacts, artifacts.size),
                ),
                page,
                Modifier.padding(top = 16.dp),
            ) { tab = it }
        }
        if (page == 2) {
            artifacts.forEachIndexed { index, entry -> ArtifactRow(entry, wide = false, divider = index < artifacts.size - 1) }
        } else if (page == 0) {
            if (active.isEmpty() && talks.isEmpty()) EmptyState(stringResource(R.string.proj_no_active))
            TalkRows(talks)
            if (talks.isNotEmpty() && active.isNotEmpty()) Hairline(Modifier.padding(horizontal = m.gutter))
            active.forEachIndexed { index, session ->
                EndableRow(session) {
                    ListRow(
                        session.title,
                        subtitle = session.detail,
                        meta = if (session.running) lasting(session.startedAt) else stringResource(R.string.state_stopped),
                        divider = index < active.size - 1,
                        leading = { StatusDot(if (session.running) c.success else c.text2) },
                    ) { Nav.open(session) }
                }
            }
        } else {
            if (earlier.isEmpty()) EmptyState(stringResource(R.string.proj_no_history))
            earlier.forEachIndexed { index, record ->
                ForgettableRow(record) {
                    ListRow(
                        record.title,
                        subtitle = listOfNotNull(Cli.byId(record.cliId)?.label, record.folder?.let(::shortPath)).joinToString(" · "),
                        meta = ago(record.lastUsed),
                        divider = index < earlier.size - 1,
                    ) { openRecord(context, record) }
                }
            }
        }
        Spacer(Modifier.height(28.dp))
    }

    if (creating) {
        NewChatSheet(project, onDismiss = { creating = false }) { target ->
            creating = false
            startChat(context, host, target, "", untitled)
        }
    }
    if (menu) {
        Sheet(project.name, onDismiss = { menu = false }) {
            MenuRow(stringResource(R.string.files_title)) {
                menu = false
                Nav.push(Route.Files(project.id))
            }
            MenuRow(stringResource(R.string.changes_title)) {
                menu = false
                Nav.push(Route.Changes(project.id))
            }
            MenuRow(stringResource(R.string.reach_title)) {
                menu = false
                Nav.push(Route.Reach(project.id))
            }
            MenuRow(stringResource(R.string.page_title)) {
                menu = false
                paging = true
            }
            MenuRow(stringResource(R.string.action_rename)) {
                menu = false
                renaming = true
            }
            if (Settings.devMode.value && Settings.alphaShell.value) {
                MenuRow(stringResource(R.string.proj_shell_here)) {
                    menu = false
                    Nav.open(Sessions.openShell(context, shellTitle, cwd = project.path))
                }
            }
            if (project.id != Projects.GENERAL_ID) {
                MenuRow(stringResource(R.string.action_remove), danger = true) {
                    menu = false
                    removing = true
                }
            }
        }
    }
    if (paging) {
        var port by rememberSaveable { mutableStateOf("3000") }
        Sheet(stringResource(R.string.page_title), onDismiss = { paging = false }) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Field(stringResource(R.string.page_port), helper = stringResource(R.string.page_helper)) {
                    TextInput(
                        port, { port = it.filter(Char::isDigit).take(5) }, "3000", Modifier.fillMaxWidth(), mono = true,
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Number,
                    )
                }
                PrimaryButton(
                    stringResource(R.string.tn_browser), Modifier.fillMaxWidth().padding(top = 14.dp), enabled = (port.toIntOrNull() ?: 0) in 1..65535,
                ) {
                    paging = false
                    host.openUrl("http://localhost:$port")
                }
            }
        }
    }
    if (renaming) {
        RenameSheet(stringResource(R.string.action_rename), project.name, onDismiss = { renaming = false }) {
            Projects.rename(context, project, it)
            renaming = false
        }
    }
    if (removing) {
        ConfirmSheet(
            stringResource(R.string.proj_remove_title, project.name),
            stringResource(R.string.proj_remove_body),
            stringResource(R.string.action_remove),
            onDismiss = { removing = false },
        ) {
            removing = false
            Nav.pop()
            Projects.remove(context, project)
        }
    }
}
