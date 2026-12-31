package dev.argos.spike

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.UUID

@Composable
private fun stateLabel(server: Server): String = when {
    Sessions.list.any { it.server?.id == server.id && it.running } -> stringResource(R.string.srv_state_open)
    else -> when (Servers.states[server.id]) {
        ServerState.Checking -> stringResource(R.string.srv_state_checking)
        ServerState.Reachable -> stringResource(R.string.srv_state_reachable)
        ServerState.Failed -> stringResource(R.string.srv_state_failed)
        else -> stringResource(R.string.srv_state_untested)
    }
}

@Composable
private fun stateColor(server: Server): Color {
    val c = LocalArgos.current
    return when {
        Sessions.list.any { it.server?.id == server.id && it.running } -> c.success
        Servers.states[server.id] == ServerState.Reachable -> c.success
        Servers.states[server.id] == ServerState.Failed -> c.error
        Servers.states[server.id] == ServerState.Checking -> c.warn
        else -> c.text2
    }
}

@Composable
fun ServersScreen() {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    var filter by rememberSaveable { mutableStateOf("") }
    val shown = Servers.sorted.filter {
        filter.isBlank() || it.name.contains(filter.trim(), true) || it.host.contains(filter.trim(), true)
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageHeader(stringResource(R.string.srv_title), stringResource(R.string.srv_subtitle))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = m.gutter),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GhostButton(stringResource(R.string.srv_keys), Modifier.weight(1f), icon = Icons.Key) { Nav.push(Route.SshKeys) }
            GhostButton(stringResource(R.string.book_title), Modifier.weight(1f)) { Nav.push(Route.Logins) }
        }
        PrimaryButton(
            stringResource(R.string.srv_add),
            Modifier.fillMaxWidth().padding(start = m.gutter, end = m.gutter, top = 8.dp), icon = Icons.Plus, compact = true,
        ) { Nav.push(Route.ServerEdit(null)) }
        if (Servers.list.size > 3) {
            TextInput(
                filter, { filter = it }, stringResource(R.string.srv_filter),
                Modifier.fillMaxWidth().padding(start = m.gutter, end = m.gutter, top = 12.dp), leading = Icons.Search,
            )
        }
        Spacer(Modifier.height(10.dp))
        // The terminals open on servers live here, not among the chats.
        val open = Sessions.connections
        if (open.isNotEmpty()) {
            Eyebrow(stringResource(R.string.srv_open), count = open.size)
            open.forEachIndexed { index, session ->
                EndableRow(session) {
                    ListRow(
                        session.title,
                        subtitle = session.detail.ifBlank { session.place },
                        subtitleMono = true,
                        meta = if (session.running) lasting(session.startedAt) else stringResource(R.string.chat_stopped),
                        divider = index < open.size - 1,
                        leading = { StatusDot(if (session.running) c.success else c.text2) },
                    ) { Nav.open(session) }
                }
            }
            Spacer(Modifier.height(m.sectionGap))
            Eyebrow(stringResource(R.string.srv_title))
        }
        if (Servers.list.isEmpty()) {
            EmptyState(stringResource(R.string.srv_none))
        } else if (shown.isEmpty()) {
            EmptyState(stringResource(R.string.srv_no_match))
        }
        ServerRows(shown) { Nav.push(Route.ServerDetail(it.id)) }
        Spacer(Modifier.height(28.dp))
    }
}

/** The servers under the names of their groups; those of no group come first. */
@Composable
private fun ServerRows(shown: List<Server>, onPick: (Server) -> Unit) {
    val c = LocalArgos.current
    val groups = Servers.groups.sortedBy { it.name.lowercase() }
    val loose = shown.filter { server -> groups.none { it.id == server.groupId } }
    (listOf(null to loose) + groups.map { group -> group to shown.filter { it.groupId == group.id } }).forEach { (group, servers) ->
        if (servers.isEmpty()) return@forEach
        if (group != null) Eyebrow(group.name, Modifier.padding(top = 16.dp), count = servers.size)
        servers.forEachIndexed { index, server ->
            ListRow(
                server.name,
                subtitle = Servers.address(server),
                subtitleMono = true,
                meta = stateLabel(server),
                divider = index < servers.size - 1,
                leading = { StatusDot(stateColor(server)) },
                badge = if (server.production) {
                    { Chip(stringResource(R.string.srv_prod), color = c.error) }
                } else {
                    null
                },
            ) { onPick(server) }
        }
    }
}

@Composable
fun ServerScreen(server: Server) {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    val context = LocalContext.current
    val host = LocalHost.current
    var removing by remember { mutableStateOf(false) }
    val opener = rememberServerOpener { Nav.open(it) }
    val book = Servers.book
    val effective = book.effective(server)
    val gateway = book.gateway(server)
    var choosing by remember { mutableStateOf(false) }

    LaunchedEffect(server.id) {
        if (Servers.states[server.id] == null) Servers.test(server)
    }
    val answers = LocalNet.answers
    val shut = remember(answers, Servers.localHosts.size) {
        !LocalNet.allowed(context) && (LocalNet.isLocal(server.host) || server.host in Servers.localHosts)
    }

    TopBar(server.name, onBack = { Nav.pop() }) {
        if (server.production) Chip(stringResource(R.string.srv_prod), color = c.error, modifier = Modifier.padding(end = 10.dp))
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = m.gutter, vertical = 16.dp)) {
        Text(
            Servers.address(server) + " · " + stringResource(if ((effective ?: server).useKey) R.string.srv_auth_key else R.string.srv_auth_password),
            color = c.text1,
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
        )
        Row(Modifier.padding(top = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            StatusDot(stateColor(server))
            Text(stateLabel(server), color = c.text2, fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp))
        }

        if (gateway != null) Helper(stringResource(R.string.srv_through, gateway.name), Modifier.padding(top = 6.dp))
        if (!Servers.ready(server)) {
            Block(Modifier.padding(top = 14.dp), kind = BlockKind.Warn) {
                Text(stringResource(R.string.srv_incomplete), color = c.text1, fontSize = 13.sp, lineHeight = 19.sp)
            }
        }
        if (shut) {
            Block(Modifier.padding(top = 14.dp), kind = BlockKind.Warn) {
                Text(stringResource(R.string.net_local), color = c.text1, fontSize = 13.sp, lineHeight = 19.sp)
                GhostButton(stringResource(R.string.action_allow), Modifier.fillMaxWidth().padding(top = 10.dp)) {
                    host.withNetwork(server.host) { Servers.test(server) }
                }
            }
        }

        PrimaryButton(stringResource(R.string.srv_connect), Modifier.fillMaxWidth().padding(top = 18.dp), icon = Icons.Terminal) {
            opener.open(server)
        }
        Helper(
            stringResource(
                when {
                    (effective ?: server).useKey -> R.string.srv_connect_key_helper
                    Secrets.has(context, book.secretsId(server), Secrets.Slot.Login) -> R.string.srv_connect_saved_helper
                    else -> R.string.srv_connect_password_helper
                },
            ),
            Modifier.padding(top = 8.dp),
        )
        GhostButton(
            stringResource(R.string.srv_open_cli), Modifier.fillMaxWidth().padding(top = 16.dp), icon = Icons.Claude,
        ) { choosing = true }
        Helper(stringResource(R.string.srv_claude_helper), Modifier.padding(top = 8.dp))

        GhostButton(stringResource(R.string.files_title), Modifier.fillMaxWidth().padding(top = 16.dp), icon = Icons.Projects) {
            Nav.push(Route.ServerFolder(server.id))
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton(stringResource(R.string.rs_title), Modifier.weight(1f)) { Nav.push(Route.ServerStatus(server.id)) }
            GhostButton(stringResource(R.string.ct_title), Modifier.weight(1f)) { Nav.push(Route.Containers(server.id)) }
        }
        Tunnels(server)

        if (server.notes.isNotBlank()) {
            Block(Modifier.padding(top = 18.dp)) {
                Text(server.notes, color = c.text1, fontSize = 14.sp, lineHeight = 20.sp)
            }
        }

        Row(Modifier.fillMaxWidth().padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton(stringResource(R.string.srv_test), Modifier.weight(1f), icon = Icons.Refresh) { Servers.test(server) }
            GhostButton(stringResource(R.string.action_edit), Modifier.weight(1f)) { Nav.push(Route.ServerEdit(server.id)) }
        }
        GhostButton(stringResource(R.string.action_remove), Modifier.fillMaxWidth().padding(top = 8.dp), danger = true) {
            removing = true
        }
    }

    if (choosing) {
        OptionSheet(
            stringResource(R.string.srv_open_cli),
            Cli.entries.map { Option(it.id, it.label, server.clis[it.id] ?: it.command, Icons.of(it)) },
            null, onDismiss = { choosing = false },
        ) { id ->
            choosing = false
            opener.open(server, Cli.byId(id))
        }
    }
    if (removing) {
        ConfirmSheet(
            stringResource(R.string.srv_remove_title, server.name),
            stringResource(R.string.srv_remove_body),
            stringResource(R.string.action_remove),
            onDismiss = { removing = false },
        ) {
            removing = false
            Nav.pop()
            Servers.remove(context, server)
        }
    }
}

@Composable
fun ServerEditScreen(existing: Server?) {
    KeepPrivate()
    val m = LocalMetrics.current
    val context = LocalContext.current
    var name by rememberSaveable { mutableStateOf(existing?.name.orEmpty()) }
    var address by rememberSaveable { mutableStateOf(existing?.host.orEmpty()) }
    var port by rememberSaveable { mutableStateOf((existing?.port ?: 22).toString()) }
    var user by rememberSaveable { mutableStateOf(existing?.user.orEmpty()) }
    var favourite by rememberSaveable { mutableStateOf(existing?.favourite ?: false) }
    var production by rememberSaveable { mutableStateOf(existing?.production ?: false) }
    var notes by rememberSaveable { mutableStateOf(existing?.notes.orEmpty()) }
    val form = rememberLoginForm(existing?.id, existing?.useKey ?: true, existing?.elevation, existing?.elevateCommand)
    var source by rememberSaveable { mutableStateOf(existing?.source ?: LoginSource.Own) }
    var loginId by rememberSaveable { mutableStateOf(existing?.loginId.orEmpty()) }
    var group by rememberSaveable { mutableStateOf(existing?.groupId.orEmpty()) }
    var gateway by rememberSaveable { mutableStateOf(if (existing == null) FOLLOW else existing.gatewayId ?: FOLLOW) }
    var services by rememberSaveable { mutableStateOf(existing?.services.orEmpty().joinToString(" ")) }
    var tmux by rememberSaveable { mutableStateOf(existing?.tmux ?: false) }
    var folder by rememberSaveable { mutableStateOf(existing?.folder.orEmpty()) }
    var paths by rememberSaveable { mutableStateOf(ArrayList(Cli.entries.map { existing?.clis?.get(it.id).orEmpty() })) }
    val notKept = stringResource(R.string.srv_error_keystore)
    var error by remember { mutableStateOf<String?>(null) }
    val badAddress = stringResource(R.string.srv_error_address)
    val badUser = stringResource(R.string.srv_error_user)
    val badPort = stringResource(R.string.srv_error_port)

    TopBar(stringResource(if (existing == null) R.string.srv_add_title else R.string.srv_edit_title), onBack = { Nav.pop() })
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = m.gutter, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Field(stringResource(R.string.field_name)) {
            TextInput(name, { name = it }, stringResource(R.string.srv_name_hint), Modifier.fillMaxWidth())
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Field(stringResource(R.string.srv_address), Modifier.weight(1f)) {
                TextInput(
                    address, { address = it.trim() }, "10.0.0.12", Modifier.fillMaxWidth(),
                    mono = true, keyboardType = KeyboardType.Uri,
                )
            }
            Field(stringResource(R.string.srv_port), Modifier.weight(0.4f)) {
                TextInput(
                    port, { port = it.filter(Char::isDigit).take(5) }, "22", Modifier.fillMaxWidth(),
                    mono = true, keyboardType = KeyboardType.Number,
                )
            }
        }
        if (Servers.logins.isNotEmpty() || source != LoginSource.Own) {
            // One list for the three ways: its own, a shared one, or the group's.
            val picked = when (source) {
                LoginSource.Own -> LoginSource.Own.id
                LoginSource.Group -> LoginSource.Group.id
                LoginSource.Shared -> loginId
            }
            val own = Option(LoginSource.Own.id, stringResource(R.string.srv_login_own))
            val ofGroup = if (group.isEmpty()) emptyList() else listOf(Option(LoginSource.Group.id, stringResource(R.string.srv_login_group)))
            Field(stringResource(R.string.srv_login)) {
                PickField(stringResource(R.string.srv_login), listOf(own) + ofGroup + Servers.logins.map { Option(it.id, it.name, it.user) }, picked) {
                    source = if (it == own.id) LoginSource.Own else if (it == LoginSource.Group.id) LoginSource.Group else LoginSource.Shared
                    loginId = if (source == LoginSource.Shared) it else ""
                }
            }
        }
        if (source == LoginSource.Own) {
            Field(stringResource(R.string.srv_user)) {
                TextInput(user, { user = it.trim() }, "deploy", Modifier.fillMaxWidth(), mono = true)
            }
        }
        val mine = source == LoginSource.Own
        if (mine) LoginFields(form)
        val none = stringResource(R.string.pick_none)
        if (Servers.groups.isNotEmpty() || group.isNotEmpty()) {
            Field(stringResource(R.string.book_group)) {
                PickField(stringResource(R.string.book_group), listOf(Option("", none)) + Servers.groups.map { Option(it.id, it.name) }, group) {
                    group = it
                    if (it.isEmpty() && source == LoginSource.Group) source = LoginSource.Own
                }
            }
        }
        if (Servers.list.any { it.id != existing?.id }) {
            Field(stringResource(R.string.srv_gateway), helper = stringResource(R.string.srv_gateway_helper)) {
                val follow = if (group.isEmpty()) emptyList() else listOf(Option(FOLLOW, stringResource(R.string.srv_gateway_group)))
                PickField(
                    stringResource(R.string.srv_gateway),
                    follow + Option("", stringResource(R.string.srv_gateway_none)) +
                        Servers.sorted.filter { it.id != existing?.id }.map { Option(it.id, it.name, it.host) },
                    if (gateway == FOLLOW && group.isEmpty()) "" else gateway,
                ) { gateway = it }
            }
        }
        Field(stringResource(R.string.srv_folder), helper = stringResource(R.string.srv_folder_helper)) {
            TextInput(folder, { folder = it }, "/srv/app", Modifier.fillMaxWidth(), mono = true, keyboardType = KeyboardType.Uri)
        }
        Field(stringResource(R.string.srv_services), helper = stringResource(R.string.srv_services_helper)) {
            TextInput(services, { services = it }, "nginx postgresql", Modifier.fillMaxWidth(), mono = true, keyboardType = KeyboardType.Uri)
        }
        SettingRow(stringResource(R.string.srv_tmux), hint = stringResource(R.string.srv_tmux_hint)) {
            Toggle(tmux, stringResource(R.string.srv_tmux)) { tmux = it }
        }
        Field(stringResource(R.string.srv_clis), helper = stringResource(R.string.srv_clis_helper)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Cli.entries.forEachIndexed { index, cli ->
                    TextInput(
                        paths[index], { typed -> paths = ArrayList(paths).also { it[index] = typed } }, cli.label + " · " + cli.command,
                        Modifier.fillMaxWidth(), mono = true, keyboardType = KeyboardType.Uri,
                    )
                }
            }
        }
        Column {
            Hairline()
            SettingRow(stringResource(R.string.srv_favourite)) {
                Toggle(favourite, stringResource(R.string.srv_favourite)) { favourite = it }
            }
            SettingRow(stringResource(R.string.srv_production), hint = stringResource(R.string.srv_production_hint)) {
                Toggle(production, stringResource(R.string.srv_production)) { production = it }
            }
        }
        Field(stringResource(R.string.srv_notes)) {
            TextInput(notes, { notes = it }, stringResource(R.string.srv_notes_hint), Modifier.fillMaxWidth(), singleLine = false, minHeight = 84.dp)
        }
        error?.let { message ->
            Block(kind = BlockKind.Error) { Text(message, color = LocalArgos.current.error, fontSize = 14.sp) }
        }
        PrimaryButton(
            stringResource(R.string.action_save),
            Modifier.fillMaxWidth(),
            enabled = address.isNotBlank() && (user.isNotBlank() || source != LoginSource.Own),
        ) {
            val number = port.toIntOrNull()
            error = when {
                !Servers.validHost(address) -> badAddress
                source == LoginSource.Own && !Servers.validUser(user) -> badUser
                number == null || number !in 1..65535 -> badPort
                else -> null
            }
            if (error == null && number != null) {
                val server = Server(
                    existing?.id ?: UUID.randomUUID().toString(), name.trim().ifBlank { address }, address, number,
                    if (source == LoginSource.Own) user else "", form.useKey, favourite, production, notes.trim(), form.elevation, form.elevateCommand,
                    groupId = group, source = source, loginId = loginId, gatewayId = gateway.takeIf { it != FOLLOW },
                    folder = ServerText.path(folder),
                    clis = Cli.entries.mapIndexed { index, cli -> cli.id to ServerText.path(paths[index]) }.filter { it.second.isNotEmpty() }.toMap(),
                    services = services.split(Regex("[\\s,]+")).filter(Servers::validService).distinct().take(20),
                    forwards = Servers.byId(existing?.id)?.forwards.orEmpty(), tmux = tmux,
                )
                Servers.save(context, server)
                val kept = source != LoginSource.Own || form.keep(context, server.id)
                if (!kept) Toast.makeText(context, notKept, Toast.LENGTH_LONG).show()
                Nav.pop()
                if (existing == null) Nav.push(Route.ServerDetail(server.id))
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

/** In the gateway field: the group's, whichever it is. */
private const val FOLLOW = "group"

/** How a login is made, for a server or shared: with the key or a password, and what answers sudo. */
class LoginForm(useKey: Boolean, elevation: Elevation, elevateCommand: String, passwordSaved: Boolean, sudoSaved: Boolean) {
    var useKey by mutableStateOf(useKey)
    var elevation by mutableStateOf(elevation)
    var elevateCommand by mutableStateOf(elevateCommand)
    var password by mutableStateOf("")
    var sudoPassword by mutableStateOf("")
    var passwordSaved by mutableStateOf(passwordSaved)
    var sudoSaved by mutableStateOf(sudoSaved)

    /** Writes the passwords under [id], or forgets those no longer used. False when one could not be saved. */
    fun keep(context: Context, id: String): Boolean =
        keep(context, id, Secrets.Slot.Login, !useKey, password, passwordSaved) and
            keep(context, id, Secrets.Slot.Elevation, elevation == Elevation.Other, sudoPassword, sudoSaved)

    private fun keep(context: Context, id: String, slot: Secrets.Slot, used: Boolean, typed: String, keepOld: Boolean): Boolean {
        if (used && typed.isNotEmpty()) return Secrets.put(context, id, slot, typed)
        if (!used || !keepOld) Secrets.forget(context, id, slot)
        return true
    }
}

/** Not in the saved state, which Android may write to disk: it holds passwords. */
@Composable
fun rememberLoginForm(id: String?, useKey: Boolean, elevation: Elevation?, elevateCommand: String?): LoginForm {
    val context = LocalContext.current
    return remember {
        LoginForm(
            useKey,
            elevation?.takeIf { it != Elevation.Login || !useKey } ?: if (useKey) Elevation.Ask else Elevation.Login,
            Servers.elevateCommand(elevateCommand),
            id != null && Secrets.has(context, id, Secrets.Slot.Login),
            id != null && Secrets.has(context, id, Secrets.Slot.Elevation),
        )
    }
}

@Composable
fun LoginFields(form: LoginForm) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Field(
            stringResource(R.string.srv_auth),
            helper = stringResource(if (form.useKey) R.string.srv_auth_key_helper else R.string.srv_auth_password_helper),
        ) {
            Segmented(
                listOf(stringResource(R.string.srv_auth_key), stringResource(R.string.srv_auth_password)),
                if (form.useKey) 0 else 1,
            ) {
                form.useKey = it == 0
                // As on the desktop: with a password, sudo most often takes the same one.
                if (form.useKey && form.elevation == Elevation.Login) form.elevation = Elevation.Ask
                if (!form.useKey && form.elevation == Elevation.Ask) form.elevation = Elevation.Login
            }
        }
        if (!form.useKey) {
            SecretField(
                stringResource(R.string.srv_password), stringResource(R.string.srv_password_helper),
                form.password, form.passwordSaved, onChange = { form.password = it }, onForget = { form.passwordSaved = false },
            )
        }
        val sudoChoices = if (form.useKey) listOf(Elevation.Other, Elevation.Ask) else Elevation.entries.toList()
        Field(stringResource(R.string.srv_elevation), helper = stringResource(R.string.srv_elevation_helper)) {
            Segmented(
                sudoChoices.map {
                    stringResource(
                        when (it) {
                            Elevation.Login -> R.string.srv_elevation_login
                            Elevation.Other -> R.string.srv_elevation_other
                            Elevation.Ask -> R.string.srv_elevation_ask
                        },
                    )
                },
                sudoChoices.indexOf(form.elevation).coerceAtLeast(0),
            ) { form.elevation = sudoChoices[it] }
        }
        if (form.elevation == Elevation.Other) {
            SecretField(
                stringResource(R.string.srv_elevation_password), stringResource(R.string.srv_password_helper),
                form.sudoPassword, form.sudoSaved, onChange = { form.sudoPassword = it }, onForget = { form.sudoSaved = false },
            )
        }
        Field(stringResource(R.string.srv_elevate_command)) {
            Segmented(Servers.ELEVATE_COMMANDS, Servers.ELEVATE_COMMANDS.indexOf(form.elevateCommand)) {
                form.elevateCommand = Servers.ELEVATE_COMMANDS[it]
            }
        }
    }
}

/** A password of a server. One already saved is never shown: only replaced or forgotten. */
@Composable
private fun SecretField(
    label: String,
    helper: String,
    value: String,
    saved: Boolean,
    onChange: (String) -> Unit,
    onForget: () -> Unit,
) {
    Field(label, helper = helper) {
        Column {
            TextInput(
                value, onChange, stringResource(if (saved) R.string.srv_password_saved else R.string.srv_password_hint),
                Modifier.fillMaxWidth(), secret = true,
            )
            if (saved) {
                GhostButton(stringResource(R.string.srv_password_forget), Modifier.fillMaxWidth().padding(top = 8.dp), danger = true, onClick = onForget)
            }
        }
    }
}

@Composable
fun SshKeysScreen() {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    val context = LocalContext.current
    val host = LocalHost.current
    var copied by remember { mutableStateOf(false) }
    val key = Servers.publicKey

    LaunchedEffect(Unit) { Servers.refreshKey(context) }

    TopBar(stringResource(R.string.srv_keys), onBack = { Nav.pop() })
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
        Column(Modifier.padding(horizontal = m.gutter)) {
            Text(stringResource(R.string.keys_body), color = c.text1, fontSize = 14.sp, lineHeight = 20.sp)
            if (key != null) {
                Text(stringResource(R.string.keys_public), color = c.text1, fontSize = 13.sp, modifier = Modifier.padding(top = 22.dp, bottom = 6.dp))
                Block {
                    Text(key, color = c.text0, fontSize = 12.sp, lineHeight = 17.sp, fontFamily = FontFamily.Monospace)
                }
                GhostButton(
                    stringResource(if (copied) R.string.keys_copied else R.string.keys_copy),
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    icon = if (copied) Icons.Check else Icons.Copy,
                ) {
                    host.copy(key)
                    copied = true
                }
                Helper(stringResource(R.string.keys_helper), Modifier.padding(top = 10.dp))
                GhostButton(stringResource(R.string.keys_github), Modifier.fillMaxWidth().padding(top = 12.dp)) { host.openUrl("https://github.com/settings/ssh/new") }
                Helper(stringResource(R.string.keys_github_helper), Modifier.padding(top = 8.dp))
            } else {
                PrimaryButton(
                    stringResource(if (Servers.keyBusy) R.string.keys_generating else R.string.keys_generate),
                    Modifier.fillMaxWidth().padding(top = 18.dp),
                    icon = Icons.Key,
                    enabled = !Servers.keyBusy,
                ) { Servers.generateKey(context) }
                Helper(stringResource(R.string.keys_generate_helper), Modifier.padding(top = 8.dp))
                Servers.keyError?.let { message ->
                    Block(Modifier.padding(top = 14.dp), kind = BlockKind.Error) {
                        Text(message, color = c.error, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
        KnownServers()
    }
}

/**
 * Reached from the + of a server's terminal: the servers, and what to open on
 * the one picked. The new terminal takes the place of the one the + was on.
 */
@Composable
fun ConnectScreen() {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    val context = LocalContext.current
    val host = LocalHost.current
    var filter by rememberSaveable { mutableStateOf("") }
    var picked by remember { mutableStateOf<Server?>(null) }
    val shown = Servers.sorted.filter {
        filter.isBlank() || it.name.contains(filter.trim(), true) || it.host.contains(filter.trim(), true)
    }

    val opener = rememberServerOpener {
        Nav.pop()
        Nav.swap(it)
    }

    TopBar(stringResource(R.string.connect_title), onBack = { Nav.pop() })
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TextInput(
            filter, { filter = it }, stringResource(R.string.srv_filter),
            Modifier.fillMaxWidth().padding(start = m.gutter, end = m.gutter, top = 14.dp), leading = Icons.Search,
        )
        GhostButton(
            stringResource(R.string.srv_add),
            Modifier.fillMaxWidth().padding(start = m.gutter, end = m.gutter, top = 10.dp, bottom = 10.dp),
            icon = Icons.Plus,
        ) { Nav.push(Route.ServerEdit(null)) }
        if (Servers.list.isEmpty()) {
            EmptyState(stringResource(R.string.srv_none))
        } else if (shown.isEmpty()) {
            EmptyState(stringResource(R.string.srv_no_match))
        }
        ServerRows(shown) { picked = it }
        Spacer(Modifier.height(28.dp))
    }

    picked?.let { server ->
        Sheet(server.name, onDismiss = { picked = null }) {
            MenuRow(stringResource(R.string.srv_connect)) {
                picked = null
                opener.open(server)
            }
            Cli.entries.forEach { cli ->
                MenuRow(stringResource(R.string.srv_run_cli, cli.label)) {
                    picked = null
                    opener.open(server, cli)
                }
            }
        }
    }
}
