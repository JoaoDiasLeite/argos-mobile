package dev.argos.spike

import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.UUID

/** While on screen, Android takes no picture of it: not in the recent apps, not in a screenshot. */
@Composable
fun KeepPrivate() {
    val window = (LocalContext.current as? ComponentActivity)?.window
    DisposableEffect(window) {
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

/**
 * Opens a terminal, or a CLI, on a server: it asks first for one in production,
 * then for the local network where Android wants it, and says what is missing
 * when the server's shared login or its gateway is gone.
 */
class ServerOpener(private val ask: (Server, () -> Unit) -> Unit, private val go: (Server, Cli?, Boolean) -> Unit) {
    /** [confirmed] skips the question about production. */
    fun open(server: Server, cli: Cli? = null, confirmed: Boolean = false) {
        if (server.production && !confirmed) ask(server) { go(server, cli, true) } else go(server, cli, false)
    }
}

@Composable
fun rememberServerOpener(onOpen: (Session) -> Unit): ServerOpener {
    val context = LocalContext.current
    val host = LocalHost.current
    var asking by remember { mutableStateOf<Pair<Server, () -> Unit>?>(null) }
    val incomplete = stringResource(R.string.srv_incomplete)
    val resources = context.resources
    asking?.let { (server, then) ->
        ConfirmSheet(
            stringResource(R.string.prod_title, server.name),
            stringResource(R.string.prod_body),
            stringResource(R.string.srv_connect),
            onDismiss = { asking = null },
        ) {
            asking = null
            then()
        }
    }
    return remember {
        ServerOpener({ server, then -> asking = server to then }) { server, cli, _ ->
            if (!Servers.ready(server)) {
                Toast.makeText(context, incomplete, Toast.LENGTH_LONG).show()
            } else {
                // Through a gateway it is the gateway that the phone reaches.
                host.withNetwork(Servers.book.gateway(server)?.host ?: server.host) {
                    host.askForNotifications()
                    val title = if (cli == null) server.name else resources.getString(R.string.srv_cli_title, cli.label, server.name)
                    Sessions.openServer(context, server, cli, title)?.let(onOpen)
                }
            }
        }
    }
}

/** The logins kept once for many servers. */
@Composable
fun LoginsScreen() {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    var grouping by remember { mutableStateOf<ServerGroup?>(null) }

    TopBar(stringResource(R.string.book_title), onBack = { Nav.pop() })
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
        Eyebrow(stringResource(R.string.book_groups))
        if (Servers.groups.isEmpty()) EmptyState(stringResource(R.string.book_groups_none))
        Servers.groups.sortedBy { it.name.lowercase() }.forEach { group ->
            ListRow(
                group.name,
                subtitle = stringResource(R.string.book_group_servers, Servers.list.count { it.groupId == group.id }),
                trailing = { Icon(Icons.ChevronRight, null, tint = c.text2, modifier = Modifier.size(16.dp)) },
            ) { grouping = group }
        }
        GhostButton(
            stringResource(R.string.book_group_new),
            Modifier.fillMaxWidth().padding(horizontal = m.gutter, vertical = 12.dp), icon = Icons.Plus,
        ) { grouping = ServerGroup(UUID.randomUUID().toString(), "") }

        Spacer(Modifier.height(m.sectionGap))
        Eyebrow(stringResource(R.string.book_logins))
        if (Servers.logins.isEmpty()) EmptyState(stringResource(R.string.book_logins_none))
        val book = Servers.book
        Servers.logins.sortedBy { it.name.lowercase() }.forEach { login ->
            ListRow(
                login.name,
                subtitle = login.user + " · " + stringResource(R.string.book_group_servers, book.using(login.id).size),
                trailing = { Icon(Icons.ChevronRight, null, tint = c.text2, modifier = Modifier.size(16.dp)) },
            ) { Nav.push(Route.LoginEdit(login.id)) }
        }
        GhostButton(
            stringResource(R.string.book_login_new),
            Modifier.fillMaxWidth().padding(horizontal = m.gutter, vertical = 12.dp), icon = Icons.Plus,
        ) { Nav.push(Route.LoginEdit(null)) }
        Helper(stringResource(R.string.book_helper), Modifier.padding(horizontal = m.gutter))
    }
    grouping?.let { GroupSheet(it) { grouping = null } }
}

@Composable
private fun GroupSheet(group: ServerGroup, onDone: () -> Unit) {
    val context = LocalContext.current
    var name by remember { mutableStateOf(group.name) }
    var login by remember { mutableStateOf(group.loginId) }
    var gateway by remember { mutableStateOf(group.gatewayId) }
    val exists = Servers.groups.any { it.id == group.id }
    Sheet(stringResource(if (exists) R.string.book_group else R.string.book_group_new), onDismiss = onDone) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Field(stringResource(R.string.field_name)) {
                TextInput(name, { name = it }, stringResource(R.string.book_group_hint), Modifier.fillMaxWidth())
            }
            Field(stringResource(R.string.srv_login), helper = stringResource(R.string.book_group_login_helper)) {
                PickField(
                    stringResource(R.string.srv_login),
                    listOf(Option("", stringResource(R.string.pick_none))) + Servers.logins.map { Option(it.id, it.name, it.user) }, login,
                ) { login = it }
            }
            Field(stringResource(R.string.srv_gateway), helper = stringResource(R.string.srv_gateway_helper)) {
                PickField(
                    stringResource(R.string.srv_gateway),
                    listOf(Option("", stringResource(R.string.pick_none))) + Servers.sorted.map { Option(it.id, it.name, it.host) }, gateway,
                ) { gateway = it }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (exists) {
                    GhostButton(stringResource(R.string.action_remove), Modifier.weight(1f), danger = true) {
                        Servers.removeGroup(context, group)
                        onDone()
                    }
                }
                PrimaryButton(stringResource(R.string.action_save), Modifier.weight(1f), compact = true, enabled = name.isNotBlank()) {
                    Servers.saveGroup(context, group.copy(name = name.trim().take(80), loginId = login, gatewayId = gateway))
                    onDone()
                }
            }
        }
    }
}

/** A choice of a form: shows what is picked and opens the list of what can be. */
@Composable
fun PickField(title: String, options: List<Option>, selected: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    // What was picked may be gone since; that shows, and is not taken for "none".
    val shown = options.firstOrNull { it.id == selected }?.label ?: stringResource(R.string.pick_gone)
    SelectTrigger(shown, Modifier.fillMaxWidth()) { open = true }
    if (open) {
        OptionSheet(title, options, selected, onDismiss = { open = false }) {
            onPick(it)
            open = false
        }
    }
}

@Composable
fun LoginEditScreen(existing: SharedLogin?) {
    KeepPrivate()
    val m = LocalMetrics.current
    val context = LocalContext.current
    var name by rememberSaveable { mutableStateOf(existing?.name.orEmpty()) }
    var user by rememberSaveable { mutableStateOf(existing?.user.orEmpty()) }
    val form = rememberLoginForm(existing?.id, existing?.useKey ?: true, existing?.elevation, existing?.elevateCommand)
    val notKept = stringResource(R.string.srv_error_keystore)
    val used = existing?.let { Servers.book.using(it.id).size } ?: 0

    TopBar(stringResource(if (existing == null) R.string.book_login_new else R.string.book_login), onBack = { Nav.pop() })
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = m.gutter, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Field(stringResource(R.string.field_name)) {
            TextInput(name, { name = it }, stringResource(R.string.book_login_hint), Modifier.fillMaxWidth())
        }
        Field(stringResource(R.string.srv_user)) {
            TextInput(user, { user = it.trim() }, "deploy", Modifier.fillMaxWidth(), mono = true)
        }
        LoginFields(form)
        PrimaryButton(stringResource(R.string.action_save), Modifier.fillMaxWidth(), enabled = Servers.validUser(user)) {
            val login = SharedLogin(
                existing?.id ?: UUID.randomUUID().toString(), name.trim().take(80).ifBlank { user }, user,
                form.useKey, form.elevation, form.elevateCommand,
            )
            Servers.saveLogin(context, login)
            if (!form.keep(context, login.id)) Toast.makeText(context, notKept, Toast.LENGTH_LONG).show()
            Nav.pop()
        }
        if (existing != null) {
            if (used > 0) {
                Helper(stringResource(R.string.book_login_used, used))
            } else {
                GhostButton(stringResource(R.string.action_remove), Modifier.fillMaxWidth(), danger = true) {
                    Servers.removeLogin(context, existing)
                    Nav.pop()
                }
            }
        }
    }
}

/** The servers whose key the phone knows, and the way to forget one. */
@Composable
fun KnownServers() {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    val context = LocalContext.current
    var known by remember { mutableStateOf(Servers.known(context)) }
    var forgetting by remember { mutableStateOf<String?>(null) }

    Eyebrow(stringResource(R.string.known_title), Modifier.padding(top = 28.dp), count = known.size)
    if (known.isEmpty()) EmptyState(stringResource(R.string.known_none))
    known.forEach { entry ->
        val name = entry.names.first()
        ListRow(
            name,
            subtitle = entry.type + " " + entry.fingerprint,
            subtitleMono = true,
            trailing = { IconBtn(Icons.Trash, stringResource(R.string.known_forget), tint = c.text2) { forgetting = name } },
        )
    }
    Helper(stringResource(R.string.known_helper), Modifier.padding(horizontal = m.gutter, vertical = 10.dp))
    forgetting?.let { name ->
        ConfirmSheet(
            stringResource(R.string.known_forget), stringResource(R.string.known_forget_body, name),
            stringResource(R.string.known_forget), onDismiss = { forgetting = null },
        ) {
            Servers.forgetKey(context, name)
            known = Servers.known(context)
            forgetting = null
        }
    }
}

fun problemText(problem: SshWatch.Problem): Int = when (problem) {
    SshWatch.Problem.Name -> R.string.ssh_name
    SshWatch.Problem.Timeout -> R.string.ssh_timeout
    SshWatch.Problem.Refused -> R.string.ssh_refused
    SshWatch.Problem.NoRoute -> R.string.ssh_no_route
    SshWatch.Problem.KeyChanged -> R.string.ssh_key_changed
    SshWatch.Problem.NotTrusted -> R.string.ssh_not_trusted
    SshWatch.Problem.KeyDenied -> R.string.ssh_key_denied
    SshWatch.Problem.PasswordDenied -> R.string.ssh_password_denied
    SshWatch.Problem.TooMany -> R.string.ssh_too_many
    SshWatch.Problem.Dropped -> R.string.ssh_dropped
    SshWatch.Problem.TooOld -> R.string.ssh_too_old
    SshWatch.Problem.NoCli -> R.string.ssh_no_cli
    SshWatch.Problem.Gateway -> R.string.ssh_gateway
}

/** Why a server's terminal ended, in words, with what can be done about it from here. */
@Composable
fun SshProblem(session: Session, modifier: Modifier = Modifier) {
    val c = LocalArgos.current
    val context = LocalContext.current
    val server = session.server ?: return
    val problem = session.pty.problem ?: return
    var forgetting by remember { mutableStateOf(false) }
    val text = problemText(problem)
    Block(modifier, kind = if (problem == SshWatch.Problem.KeyChanged) BlockKind.Error else BlockKind.Warn) {
        Text(stringResource(text), color = c.text1, fontSize = 13.sp, lineHeight = 19.sp)
        if (session.returning) Text(stringResource(R.string.ssh_returning), color = c.accentText, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        if (problem != SshWatch.Problem.KeyChanged) return@Block
        // Which of the two changed: the one whose known key is not the one just shown.
        val shown = session.pty.shownKey
        val places = listOfNotNull(server, Servers.book.gateway(server)).map { KnownHosts.name(it.host, it.port) }
        val known = remember { Servers.known(context) }
        val place = places.firstOrNull { name -> known.any { name in it.names } } ?: return@Block
        Fingerprint(stringResource(R.string.ssh_key_before), known.filter { place in it.names }.joinToString("\n") { it.type + " " + it.fingerprint })
        if (shown != null) Fingerprint(stringResource(R.string.ssh_key_now), shown)
        // Behind a gateway it cannot be told from here whose key it was: the list of keys is the place for that.
        if (places.size == 1) {
            GhostButton(stringResource(R.string.ssh_key_forget), Modifier.fillMaxWidth().padding(top = 10.dp), danger = true) { forgetting = true }
        } else {
            GhostButton(stringResource(R.string.srv_keys), Modifier.fillMaxWidth().padding(top = 10.dp)) { Nav.push(Route.SshKeys) }
        }
        if (forgetting) {
            ConfirmSheet(
                stringResource(R.string.ssh_key_forget), stringResource(R.string.known_forget_body, place),
                stringResource(R.string.known_forget), onDismiss = { forgetting = false },
            ) {
                Servers.forgetKey(context, place)
                forgetting = false
                Sessions.restart(context, session, resume = true)
            }
        }
    }
}

@Composable
private fun Fingerprint(label: String, value: String) {
    val c = LocalArgos.current
    Text(label, color = c.text2, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
    Text(value, color = c.text0, fontSize = 11.5.sp, lineHeight = 16.sp, fontFamily = FontFamily.Monospace)
}

/** ssh does not know the server: its key, to compare with the one its owner gives, and a yes or a no. */
@Composable
fun KeyQuestionBar(question: SshWatch.KeyQuestion, onAnswer: (Boolean) -> Unit) {
    val c = LocalArgos.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text(stringResource(R.string.trust_title, question.host), color = c.text0, fontSize = 14.sp, lineHeight = 19.sp)
        Text(
            question.type + " " + question.fingerprint, color = c.accentText, fontSize = 11.5.sp, lineHeight = 16.sp,
            fontFamily = FontFamily.Monospace, modifier = Modifier.padding(vertical = 5.dp),
        )
        Helper(stringResource(R.string.trust_body))
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GhostButton(stringResource(R.string.action_refuse), Modifier.weight(1f)) { onAnswer(false) }
            PrimaryButton(stringResource(R.string.trust_yes), Modifier.weight(1f), compact = true) { onAnswer(true) }
        }
    }
}
