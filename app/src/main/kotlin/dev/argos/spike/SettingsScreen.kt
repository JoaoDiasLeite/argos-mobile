package dev.argos.spike

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SettingsScreen() {
    val m = LocalMetrics.current
    val section = Nav.settingsSection
    Column(Modifier.fillMaxSize()) {
        PageHeader(stringResource(R.string.set_title), null)
        SegTabs(
            listOf(
                stringResource(R.string.set_appearance),
                stringResource(R.string.set_general),
                stringResource(R.string.set_system),
            ),
            section,
            Modifier.padding(start = m.gutter - 4.dp, end = m.gutter, bottom = 8.dp),
        ) { Nav.settingsSection = it }
        Hairline()
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            when (section) {
                0 -> AppearanceSection()
                1 -> GeneralSection()
                else -> SystemSection()
            }
            Spacer(Modifier.height(24.dp))
        }
        VersionBar()
    }
}

@Composable
private fun GroupTitle(text: String) {
    Eyebrow(text, Modifier.padding(top = LocalMetrics.current.sectionGap))
    Hairline(Modifier.padding(horizontal = LocalMetrics.current.gutter))
}

@Composable
private fun AppearanceSection() {
    val c = LocalArgos.current
    var palettes by remember { mutableStateOf(false) }
    val palette = Palettes.byId(Settings.palette.value)
    val modes = listOf("system", "light", "dark")

    SettingRow(stringResource(R.string.set_mode)) {
        Segmented(
            listOf(
                stringResource(R.string.set_mode_system),
                stringResource(R.string.set_mode_light),
                stringResource(R.string.set_mode_dark),
            ),
            modes.indexOf(Settings.themeMode.value).coerceAtLeast(0),
        ) { Settings.themeMode.value = modes[it] }
    }
    SettingRow(stringResource(R.string.set_density)) {
        Segmented(
            listOf(stringResource(R.string.set_density_comfortable), stringResource(R.string.set_density_compact)),
            if (Settings.compact.value) 1 else 0,
        ) { Settings.compact.value = it == 1 }
    }
    SettingRow(stringResource(R.string.set_preset)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).background(c.accent, CircleShape))
            Spacer(Modifier.width(8.dp))
            SelectTrigger(palette.name) { palettes = true }
        }
    }
    GroupTitle(stringResource(R.string.set_type))
    SettingRow(stringResource(R.string.session_text_size)) {
        Stepper(Settings.terminalTextSize.value, 8..18, stringResource(R.string.session_text_size)) {
            Settings.terminalTextSize.value = it
        }
    }

    if (palettes) {
        val dark = c.dark
        Sheet(stringResource(R.string.set_preset), onDismiss = { palettes = false }) {
            Palettes.all.forEach { option ->
                val colors = if (dark) option.dark else option.light
                Row(
                    Modifier
                        .fillMaxWidth()
                        .selectable(selected = option.id == Settings.palette.value, role = Role.RadioButton) {
                            Settings.palette.value = option.id
                            palettes = false
                        }
                        .heightIn(min = 50.dp)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier.border(1.dp, c.borderLight, SurfaceShape).padding(1.dp),
                    ) {
                        Box(Modifier.size(width = 16.dp, height = 20.dp).background(colors.bg0))
                        Box(Modifier.size(width = 16.dp, height = 20.dp).background(colors.bg2))
                        Box(Modifier.size(width = 16.dp, height = 20.dp).background(colors.accent))
                    }
                    Text(
                        option.name,
                        color = c.text0,
                        fontSize = 15.sp,
                        modifier = Modifier.weight(1f).padding(start = 14.dp),
                    )
                    if (option.id == palette.id) Icon(Icons.Check, null, tint = c.accent, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun GeneralSection() {
    val context = LocalContext.current
    val host = LocalHost.current
    var sheet by remember { mutableStateOf<String?>(null) }
    val running = Setup.running

    val language = host.language()
    if (language != null) {
        SettingRow(stringResource(R.string.set_language)) {
            SelectTrigger(
                when {
                    language.startsWith("pt") -> "Português (Portugal)"
                    language.startsWith("en") -> "English"
                    else -> stringResource(R.string.set_language_system)
                },
            ) { sheet = "language" }
        }
    }
    SettingRow(
        stringResource(R.string.set_accounts),
        hint = stringResource(
            R.string.set_accounts_count,
            Accounts.list.count { Accounts.auth[it.id] is AuthState.SignedIn },
        ),
    ) {
        GhostButton(stringResource(R.string.action_manage)) { Nav.push(Route.AccountList) }
    }
    val now = System.currentTimeMillis()
    SettingRow(stringResource(R.string.limits_title), hint = limitsLine(Limits.summarize(limitReadings(), now), now)) {
        GhostButton(stringResource(R.string.action_open)) { Nav.push(Route.Limits) }
    }

    GroupTitle(stringResource(R.string.set_clis))
    Cli.entries.forEach { cli ->
        val version = Setup.versions[cli]
        val step = Setup.cliSteps[cli]
        SettingRow(
            cli.label,
            hint = when {
                step == StepState.Running -> stringResource(R.string.set_cli_installing)
                step == StepState.Failed -> stringResource(R.string.set_cli_failed)
                version != null -> "v$version"
                cli.installedMb > 0 -> stringResource(R.string.set_cli_missing, cli.installedMb)
                else -> stringResource(R.string.set_cli_missing_plain)
            },
        ) {
            if (version != null) {
                Toggle(Settings.enabled(cli), cli.label) { Settings.setEnabled(cli, it) }
            } else {
                GhostButton(stringResource(R.string.action_install), enabled = !running) {
                    if (Metered.allows(context)) Setup.installCli(context, cli)
                }
            }
        }
    }
    SettingRow(
        stringResource(R.string.set_cli_updates),
        hint = when {
            running -> Setup.lastLine.ifBlank { stringResource(R.string.set_cli_installing) }.take(80)
            Setup.waiting -> stringResource(R.string.set_cli_updates_waiting)
            Sessions.runningCount + Chats.busyCount > 0 -> stringResource(R.string.set_cli_updates_busy)
            else -> null
        },
    ) {
        GhostButton(stringResource(if (Setup.waiting) R.string.action_cancel else R.string.set_update_now), enabled = !running) {
            if (Setup.waiting || Metered.allows(context)) Setup.updateAll(context)
        }
    }
    val previous = remember(Setup.claudeVersion, running) { Setup.previousClaude(context) }
    if (previous != null) {
        SettingRow(stringResource(R.string.set_cli_back), hint = stringResource(R.string.set_cli_back_hint)) {
            GhostButton("v$previous", enabled = !running && Sessions.runningCount + Chats.busyCount == 0) { Setup.useClaude(context, previous) }
        }
    }
    SettingRow(stringResource(R.string.set_wifi_only), hint = stringResource(R.string.set_wifi_only_hint)) {
        Toggle(Settings.wifiOnly.value, stringResource(R.string.set_wifi_only)) { Settings.wifiOnly.value = it }
    }
    if (!running) {
        Setup.failure?.let { failure ->
            Block(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), kind = BlockKind.Error) {
                Text(stringResource(R.string.set_failed), color = LocalArgos.current.error, fontSize = 14.sp)
                val host = LocalHost.current
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostButton(stringResource(R.string.report_title)) { Report.open = true }
                    GhostButton(stringResource(R.string.action_copy), icon = Icons.Copy) { host.copy(failure) }
                }
                if (Settings.devMode.value) {
                    Text(
                        failure.takeLast(900),
                        color = LocalArgos.current.text1,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
    }

    GroupTitle(stringResource(R.string.set_chats))
    SettingRow(stringResource(R.string.set_chat_form), hint = stringResource(R.string.set_chat_form_hint)) {
        Segmented(
            listOf(stringResource(R.string.set_chat_form_chat), stringResource(R.string.set_chat_form_terminal)),
            if (Settings.chatForm.value) 0 else 1,
        ) { Settings.chatForm.value = it == 0 }
    }
    if (Settings.chatForm.value && Setup.versions[Cli.CODEX] != null) {
        SettingRow(stringResource(R.string.set_codex_talk), hint = stringResource(R.string.set_codex_talk_hint)) {
            Toggle(Settings.codexTalk.value, stringResource(R.string.set_codex_talk)) { Settings.codexTalk.value = it }
        }
    }

    GroupTitle(stringResource(R.string.set_security))
    SettingRow(stringResource(R.string.lock_setting), hint = stringResource(R.string.lock_setting_hint)) {
        Toggle(Settings.appLock.value, stringResource(R.string.lock_setting)) { host.setLock(it) }
    }

    GroupTitle(stringResource(R.string.set_navigation))
    SettingRow(stringResource(R.string.set_open_on)) {
        SelectTrigger(
            stringResource(
                when (Settings.openOn.value) {
                    "chat" -> R.string.nav_chat
                    "last" -> R.string.set_open_last
                    else -> R.string.nav_home
                },
            ),
        ) { sheet = "open" }
    }

    when (sheet) {
        "language" -> OptionSheet(
            stringResource(R.string.set_language),
            listOf(
                Option("", stringResource(R.string.set_language_system)),
                Option("en", "English"),
                Option("pt-PT", "Português (Portugal)"),
            ),
            when {
                language == null || language.isEmpty() -> ""
                language.startsWith("pt") -> "pt-PT"
                else -> "en"
            },
            onDismiss = { sheet = null },
        ) {
            sheet = null
            host.setLanguage(it)
        }
        "open" -> OptionSheet(
            stringResource(R.string.set_open_on),
            listOf(
                Option("home", stringResource(R.string.nav_home)),
                Option("chat", stringResource(R.string.nav_chat)),
                Option("last", stringResource(R.string.set_open_last)),
            ),
            Settings.openOn.value,
            onDismiss = { sheet = null },
        ) {
            Settings.openOn.value = it
            sheet = null
        }
    }
}

@Composable
private fun SystemSection() {
    val c = LocalArgos.current
    val context = LocalContext.current
    val host = LocalHost.current
    val running = Setup.running
    val shellTitle = stringResource(R.string.alpha_shell)
    var allowed by remember { mutableStateOf(host.notificationsAllowed()) }

    SettingRow(
        stringResource(R.string.set_base),
        hint = stringResource(if (running) R.string.set_base_working else R.string.set_base_ok),
    ) {
        GhostButton(stringResource(R.string.set_repair), enabled = !running) { Setup.start(context) }
    }
    SettingRow(stringResource(R.string.storage_title), hint = stringResource(R.string.storage_hint)) {
        GhostButton(stringResource(R.string.action_open)) { Nav.push(Route.StorageUse) }
    }
    // Updates live at the foot of the page, next to the version.
    if (!Updater.enabled(context)) {
        SettingRow(stringResource(R.string.set_app_updates), hint = stringResource(R.string.upd_test_build)) {}
    }

    GroupTitle(stringResource(R.string.set_desktop))
    SettingRow(
        stringResource(R.string.import_title),
        hint = stringResource(R.string.import_hint),
        onClick = { if (!ProfileImport.busy) host.importProfile() },
    ) {
        if (ProfileImport.busy) Chip(stringResource(R.string.import_reading))
    }
    ProfileImport.found?.let { found ->
        var appearance by remember(found) { mutableStateOf(false) }
        var passphrase by remember(found) { mutableStateOf("") }
        var chosen by remember(found) { mutableStateOf(emptySet<Int>()) }
        val claude = Accounts.list.filter { it.cli == Cli.CLAUDE }
        var account by remember(found) { mutableStateOf(Settings.defaultAccount(Cli.CLAUDE) ?: claude.firstOrNull()) }
        Sheet(stringResource(R.string.import_title), onDismiss = { ProfileImport.found = null }) {
            Text(
                stringResource(R.string.import_found, found.servers.size) +
                    if (found.skipped > 0) " " + stringResource(R.string.import_skipped, found.skipped) else "",
                color = c.text0,
                fontSize = 15.sp,
                lineHeight = 21.sp,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Helper(stringResource(R.string.import_no_secrets), Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
            if (found.sealed != null) {
                KeepPrivate()
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp)) {
                    Field(
                        stringResource(R.string.import_passphrase),
                        helper = stringResource(if (ProfileImport.wrong) R.string.import_wrong else R.string.import_passphrase_helper),
                    ) {
                        TextInput(
                            passphrase, { passphrase = it }, "", Modifier.fillMaxWidth(),
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, secret = true,
                        )
                    }
                }
            }
            if (found.appearance) {
                SettingRow(stringResource(R.string.import_appearance)) {
                    Toggle(appearance, stringResource(R.string.import_appearance)) { appearance = it }
                }
            }
            if (found.chats.isNotEmpty() && account != null) {
                Eyebrow(stringResource(R.string.import_chats), Modifier.padding(top = 18.dp))
                Helper(stringResource(R.string.import_chats_helper), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp))
                found.chats.forEach { origin ->
                    fun turn() {
                        chosen = if (origin.index in chosen) chosen - origin.index else chosen + origin.index
                    }
                    SettingRow(origin.name, hint = stringResource(R.string.import_chats_count, origin.chats), onClick = ::turn) {
                        Toggle(origin.index in chosen, origin.name) { turn() }
                    }
                }
                if (claude.size > 1 && chosen.isNotEmpty()) {
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                        Field(stringResource(R.string.import_chats_account)) {
                            TagRow(claude.map { it.name }, { it == account?.name }) { name -> account = claude.first { it.name == name } }
                        }
                    }
                }
            }
            PrimaryButton(
                stringResource(R.string.import_do),
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp),
                enabled = (found.servers.isNotEmpty() || appearance || chosen.isNotEmpty()) && !ProfileImport.busy,
            ) {
                ProfileImport.wanted = account?.let { to -> found.chats.filter { it.index in chosen } to to }
                if (passphrase.isEmpty()) ProfileImport.apply(context, found, appearance) else ProfileImport.applyWith(context, found, appearance, passphrase)
            }
        }
    }
    ProfileImport.problem?.let { problem ->
        Sheet(stringResource(R.string.import_title), onDismiss = { ProfileImport.problem = null }) {
            Block(Modifier.padding(horizontal = 16.dp), BlockKind.Warn) {
                Text(
                    stringResource(
                        when (problem) {
                            ProfileImport.Problem.NotArgos -> R.string.import_not_argos
                            ProfileImport.Problem.Empty -> R.string.import_empty
                            ProfileImport.Problem.Unreadable -> R.string.import_unreadable
                        },
                    ),
                    color = c.text1,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
            }
        }
    }
    ProfileImport.done?.let { count ->
        Sheet(stringResource(R.string.import_title), onDismiss = { ProfileImport.done = null }) {
            Text(
                stringResource(R.string.import_done, count),
                color = c.text0,
                fontSize = 15.sp,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            ProfileImport.brought?.let { chats ->
                Text(
                    stringResource(R.string.import_chats_done, chats.chats) +
                        if (chats.left > 0) " " + stringResource(R.string.import_chats_left, chats.left) else "",
                    color = c.text0,
                    fontSize = 15.sp,
                    lineHeight = 21.sp,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp),
                )
            }
            GhostButton(
                stringResource(R.string.import_see_servers),
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp),
            ) {
                ProfileImport.done = null
                Nav.go(Nav.SERVERS)
            }
        }
    }

    BackupGroup()

    GroupTitle(stringResource(R.string.set_sessions))
    SettingRow(stringResource(R.string.set_background), hint = stringResource(R.string.set_background_hint)) {}
    var resting by remember { mutableStateOf(false) }
    val idle = Settings.idleSleep.value
    val never = stringResource(R.string.set_idle_never)
    SettingRow(stringResource(R.string.set_idle), hint = stringResource(R.string.set_idle_hint), onClick = { resting = true }) {
        Chip(if (idle == 0) never else stringResource(R.string.set_idle_minutes, idle))
    }
    if (resting) {
        OptionSheet(
            stringResource(R.string.set_idle),
            listOf(Option("0", never)) + listOf(5, 15, 30).map { Option("$it", stringResource(R.string.set_idle_minutes, it)) },
            "$idle",
            onDismiss = { resting = false },
        ) {
            Settings.idleSleep.value = it.toInt()
            KeepAlive.update(context)
            resting = false
        }
    }
    SettingRow(
        stringResource(R.string.set_notifications),
        hint = stringResource(if (allowed) R.string.set_notifications_on else R.string.set_notifications_off),
    ) {
        if (!allowed) {
            GhostButton(stringResource(R.string.action_allow)) {
                host.askForNotifications()
                allowed = host.notificationsAllowed()
            }
        }
    }

    GroupTitle(stringResource(R.string.set_help))
    SettingRow(stringResource(R.string.report_title), hint = stringResource(R.string.report_hint), onClick = { Report.open = true }) {}

    if (Settings.devMode.value && (Settings.alphaShell.value || Settings.alphaDiagnostics.value)) {
        GroupTitle(stringResource(R.string.set_developer))
        if (Settings.alphaShell.value) {
            SettingRow(stringResource(R.string.alpha_shell), hint = stringResource(R.string.alpha_shell_hint)) {
                GhostButton(stringResource(R.string.action_open)) { Nav.open(Sessions.openShell(context, shellTitle)) }
            }
        }
        if (Settings.alphaDiagnostics.value) {
            SettingRow(stringResource(R.string.alpha_diagnostics), hint = stringResource(R.string.alpha_diagnostics_hint)) {
                GhostButton(stringResource(R.string.action_open), onClick = host.openDiagnostics)
            }
        }
    }
}

/** Projects, conversations and servers, out to one file and back. */
@Composable
private fun AutoBackupSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val host = LocalHost.current
    val times = AutoBackup.Every.entries
    var every by remember { mutableStateOf(AutoBackup.every) }
    var files by remember { mutableStateOf(AutoBackup.withFiles) }
    // Null until it is written in: the one there is stays.
    var secret by remember { mutableStateOf<String?>(null) }
    var refused by remember { mutableStateOf(false) }
    KeepPrivate()
    Sheet(stringResource(R.string.auto_title), onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Segmented(
                listOf(R.string.auto_never, R.string.auto_day, R.string.auto_week).map { stringResource(it) },
                times.indexOf(every),
            ) { every = times[it] }
            Field(stringResource(R.string.auto_folder), helper = stringResource(R.string.auto_folder_helper)) {
                SelectTrigger(AutoBackup.folderName() ?: stringResource(R.string.auto_folder_none), Modifier.fillMaxWidth()) { host.pickBackupFolder() }
            }
            Field(
                stringResource(R.string.backup_secret),
                helper = stringResource(if (refused) R.string.auto_secret_refused else if (AutoBackup.closed) R.string.auto_secret_kept else R.string.backup_secret_helper),
            ) { TextInput(secret.orEmpty(), { secret = it }, if (AutoBackup.closed && secret == null) "••••••••" else "", Modifier.fillMaxWidth(), capitalize = false) }
            if (AutoBackup.closed) {
                GhostButton(stringResource(R.string.auto_secret_none), danger = true) {
                    secret = ""
                }
            }
        }
        SettingRow(stringResource(R.string.backup_files), hint = stringResource(R.string.backup_files_hint)) {
            Toggle(files, stringResource(R.string.backup_files)) { files = it }
        }
        Helper(stringResource(R.string.auto_kept, AutoBackup.KEPT), Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp))
        PrimaryButton(
            stringResource(R.string.action_save),
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp),
            enabled = every == AutoBackup.Every.Never || AutoBackup.folder != null,
        ) {
            if (AutoBackup.set(context, every, files, secret)) onDismiss() else refused = true
        }
    }
}

@Composable
private fun BackupGroup() {
    val context = LocalContext.current
    val host = LocalHost.current
    val free = Setup.ready && !Setup.running && !Backup.busy
    var asking by remember { mutableStateOf(false) }

    GroupTitle(stringResource(R.string.backup_title))
    SettingRow(stringResource(R.string.backup_make), hint = stringResource(R.string.backup_make_hint), onClick = { if (free) asking = true }) {
        if (Backup.busy) Chip(stringResource(R.string.backup_working))
    }
    SettingRow(stringResource(R.string.backup_restore), hint = stringResource(R.string.backup_restore_hint), onClick = { if (free) host.pickBackup() }) {}

    var automatic by remember { mutableStateOf(false) }
    val every = AutoBackup.every
    SettingRow(
        stringResource(R.string.auto_title),
        hint = when {
            every == AutoBackup.Every.Never -> stringResource(R.string.auto_hint)
            AutoBackup.failed -> stringResource(R.string.auto_failed) + ". " + stringResource(R.string.auto_failed_hint)
            AutoBackup.lastAt > 0 -> stringResource(R.string.auto_last, ago(AutoBackup.lastAt))
            else -> stringResource(R.string.auto_first)
        },
        onClick = { automatic = true },
    ) { if (every != AutoBackup.Every.Never) Chip(stringResource(if (every == AutoBackup.Every.Day) R.string.auto_day else R.string.auto_week)) }
    if (automatic) AutoBackupSheet { automatic = false }

    if (asking) {
        var files by remember { mutableStateOf(true) }
        var secret by remember { mutableStateOf("") }
        KeepPrivate()
        Sheet(stringResource(R.string.backup_make), onDismiss = { asking = false }) {
            Helper(stringResource(R.string.backup_left_out), Modifier.padding(horizontal = 16.dp))
            SettingRow(stringResource(R.string.backup_files), hint = stringResource(R.string.backup_files_hint)) {
                Toggle(files, stringResource(R.string.backup_files)) { files = it }
            }
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                Field(stringResource(R.string.backup_secret), helper = stringResource(R.string.backup_secret_helper)) {
                    // Shown as written: a slip here would close the backup for good.
                    TextInput(secret, { secret = it }, "", Modifier.fillMaxWidth(), capitalize = false)
                }
            }
            PrimaryButton(
                stringResource(R.string.backup_where),
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp),
            ) {
                asking = false
                Backup.withFiles = files
                Backup.passphrase = secret.ifEmpty { null }
                host.makeBackup()
            }
        }
    }
    Backup.closed?.let { source ->
        var secret by remember { mutableStateOf("") }
        Sheet(stringResource(R.string.backup_restore), onDismiss = { Backup.closed = null }) {
            KeepPrivate()
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Field(stringResource(R.string.backup_secret), helper = stringResource(if (Backup.wrong) R.string.backup_wrong else R.string.backup_closed)) {
                    TextInput(secret, { secret = it }, "", Modifier.fillMaxWidth(), capitalize = false)
                }
                PrimaryButton(stringResource(R.string.backup_open), Modifier.fillMaxWidth(), enabled = secret.isNotEmpty() && !Backup.busy) {
                    Backup.look(context, source, secret)
                }
            }
        }
    }
    Backup.found?.let { found ->
        Sheet(stringResource(R.string.backup_restore), onDismiss = { Backup.found = null }) {
            SheetText(stringResource(R.string.backup_found, found.lists.projects.size, found.lists.chats.size, found.lists.servers.size))
            Helper(stringResource(R.string.backup_merge), Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
            PrimaryButton(
                stringResource(R.string.backup_restore_do),
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp),
            ) { Backup.putBack(context, found) }
        }
    }
    Backup.end?.let { end ->
        Sheet(stringResource(R.string.backup_title), onDismiss = { Backup.end = null }) {
            SheetText(
                when (end) {
                    is Backup.End.Made -> stringResource(R.string.backup_made, end.files) +
                        if (end.unread > 0) " " + stringResource(R.string.backup_unread, end.unread) else ""
                    is Backup.End.PutBack -> stringResource(R.string.backup_back, end.chats, end.files) +
                        if (end.left > 0) " " + stringResource(R.string.backup_kept, end.left) else ""
                    Backup.End.NotMade -> stringResource(R.string.backup_not_made)
                    Backup.End.NotPutBack -> stringResource(R.string.backup_not_back)
                    Backup.End.NoBackup -> stringResource(R.string.backup_none)
                },
            )
        }
    }
}

@Composable
private fun SheetText(text: String) = Text(
    text,
    color = LocalArgos.current.text0,
    fontSize = 15.sp,
    lineHeight = 21.sp,
    modifier = Modifier.padding(horizontal = 16.dp),
)

/**
 * The version, as at the foot of the desktop app's settings. Seven taps on it
 * within four seconds turn developer mode on; the tool icon then opens Alpha.
 */
@Composable
private fun VersionBar() {
    val c = LocalArgos.current
    val context = LocalContext.current
    val host = LocalHost.current
    var taps by remember { mutableIntStateOf(0) }
    var firstTap by remember { mutableLongStateOf(0L) }
    var alpha by remember { mutableStateOf(false) }
    val dev = Settings.devMode.value
    val state = Updater.state

    Column(Modifier.fillMaxWidth().background(c.bg0)) {
        Hairline()
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier
                    .weight(1f)
                    .clickable(remember { MutableInteractionSource() }, indication = null) {
                        if (dev) return@clickable
                        val now = System.currentTimeMillis()
                        if (now - firstTap > 4000) {
                            firstTap = now
                            taps = 0
                        }
                        taps++
                        if (taps >= 7) {
                            taps = 0
                            Settings.devMode.value = true
                        }
                    }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("v${host.version}", color = c.text1, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    " · " + when {
                        !dev && taps >= 4 -> stringResource(R.string.dev_taps_left, 7 - taps)
                        state is Updater.State.Available ->
                            if (Sessions.runningCount > 0) {
                                stringResource(R.string.upd_sessions)
                            } else {
                                stringResource(R.string.upd_available, state.version)
                            }
                        state is Updater.State.Checking -> stringResource(R.string.upd_checking)
                        state is Updater.State.Downloading -> stringResource(R.string.upd_downloading, state.percent)
                        state is Updater.State.Installing -> stringResource(R.string.upd_installing)
                        state is Updater.State.Failed -> stringResource(R.string.upd_failed, state.message)
                        dev -> stringResource(R.string.dev_on)
                        else -> stringResource(R.string.upd_none)
                    },
                    color = c.text2,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (Updater.enabled(context)) {
                // One button: it looks for an update, and once there is one it installs it.
                when {
                    state is Updater.State.Available ->
                        IconBtn(
                            Icons.Download, stringResource(R.string.action_install),
                            tint = if (Sessions.runningCount == 0) c.accent else c.text2,
                        ) { if (Sessions.runningCount == 0 && Metered.allows(context)) Updater.install(context, state) }
                    state is Updater.State.Checking || state is Updater.State.Downloading ||
                        state is Updater.State.Installing ->
                        IconBtn(Icons.Refresh, stringResource(R.string.set_check), tint = c.text2) {}
                    else -> IconBtn(Icons.Refresh, stringResource(R.string.set_check)) { Updater.check(context, manual = true) }
                }
            }
            if (dev) IconBtn(Icons.Tool, "Alpha", tint = c.accent) { alpha = true }
        }
    }

    if (alpha) {
        Sheet(
            "Alpha",
            onDismiss = { alpha = false },
            badge = { Chip(stringResource(R.string.alpha_count, Settings.alphaOn, Settings.ALPHA_TOTAL)) },
        ) {
            Text(
                stringResource(R.string.alpha_body),
                color = c.text1,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
            )
            Hairline(Modifier.padding(horizontal = 16.dp))
            SettingRow(stringResource(R.string.alpha_shell), hint = stringResource(R.string.alpha_shell_hint)) {
                Toggle(Settings.alphaShell.value, stringResource(R.string.alpha_shell)) { Settings.alphaShell.value = it }
            }
            SettingRow(stringResource(R.string.alpha_diagnostics), hint = stringResource(R.string.alpha_diagnostics_hint)) {
                Toggle(Settings.alphaDiagnostics.value, stringResource(R.string.alpha_diagnostics)) {
                    Settings.alphaDiagnostics.value = it
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                GhostButton(stringResource(R.string.dev_off)) {
                    alpha = false
                    Settings.devMode.value = false
                }
            }
        }
    }
}
