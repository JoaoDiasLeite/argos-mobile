package dev.argos.spike

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val TAB_CONVERSATIONS = 0
private const val TAB_ACCOUNTS = 1
private const val TAB_SYSTEM = 2
private const val NO_SESSION = -1L

@Composable
fun ArgosApp(
    appVersion: String,
    onOpenUrl: (String) -> Unit,
    onOpenDiagnostics: () -> Unit,
    onSessionStarted: () -> Unit,
) {
    val c = LocalArgos.current
    val context = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(if (Setup.ready) TAB_CONVERSATIONS else TAB_SYSTEM) }
    var openId by rememberSaveable { mutableLongStateOf(NO_SESSION) }
    val open = Sessions.list.firstOrNull { it.id == openId }

    fun show(session: Session?) {
        if (session != null) {
            openId = session.id
            onSessionStarted()
        }
    }

    if (open != null) {
        BackHandler { openId = NO_SESSION }
        SessionScreen(
            session = open,
            onBack = { openId = NO_SESSION },
            onEnd = {
                openId = NO_SESSION
                Sessions.close(context, open)
            },
            onOpenUrl = onOpenUrl,
        )
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg0)
            .safeDrawingPadding(),
    ) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                TAB_CONVERSATIONS -> ConversationsScreen(
                    onOpen = { openId = it.id },
                    onStarted = ::show,
                    onGoTo = { tab = it },
                )
                TAB_ACCOUNTS -> AccountsScreen(onStarted = ::show)
                else -> SystemScreen(appVersion, onOpenDiagnostics, onStarted = ::show)
            }
        }
        BottomNav(tab) { tab = it }
    }
}

@Composable
private fun BottomNav(selected: Int, onSelect: (Int) -> Unit) {
    val c = LocalArgos.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(c.bg1)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NavItem(Icons.Conversations, stringResource(R.string.nav_conversations), selected == TAB_CONVERSATIONS) {
            onSelect(TAB_CONVERSATIONS)
        }
        NavItem(Icons.Accounts, stringResource(R.string.nav_accounts), selected == TAB_ACCOUNTS) {
            onSelect(TAB_ACCOUNTS)
        }
        NavItem(Icons.System, stringResource(R.string.nav_system), selected == TAB_SYSTEM) {
            onSelect(TAB_SYSTEM)
        }
    }
}

/** The active item is a block with its label; the others are the icon alone. */
@Composable
private fun NavItem(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    val c = LocalArgos.current
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .clip(ControlShape)
            .background(if (selected) c.bg3 else c.bg1)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = label, tint = if (selected) c.text0 else c.text1, modifier = Modifier.size(24.dp))
        if (selected) {
            Spacer(Modifier.width(8.dp))
            Text(label, color = c.text0, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

@Composable
private fun ScreenColumn(footer: @Composable ColumnScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 12.dp),
            content = content,
        )
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = footer,
        )
    }
}

// ---------------------------------------------------------------- Conversations

@Composable
private fun ConversationsScreen(
    onOpen: (Session) -> Unit,
    onStarted: (Session?) -> Unit,
    onGoTo: (Int) -> Unit,
) {
    val c = LocalArgos.current
    val context = LocalContext.current
    val ready = Setup.ready
    val newTitle = stringResource(R.string.conv_title, Sessions.nextNumber.toInt())
    val resumedTitle = stringResource(R.string.conv_resumed_title, Sessions.nextNumber.toInt())
    // Null: no question open. Otherwise, whether the question is for a resume.
    var picking by remember { mutableStateOf<Boolean?>(null) }

    fun choices(resume: Boolean) = Accounts.list.filter {
        Setup.versions.containsKey(it.cli) && (!resume || it.cli.resumeCommand != null)
    }

    fun start(account: Account, resume: Boolean) {
        val command = if (resume) account.cli.resumeCommand ?: return else account.cli.command
        val title = if (resume) resumedTitle else newTitle
        onStarted(Sessions.open(context, account, command, title))
    }

    fun ask(resume: Boolean) {
        val options = choices(resume)
        if (options.size == 1) start(options.first(), resume) else if (options.isNotEmpty()) picking = resume
    }

    ScreenColumn(
        footer = {
            if (ready) {
                PrimaryButton(stringResource(R.string.conv_new), Modifier.fillMaxWidth()) { ask(false) }
                SecondaryButton(stringResource(R.string.conv_resume), Modifier.fillMaxWidth()) { ask(true) }
            }
        },
    ) {
        ScreenTitle(stringResource(R.string.nav_conversations), stringResource(R.string.conv_subtitle))
        if (!ready) {
            Card {
                Text(stringResource(R.string.conv_not_ready_title), color = c.text0, fontWeight = FontWeight.SemiBold)
                Text(
                    stringResource(R.string.conv_not_ready_body),
                    color = c.text1,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
                )
                PrimaryButton(stringResource(R.string.conv_go_system)) { onGoTo(TAB_SYSTEM) }
            }
            return@ScreenColumn
        }
        val running = Sessions.list.filter { it.pty.exitStatus == null }
        val ended = Sessions.list.filter { it.pty.exitStatus != null }
        if (running.isEmpty() && ended.isEmpty()) {
            Text(stringResource(R.string.conv_empty), color = c.text2, fontSize = 14.sp)
        }
        if (running.isNotEmpty()) {
            SectionLabel(stringResource(R.string.conv_running))
            running.forEach { SessionRow(it, onOpen) }
        }
        if (ended.isNotEmpty()) {
            SectionLabel(stringResource(R.string.conv_ended))
            ended.forEach { SessionRow(it, onOpen) }
        }
    }

    picking?.let { resume ->
        AlertDialog(
            onDismissRequest = { picking = null },
            title = { Text(stringResource(R.string.conv_pick_title)) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    choices(resume).forEach { account ->
                        SecondaryButton(
                            stringResource(R.string.conv_row_detail, account.cli.label, account.name),
                            Modifier.fillMaxWidth(),
                        ) {
                            picking = null
                            start(account, resume)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { picking = null }) {
                    Text(stringResource(R.string.action_cancel), color = c.text0)
                }
            },
            shape = SurfaceShape,
            containerColor = c.bg1,
        )
    }
}

@Composable
private fun SessionRow(session: Session, onOpen: (Session) -> Unit) {
    val c = LocalArgos.current
    val context = LocalContext.current
    val exit = session.pty.exitStatus
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(ControlShape)
            .background(c.bg1)
            .clickable { onOpen(session) }
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                session.title,
                color = c.text0,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                session.detail,
                color = c.text1,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (exit == null) {
            Text(stringResource(R.string.state_running), color = c.success, fontSize = 13.sp)
        } else {
            Column(horizontalAlignment = Alignment.End) {
                Text(stringResource(R.string.state_exited, exit), color = c.text2, fontSize = 13.sp)
                TextButton(onClick = { Sessions.close(context, session) }) {
                    Text(stringResource(R.string.action_close), color = c.text0)
                }
            }
        }
    }
}

// --------------------------------------------------------------------- Accounts

@Composable
private fun AccountsScreen(onStarted: (Session?) -> Unit) {
    val c = LocalArgos.current
    val context = LocalContext.current
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Account?>(null) }

    LaunchedEffect(Setup.versions.size) {
        if (Accounts.list.any { Accounts.auth[it.id] == null }) Accounts.refreshAll(context)
    }

    ScreenColumn(
        footer = {
            PrimaryButton(stringResource(R.string.acc_add), Modifier.fillMaxWidth()) { adding = true }
        },
    ) {
        ScreenTitle(stringResource(R.string.nav_accounts), stringResource(R.string.acc_subtitle))
        Cli.entries.forEach { cli ->
            val installed = Setup.versions.containsKey(cli)
            val accounts = Accounts.list.filter { it.cli == cli }
            SectionLabel(cli.label)
            if (!installed) {
                Text(
                    stringResource(R.string.acc_cli_missing),
                    color = c.text2,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            accounts.forEach { account ->
                AccountCard(
                    account = account,
                    installed = installed,
                    removable = accounts.size > 1,
                    onStarted = onStarted,
                    onRemove = { removing = account },
                )
            }
        }
        Text(
            stringResource(R.string.acc_note),
            color = c.text2,
            fontSize = 13.sp,
            modifier = Modifier.padding(top = 8.dp),
        )
    }

    if (adding) {
        var name by remember { mutableStateOf("") }
        var cli by remember { mutableStateOf(Cli.CLAUDE) }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text(stringResource(R.string.acc_add)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Cli.entries.forEach { option ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 44.dp)
                                .clip(ControlShape)
                                .background(if (option == cli) c.bg3 else c.bg1)
                                .clickable { cli = option }
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(option.label, color = if (option == cli) c.text0 else c.text1, fontSize = 14.sp)
                        }
                    }
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(40) },
                        singleLine = true,
                        label = { Text(stringResource(R.string.acc_add_name)) },
                        shape = SurfaceShape,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        Accounts.add(context, cli, name)
                        adding = false
                    },
                ) { Text(stringResource(R.string.acc_add_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { adding = false }) {
                    Text(stringResource(R.string.action_cancel), color = c.text0)
                }
            },
            shape = SurfaceShape,
            containerColor = c.bg1,
        )
    }
    removing?.let { account ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.acc_remove_title, account.name)) },
            text = { Text(stringResource(R.string.acc_remove_body)) },
            confirmButton = {
                TextButton(onClick = {
                    Sessions.list.filter { it.account == account }.forEach { Sessions.close(context, it) }
                    Accounts.remove(context, account)
                    removing = null
                }) { Text(stringResource(R.string.acc_remove), color = c.error) }
            },
            dismissButton = {
                TextButton(onClick = { removing = null }) {
                    Text(stringResource(R.string.action_cancel), color = c.text0)
                }
            },
            shape = SurfaceShape,
            containerColor = c.bg1,
        )
    }
}

@Composable
private fun AccountCard(
    account: Account,
    installed: Boolean,
    removable: Boolean,
    onStarted: (Session?) -> Unit,
    onRemove: () -> Unit,
) {
    val c = LocalArgos.current
    val context = LocalContext.current
    val cli = account.cli
    val state = Accounts.auth[account.id] ?: AuthState.Unknown
    val signInTitle = stringResource(R.string.acc_sign_in_title, account.name)
    Card(Modifier.padding(bottom = 8.dp)) {
        Text(
            account.name,
            color = c.text0,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            when {
                cli.statusCommand == null -> stringResource(R.string.acc_state_in_cli)
                state == AuthState.Checking -> stringResource(R.string.acc_state_checking)
                state == AuthState.SignedOut -> stringResource(R.string.acc_state_out)
                state is AuthState.SignedIn ->
                    if (state.plan == null) {
                        stringResource(R.string.acc_state_in)
                    } else {
                        stringResource(R.string.acc_state_in_plan, state.plan)
                    }
                else -> stringResource(R.string.acc_state_unknown)
            },
            color = when {
                cli.statusCommand == null -> c.text2
                state is AuthState.SignedIn -> c.success
                state == AuthState.SignedOut -> c.warn
                else -> c.text2
            },
            fontSize = 13.sp,
        )
        val login = cli.loginCommand
        if (login == null && !removable) return@Card
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (login != null) {
                if (state is AuthState.SignedIn) {
                    SecondaryButton(stringResource(R.string.acc_sign_out), enabled = installed) {
                        Accounts.signOut(context, account)
                    }
                } else {
                    SecondaryButton(
                        stringResource(R.string.acc_sign_in),
                        enabled = installed && state != AuthState.Checking,
                    ) {
                        val app = context.applicationContext
                        onStarted(
                            Sessions.open(
                                context,
                                account,
                                login,
                                signInTitle,
                                onExit = { Accounts.refresh(app, account) },
                            ),
                        )
                    }
                }
            }
            if (removable) {
                SecondaryButton(stringResource(R.string.acc_remove), danger = true, onClick = onRemove)
            }
        }
    }
}

// ----------------------------------------------------------------------- System

@Composable
private fun SystemScreen(appVersion: String, onOpenDiagnostics: () -> Unit, onStarted: (Session?) -> Unit) {
    val shellTitle = stringResource(R.string.sys_shell)
    val c = LocalArgos.current
    val context = LocalContext.current
    val running = Setup.running
    val version = Setup.claudeVersion
    val failure = Setup.failure
    val anyFailed = Setup.steps.any { it == StepState.Failed }

    ScreenColumn(
        footer = {
            if (version == null && !running) {
                PrimaryButton(
                    stringResource(if (anyFailed) R.string.sys_retry else R.string.sys_install),
                    Modifier.fillMaxWidth(),
                ) { Setup.start(context) }
            }
        },
    ) {
        ScreenTitle(
            stringResource(R.string.nav_system),
            stringResource(if (version != null) R.string.sys_subtitle_ready else R.string.sys_subtitle_setup),
        )
        UpdateCard()
        SectionLabel(stringResource(R.string.sys_steps))
        Card {
            StepRow(Setup.STEP_BASE, R.string.sys_step_base, R.string.sys_step_base_detail)
            StepRow(Setup.STEP_TOOLS, R.string.sys_step_tools, R.string.sys_step_tools_detail)
            StepRow(Setup.STEP_CLAUDE, R.string.sys_step_claude, R.string.sys_step_claude_detail)
            StepRow(Setup.STEP_VERIFY, R.string.sys_step_verify, R.string.sys_step_verify_detail, last = true)
        }
        if (running && Setup.lastLine.isNotEmpty()) {
            Text(
                Setup.lastLine,
                color = c.text2,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        if (version == null && !running) {
            Text(
                stringResource(R.string.sys_install_note),
                color = c.text1,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
        if (version != null) {
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.sys_installed, version), color = c.text0, fontSize = 14.sp)
            Spacer(Modifier.height(10.dp))
            SecondaryButton(stringResource(R.string.sys_update), enabled = !running && Sessions.runningCount == 0) {
                Setup.start(context, update = true)
            }
        }
        if (version != null) {
            SectionLabel(stringResource(R.string.sys_other))
            Cli.entries.filter { it.npmPackage != null }.forEach { cli ->
                val installed = Setup.versions[cli]
                val step = Setup.cliSteps[cli]
                Card(Modifier.padding(bottom = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(cli.label, color = c.text0, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(
                                when {
                                    step == StepState.Running -> stringResource(R.string.step_running)
                                    step == StepState.Failed -> stringResource(R.string.step_failed)
                                    installed != null -> stringResource(R.string.sys_cli_installed, installed)
                                    else -> stringResource(R.string.sys_cli_missing, cli.installedMb)
                                },
                                color = when (step) {
                                    StepState.Running -> c.accent
                                    StepState.Failed -> c.error
                                    else -> c.text1
                                },
                                fontSize = 13.sp,
                            )
                        }
                        SecondaryButton(
                            stringResource(if (installed == null) R.string.sys_install else R.string.sys_update_short),
                            enabled = !running && (installed == null || Sessions.runningCount == 0),
                        ) { Setup.installCli(context, cli) }
                    }
                }
            }
        }
        if (failure != null) {
            SectionLabel(stringResource(R.string.sys_failure))
            Card {
                SelectionContainer {
                    Text(failure, color = c.error, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // A plain shell in the guest, for the things no screen covers.
            SecondaryButton(
                stringResource(R.string.sys_shell),
                enabled = !running && Setup.steps[Setup.STEP_TOOLS] == StepState.Done,
            ) { onStarted(Sessions.openShell(context, shellTitle)) }
            SecondaryButton(stringResource(R.string.sys_diagnostics), onClick = onOpenDiagnostics)
        }
        Text(
            stringResource(R.string.sys_about, appVersion),
            color = c.text2,
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 16.dp),
        )
    }
}

/** Shown only in released builds, when there is something to say about updates. */
@Composable
private fun UpdateCard() {
    val c = LocalArgos.current
    val context = LocalContext.current
    if (!Updater.enabled(context)) return
    val state = Updater.state
    Card(Modifier.padding(bottom = 4.dp)) {
        Text(
            when (state) {
                Updater.State.Idle -> stringResource(R.string.upd_idle)
                Updater.State.Checking -> stringResource(R.string.upd_checking)
                Updater.State.UpToDate -> stringResource(R.string.upd_none)
                is Updater.State.Available -> stringResource(R.string.upd_available, state.version)
                is Updater.State.Downloading -> stringResource(R.string.upd_downloading, state.percent)
                Updater.State.Installing -> stringResource(R.string.upd_installing)
                is Updater.State.Failed -> stringResource(R.string.upd_failed, state.message)
            },
            color = if (state is Updater.State.Failed) c.error else c.text0,
            fontSize = 14.sp,
        )
        if (state is Updater.State.Available && Sessions.runningCount > 0) {
            Text(
                stringResource(R.string.upd_sessions),
                color = c.warn,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        if (state is Updater.State.Available) {
            SecondaryButton(
                stringResource(R.string.upd_update),
                enabled = Sessions.runningCount == 0 && !Setup.running,
            ) { Updater.install(context, state) }
        } else {
            SecondaryButton(
                stringResource(R.string.upd_check),
                enabled = state !is Updater.State.Checking &&
                    state !is Updater.State.Downloading &&
                    state != Updater.State.Installing,
            ) { Updater.check(context, manual = true) }
        }
    }
}

@Composable
private fun StepRow(index: Int, title: Int, detail: Int, last: Boolean = false) {
    val c = LocalArgos.current
    val state = Setup.steps[index]
    Row(
        Modifier.fillMaxWidth().padding(bottom = if (last) 0.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), color = c.text0, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(stringResource(detail), color = c.text1, fontSize = 13.sp)
        }
        Text(
            stringResource(
                when (state) {
                    StepState.Pending -> R.string.step_pending
                    StepState.Running -> R.string.step_running
                    StepState.Done -> R.string.step_done
                    StepState.Failed -> R.string.step_failed
                },
            ),
            color = when (state) {
                StepState.Pending -> c.text2
                StepState.Running -> c.accent
                StepState.Done -> c.success
                StepState.Failed -> c.error
            },
            fontSize = 13.sp,
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}
