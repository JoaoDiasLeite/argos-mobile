package dev.argos.spike

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What a new chat needs: which CLI, with which subscription, in which project. */
class ChatTarget(project: Project? = null) {
    var cli by mutableStateOf(firstCli())
    var account by mutableStateOf(Settings.defaultAccount(cli))
    var project by mutableStateOf(project ?: Projects.recent.first())

    fun pick(next: Cli) {
        cli = next
        account = Settings.defaultAccount(next)
    }

    /** Puts right a choice that Settings has made impossible since. */
    fun repair() {
        if (cli !in available()) pick(firstCli())
        if (account == null || account !in Accounts.list) account = Settings.defaultAccount(cli)
        if (project !in Projects.list) project = Projects.recent.first()
    }

    companion object {
        /** The CLIs a chat can start with: switched on and installed. */
        fun available(): List<Cli> = Settings.enabledClis.filter { Setup.versions[it] != null }

        fun firstCli(): Cli = available().firstOrNull() ?: Cli.CLAUDE
    }
}

/** Starts the chat and opens it. The first message, if any, becomes its name, or [named] does. */
fun startChat(ctx: Context, host: Host, target: ChatTarget, prompt: String, untitled: String, named: String = prompt) {
    val account = target.account ?: return
    // The first steps end with a chat that can be answered.
    if (Accounts.auth[account.id] is AuthState.SignedIn) Settings.guide.value = false
    val title = named.trim().lineSequence().firstOrNull().orEmpty().take(48).ifBlank { untitled }
    host.askForNotifications()
    if (Settings.chatForm.value && Chats.supports(account.cli)) {
        Nav.push(Route.Conversation(Chats.open(ctx, account, target.project, prompt, title).id))
        return
    }
    Sessions.openChat(ctx, account, target.project, prompt, title)?.let { Nav.open(it) }
}

/** The three choices of a new chat, each a select that opens a sheet. */
@Composable
fun TargetPickers(target: ChatTarget, modifier: Modifier = Modifier, stacked: Boolean = false) {
    var sheet by remember { mutableStateOf<String?>(null) }
    target.repair()
    val account = target.account

    if (stacked) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Field(stringResource(R.string.pick_cli)) {
                SelectTrigger(target.cli.label, Modifier.fillMaxWidth(), Icons.of(target.cli)) { sheet = "cli" }
            }
            Field(stringResource(R.string.pick_account)) {
                SelectTrigger(accountLabel(account), Modifier.fillMaxWidth(), Icons.User) { sheet = "account" }
            }
            Field(stringResource(R.string.pick_project)) {
                SelectTrigger(target.project.name, Modifier.fillMaxWidth(), Icons.Projects) { sheet = "project" }
            }
        }
    } else {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SelectTrigger(target.project.name, Modifier.weight(1f)) { sheet = "project" }
            SelectTrigger(target.cli.label, Modifier.weight(1.25f), Icons.of(target.cli)) { sheet = "cli" }
            SelectTrigger(accountLabel(account), Modifier.weight(1f)) { sheet = "account" }
        }
    }

    when (sheet) {
        "cli" -> OptionSheet(
            stringResource(R.string.pick_cli),
            ChatTarget.available().map { Option(it.id, it.label, Setup.versions[it]?.let { v -> "v$v" }, Icons.of(it)) },
            target.cli.id,
            onDismiss = { sheet = null },
            footer = {
                SheetLink(stringResource(R.string.pick_more_clis)) {
                    sheet = null
                    Nav.settingsSection = 1
                    Nav.go(Nav.SETTINGS)
                }
            },
        ) { id ->
            Cli.byId(id)?.let(target::pick)
            sheet = null
        }
        "account" -> OptionSheet(
            stringResource(R.string.pick_account),
            Accounts.list.filter { it.cli == target.cli }.map { Option(it.id, accountLabel(it), authLabel(it).takeIf { l -> l != accountLabel(it) }) },
            account?.id,
            onDismiss = { sheet = null },
            footer = {
                SheetLink(stringResource(R.string.pick_manage_accounts)) {
                    sheet = null
                    Nav.push(Route.AccountList)
                }
            },
        ) { id ->
            target.account = Accounts.list.firstOrNull { it.id == id }
            sheet = null
        }
        "project" -> OptionSheet(
            stringResource(R.string.pick_project),
            Projects.recent.map { Option(it.id, it.name, it.shortPath) },
            target.project.id,
            onDismiss = { sheet = null },
        ) { id ->
            target.project = Projects.byId(id)
            sheet = null
        }
    }
}

@Composable
fun SheetLink(text: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp)) {
        GhostButton(text, Modifier.fillMaxWidth(), onClick = onClick)
    }
}

/** The account's name for a select; an account that never signed in has none to show. */
@Composable
fun accountLabel(account: Account?): String = when {
    account == null -> ""
    Accounts.auth[account.id] == AuthState.SignedOut && Accounts.list.count { it.cli == account.cli } == 1 ->
        stringResource(R.string.acc_signed_out)
    else -> account.name
}

/** What the CLI says about the account, in a few words. */
@Composable
fun authLabel(account: Account): String = when (val state = Accounts.auth[account.id]) {
    is AuthState.SignedIn ->
        if (state.plan == null) {
            stringResource(R.string.acc_signed_in)
        } else {
            stringResource(R.string.acc_signed_in_plan, state.plan.replaceFirstChar { it.uppercase() })
        }
    AuthState.SignedOut -> stringResource(R.string.acc_signed_out)
    AuthState.Checking -> stringResource(R.string.acc_checking)
    else -> if (account.cli.statusCommand == null) stringResource(R.string.acc_in_cli) else stringResource(R.string.acc_unknown)
}

@Composable
fun HomeScreen() {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    val context = LocalContext.current
    val host = LocalHost.current
    val target = remember { ChatTarget() }
    var prompt by rememberSaveable { mutableStateOf("") }
    val untitled = stringResource(R.string.chat_untitled)
    var copying by remember { mutableStateOf(false) }
    LookForConversations()
    var unread by remember { mutableStateOf(0) }
    val shared = Shared.text
    LaunchedEffect(shared) {
        if (shared != null) {
            prompt = if (prompt.isBlank()) shared else prompt.trimEnd() + "\n" + shared
            Shared.text = null
        }
    }
    fun start() {
        val files = Shared.files.toList()
        if (files.isEmpty()) {
            startChat(context, host, target, prompt, untitled)
            prompt = ""
            return
        }
        copying = true
        unread = 0
        Attachments.bringIn(context, files.map { it.uri }, target.project.path) { paths, failed ->
            copying = false
            unread = failed
            // With a file missing the message is not what was meant: it stays here, to be put right.
            if (failed == 0) {
                val named = prompt.ifBlank { files.first().name }
                startChat(context, host, target, Attachments.message(prompt, paths), untitled, named)
                prompt = ""
                Shared.files.clear()
            }
        }
    }

    val date = remember {
        val locale = Locale.getDefault()
        val pattern = if (locale.language == "pt") "EEEE, d 'de' MMMM" else "EEEE, d MMMM"
        SimpleDateFormat(pattern, locale).format(Date()).replaceFirstChar { it.uppercase() }
    }
    val signedIn = Accounts.list.count { Accounts.auth[it.id] is AuthState.SignedIn }
    val needs = Accounts.list.filter {
        // The first steps ask for it already.
        !Settings.guide.value && Settings.enabled(it.cli) && Setup.versions[it.cli] != null &&
            Accounts.auth[it.id] == AuthState.SignedOut && Settings.defaultAccount(it.cli) == it
    }
    val waiting = Attention.items
    val running = Sessions.running
    val open = Sessions.list.mapNotNull { it.recordId }.toSet() + Chats.list.map { it.id }
    val earlier = History.list.filter { it.id !in open }.take(4)
    val projects = Projects.recent.filter { it.lastUsed > 0 }.take(4)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageHeader(
            date,
            when (signedIn) {
                0 -> stringResource(R.string.home_subtitle_none)
                1 -> stringResource(R.string.home_subtitle_one)
                else -> stringResource(R.string.home_subtitle, signedIn)
            },
        ) {
            val now = System.currentTimeMillis()
            val limits = Limits.summarize(limitReadings(), now)
            val level = (limits as? Limits.Summary.Alert)?.level
            val label = stringResource(R.string.limits_title)
            IconBtn(
                Icons.Gauge,
                // What the colour means, for who cannot see it.
                if (level == null) label else label + ". " + limitsLine(limits, now),
                tint = when (level) {
                    Limits.Level.High -> c.error
                    Limits.Level.Warn -> c.warn
                    else -> c.text1
                },
            ) { Nav.push(Route.Limits) }
        }

        CrashNotice(Modifier.padding(start = m.gutter, end = m.gutter, bottom = 14.dp))
        InterruptedNotice(Modifier.padding(start = m.gutter, end = m.gutter, bottom = 14.dp))
        Guide(Modifier.padding(start = m.gutter, end = m.gutter, bottom = 14.dp)) { example ->
            // With the account that is signed in, whichever CLI it is of.
            Accounts.list.firstOrNull { Accounts.auth[it.id] is AuthState.SignedIn && it.cli in ChatTarget.available() }?.let {
                target.cli = it.cli
                target.account = it
            }
            prompt = example
        }
        Column(
            Modifier
                .padding(horizontal = m.gutter)
                .fillMaxWidth()
                .background(c.bg1, SurfaceShape)
                .border(1.dp, c.border, SurfaceShape)
                .padding(12.dp),
        ) {
            TextInput(
                prompt, { prompt = it }, stringResource(R.string.home_prompt),
                Modifier.fillMaxWidth(), singleLine = false, minHeight = 84.dp,
            )
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                AddButton(
                    onFiles = { picked ->
                        unread = 0
                        Shared.files += picked.map { Attached(it, Attachments.name(context, it)) }
                    },
                ) { prompt = if (prompt.isBlank()) it else prompt.trimEnd() + " " + it }
                FileChips(Shared.files.map { it.name }, Modifier.weight(1f)) {
                    unread = 0
                    if (!copying) Shared.files.removeAt(it)
                }
            }
            if (unread > 0) Helper(stringResource(R.string.attach_failed, unread), Modifier.padding(vertical = 6.dp))
            TargetPickers(target, Modifier.fillMaxWidth().padding(top = 4.dp))
            target.account?.let { UsageNotice(it, Modifier.padding(top = 4.dp)) }
            PrimaryButton(
                stringResource(if (copying) R.string.attach_copying else R.string.action_start),
                Modifier.fillMaxWidth().padding(top = 10.dp),
                icon = Icons.Play,
                enabled = target.account != null && !copying,
            ) { start() }
        }
        Helper(stringResource(R.string.home_helper), Modifier.padding(start = m.gutter, end = m.gutter, top = 8.dp))

        Spacer(Modifier.height(m.sectionGap))
        Eyebrow(stringResource(R.string.home_needs), count = needs.size + waiting.size)
        waiting.forEachIndexed { index, (key, item) ->
            ListRow(
                item.title,
                subtitle = stringResource(item.why.text) + " · " + item.detail,
                divider = index < waiting.size - 1 || needs.isNotEmpty(),
                leading = { StatusDot(if (item.why == Attention.Why.Failed) c.error else c.warn) },
                trailing = { Icon(Icons.ChevronRight, null, tint = c.text2, modifier = Modifier.size(16.dp)) },
            ) { Attention.open(context, key) }
        }
        if (needs.isEmpty() && waiting.isEmpty()) {
            EmptyState(stringResource(R.string.home_needs_none))
        } else if (needs.isNotEmpty()) {
            needs.forEachIndexed { index, account ->
                val title = stringResource(R.string.acc_sign_in_title, account.cli.label)
                ListRow(
                    stringResource(R.string.home_needs_sign_in, account.cli.label),
                    subtitle = account.name,
                    divider = index < needs.size - 1,
                    leading = { StatusDot(c.warn) },
                    trailing = { Icon(Icons.ChevronRight, null, tint = c.text2, modifier = Modifier.size(16.dp)) },
                ) { signIn(context, account, title) }
            }
        }

        Spacer(Modifier.height(m.sectionGap))
        val talking = Chats.list.filter { it.busy }
        Eyebrow(stringResource(R.string.home_running), count = running.size + talking.size)
        TalkRows(talking)
        if (running.isEmpty() && talking.isEmpty()) {
            EmptyState(stringResource(R.string.home_running_none))
        } else if (running.isNotEmpty()) {
            running.forEachIndexed { index, session ->
                ListRow(
                    session.title,
                    subtitle = session.detail,
                    meta = lasting(session.startedAt),
                    divider = index < running.size - 1,
                    leading = { StatusDot(c.success) },
                ) { Nav.open(session) }
            }
        }

        UncommittedSection()

        if (earlier.isNotEmpty()) {
            Spacer(Modifier.height(m.sectionGap))
            Eyebrow(stringResource(R.string.home_continue))
            earlier.forEachIndexed { index, record ->
                ListRow(
                    record.title,
                    subtitle = recordDetail(record),
                    meta = ago(record.lastUsed),
                    divider = index < earlier.size - 1,
                ) { openRecord(context, record) }
            }
        }

        if (projects.isNotEmpty()) {
            Spacer(Modifier.height(m.sectionGap))
            Eyebrow(stringResource(R.string.home_projects))
            projects.forEachIndexed { index, project ->
                ListRow(
                    project.name,
                    meta = ago(project.lastUsed),
                    divider = index < projects.size - 1,
                ) { Nav.push(Route.ProjectDetail(project.id)) }
            }
        }
        Spacer(Modifier.height(28.dp))
    }
}

/** Opens a chat from the history in the form it had. */
fun openRecord(ctx: Context, record: ChatRecord) {
    if (record.chat) {
        Chats.resume(ctx, record)?.let { Nav.push(Route.Conversation(it.id)) }
    } else {
        Nav.open(Sessions.resume(ctx, record))
    }
}

/** The open conversations in chat form, as rows. */
@Composable
fun TalkRows(talks: List<Talk>, onPeek: ((String) -> Unit)? = null) {
    val c = LocalArgos.current
    talks.forEachIndexed { index, talk ->
        ListRow(
            talk.title,
            subtitle = talk.detail,
            meta = if (talk.asks.isNotEmpty()) stringResource(R.string.attn_asking) else if (talk.busy) stringResource(R.string.talk_working) else null,
            divider = index < talks.size - 1,
            leading = { StatusDot(if (talk.asks.isNotEmpty()) c.warn else if (talk.busy) c.success else c.text2) },
            onHold = onPeek?.takeIf { History.list.any { it.id == talk.id } }?.let { peek -> RowHold(stringResource(R.string.peek_label)) { peek(talk.id) } },
        ) { Nav.push(Route.Conversation(talk.id)) }
    }
}

/** "Claude Code · argos", for a chat in the history; the folder in place of the project, where it ran in another. */
fun recordDetail(record: ChatRecord): String =
    listOfNotNull(Cli.byId(record.cliId)?.label, record.folder?.let(::shortPath) ?: Projects.byId(record.projectId).name).joinToString(" · ")

/** Opens the CLI's own sign-in in a terminal and asks it again afterwards who is signed in. */
fun signIn(ctx: Context, account: Account, title: String) {
    val app = ctx.applicationContext
    Nav.open(Sessions.openSignIn(ctx, account, title) { Accounts.refresh(app, account) })
}
