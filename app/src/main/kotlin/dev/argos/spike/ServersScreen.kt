package dev.argos.spike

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
            PrimaryButton(stringResource(R.string.srv_add), Modifier.weight(1f), icon = Icons.Plus, compact = true) {
                Nav.push(Route.ServerEdit(null))
            }
        }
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
        shown.forEachIndexed { index, server ->
            ListRow(
                server.name,
                subtitle = server.address,
                subtitleMono = true,
                meta = stateLabel(server),
                divider = index < shown.size - 1,
                leading = { StatusDot(stateColor(server)) },
                badge = if (server.production) {
                    { Chip(stringResource(R.string.srv_prod), color = c.error) }
                } else {
                    null
                },
            ) { Nav.push(Route.ServerDetail(server.id)) }
        }
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
fun ServerScreen(server: Server) {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    val context = LocalContext.current
    val host = LocalHost.current
    var removing by remember { mutableStateOf(false) }
    val claudeTitle = stringResource(R.string.srv_claude_title, server.name)

    LaunchedEffect(server.id) {
        if (Servers.states[server.id] == null) Servers.test(server)
    }

    TopBar(server.name, onBack = { Nav.pop() }) {
        if (server.production) Chip(stringResource(R.string.srv_prod), color = c.error, modifier = Modifier.padding(end = 10.dp))
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = m.gutter, vertical = 16.dp)) {
        Text(
            server.address + " · " + stringResource(if (server.useKey) R.string.srv_auth_key else R.string.srv_auth_password),
            color = c.text1,
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
        )
        Row(Modifier.padding(top = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            StatusDot(stateColor(server))
            Text(stateLabel(server), color = c.text2, fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp))
        }

        PrimaryButton(stringResource(R.string.srv_connect), Modifier.fillMaxWidth().padding(top = 18.dp), icon = Icons.Terminal) {
            host.askForNotifications()
            Nav.open(Sessions.openServer(context, server, null, server.name))
        }
        Helper(
            stringResource(if (server.useKey) R.string.srv_connect_key_helper else R.string.srv_connect_password_helper),
            Modifier.padding(top = 8.dp),
        )
        GhostButton(
            stringResource(R.string.srv_claude), Modifier.fillMaxWidth().padding(top = 16.dp), icon = Icons.Claude,
        ) {
            host.askForNotifications()
            Nav.open(Sessions.openServer(context, server, "claude", claudeTitle))
        }
        Helper(stringResource(R.string.srv_claude_helper), Modifier.padding(top = 8.dp))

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
    val m = LocalMetrics.current
    val context = LocalContext.current
    var name by rememberSaveable { mutableStateOf(existing?.name.orEmpty()) }
    var address by rememberSaveable { mutableStateOf(existing?.host.orEmpty()) }
    var port by rememberSaveable { mutableStateOf((existing?.port ?: 22).toString()) }
    var user by rememberSaveable { mutableStateOf(existing?.user.orEmpty()) }
    var useKey by rememberSaveable { mutableStateOf(existing?.useKey ?: true) }
    var favourite by rememberSaveable { mutableStateOf(existing?.favourite ?: false) }
    var production by rememberSaveable { mutableStateOf(existing?.production ?: false) }
    var notes by rememberSaveable { mutableStateOf(existing?.notes.orEmpty()) }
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
        Field(stringResource(R.string.srv_user)) {
            TextInput(user, { user = it.trim() }, "deploy", Modifier.fillMaxWidth(), mono = true)
        }
        Field(
            stringResource(R.string.srv_auth),
            helper = stringResource(if (useKey) R.string.srv_auth_key_helper else R.string.srv_auth_password_helper),
        ) {
            Segmented(
                listOf(stringResource(R.string.srv_auth_key), stringResource(R.string.srv_auth_password)),
                if (useKey) 0 else 1,
            ) { useKey = it == 0 }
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
            enabled = address.isNotBlank() && user.isNotBlank(),
        ) {
            val number = port.toIntOrNull()
            error = when {
                !Servers.validHost(address) -> badAddress
                !Servers.validUser(user) -> badUser
                number == null || number !in 1..65535 -> badPort
                else -> null
            }
            if (error == null && number != null) {
                val server = Server(
                    existing?.id ?: UUID.randomUUID().toString(), name.trim().ifBlank { address }, address, number,
                    user, useKey, favourite, production, notes.trim(),
                )
                Servers.save(context, server)
                Nav.pop()
                if (existing == null) Nav.push(Route.ServerDetail(server.id))
            }
        }
        Spacer(Modifier.height(12.dp))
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
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = m.gutter, vertical = 16.dp)) {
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

    fun open(session: Session?) {
        picked = null
        if (session == null) return
        Nav.pop()
        Nav.swap(session)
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
        shown.forEachIndexed { index, server ->
            ListRow(
                server.name,
                subtitle = server.address,
                subtitleMono = true,
                meta = stateLabel(server),
                divider = index < shown.size - 1,
                leading = { StatusDot(stateColor(server)) },
                badge = if (server.production) {
                    { Chip(stringResource(R.string.srv_prod), color = c.error) }
                } else {
                    null
                },
            ) { picked = server }
        }
        Spacer(Modifier.height(28.dp))
    }

    picked?.let { server ->
        val claudeTitle = stringResource(R.string.srv_claude_title, server.name)
        Sheet(server.name, onDismiss = { picked = null }) {
            MenuRow(stringResource(R.string.srv_connect)) {
                host.askForNotifications()
                open(Sessions.openServer(context, server, null, server.name))
            }
            MenuRow(stringResource(R.string.srv_claude)) {
                host.askForNotifications()
                open(Sessions.openServer(context, server, "claude", claudeTitle))
            }
        }
    }
}
