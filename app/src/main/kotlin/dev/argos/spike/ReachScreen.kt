package dev.argos.spike

import androidx.compose.foundation.layout.Arrangement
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

/** What Claude Code reaches from a project: its MCP servers, and what it may do without asking. */
@Composable
fun ReachScreen(project: Project) {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    val context = LocalContext.current
    val accounts = Accounts.list.filter { it.cli == Cli.CLAUDE }
    var account by remember { mutableStateOf(Settings.defaultAccount(Cli.CLAUDE) ?: accounts.firstOrNull()) }
    var servers by remember { mutableStateOf<List<Mcp.Entry>?>(null) }
    var looking by remember { mutableStateOf(true) }
    var asked by remember { mutableStateOf(0) }
    var rules by remember { mutableStateOf(Rules.list(context, project)) }
    var adding by remember { mutableStateOf(false) }
    var ruling by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<Mcp.Entry?>(null) }
    var rule by remember { mutableStateOf<Rules.Rule?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(asked, account) {
        val now = account ?: return@LaunchedEffect
        looking = true
        val number = asked
        Background.net.execute {
            val found = Mcp.list(context.applicationContext, now, project)
            Background.main {
                // Another account picked, or asked for again, meanwhile: that answer is the one waited for.
                if (now == account && number == asked) {
                    servers = found
                    looking = false
                }
            }
        }
    }
    fun change(what: () -> String?) {
        problem = null
        looking = true
        Background.net.execute {
            val said = what()
            Background.main {
                problem = said
                asked++
            }
        }
    }

    TopBar(stringResource(R.string.reach_title), onBack = { Nav.pop() }, chip = project.name) {
        IconBtn(Icons.Refresh, stringResource(R.string.action_refresh)) {
            asked++
            rules = Rules.list(context, project)
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (accounts.size > 1) {
            TagRow(accounts.map { it.name }, { it == account?.name }, Modifier.padding(start = m.gutter, end = m.gutter, top = 14.dp)) { name ->
                account = accounts.first { it.name == name }
                servers = null
            }
        }
        Eyebrow(stringResource(R.string.mcp_title), Modifier.padding(top = 18.dp))
        val shown = servers
        when {
            shown == null -> EmptyState(stringResource(if (looking) R.string.mcp_looking else R.string.mcp_failed))
            shown.isEmpty() -> EmptyState(stringResource(R.string.mcp_none))
            else -> shown.forEachIndexed { index, entry ->
                ListRow(
                    entry.name,
                    subtitle = entry.target,
                    subtitleMono = true,
                    divider = index < shown.size - 1,
                    leading = {
                        StatusDot(
                            when (entry.state) {
                                Mcp.State.Connected -> c.success
                                Mcp.State.Failed -> c.error
                                Mcp.State.SignIn, Mcp.State.Approval -> c.warn
                                Mcp.State.Other -> c.text2
                            },
                        )
                    },
                ) { picked = entry }
            }
        }
        problem?.let { Helper(it, Modifier.padding(horizontal = m.gutter, vertical = 8.dp)) }
        if (looking && shown != null) Helper(stringResource(R.string.mcp_looking), Modifier.padding(horizontal = m.gutter, vertical = 8.dp))
        GhostButton(stringResource(R.string.mcp_add), Modifier.padding(horizontal = m.gutter, vertical = 10.dp), icon = Icons.Plus, enabled = account != null) { adding = true }

        Eyebrow(stringResource(R.string.rules_title), Modifier.padding(top = 22.dp))
        val all = rules
        if (all == null) {
            EmptyState(stringResource(R.string.rules_unreadable))
        } else {
            if (all.isEmpty()) EmptyState(stringResource(R.string.rules_none))
            all.forEachIndexed { index, one ->
                ListRow(
                    one.text,
                    subtitle = stringResource(kindName(one.kind)) + if (one.shared) " · " + stringResource(R.string.rules_shared) else "",
                    divider = index < all.size - 1,
                ) { rule = one }
            }
            GhostButton(stringResource(R.string.rules_add), Modifier.padding(horizontal = m.gutter, vertical = 10.dp), icon = Icons.Plus) { ruling = true }
        }
        Helper(stringResource(R.string.rules_helper), Modifier.padding(horizontal = m.gutter, vertical = 10.dp))
        Spacer(Modifier.height(28.dp))
    }

    val now = account
    if (adding && now != null) {
        AddServerSheet(onDismiss = { adding = false }) { name, target, header, scope ->
            adding = false
            change { Mcp.add(context.applicationContext, now, project, name, target, header, scope) }
        }
    }
    picked?.let { entry ->
        val title = stringResource(R.string.mcp_sign_in)
        Sheet(entry.name, onDismiss = { picked = null }) {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Helper(entry.target)
                Helper(if (entry.state == Mcp.State.Approval) stringResource(R.string.mcp_approval) else entry.said)
                if (entry.state == Mcp.State.SignIn && now != null) {
                    PrimaryButton(title, Modifier.fillMaxWidth()) {
                        picked = null
                        Nav.open(Sessions.openMcpSignIn(context, now, project, entry.name, title) { asked++ })
                    }
                }
                // Those of the repository's own file go by changing that file.
                if (entry.state != Mcp.State.Approval && now != null) {
                    GhostButton(stringResource(R.string.action_remove), Modifier.fillMaxWidth(), danger = true) {
                        picked = null
                        change { Mcp.remove(context.applicationContext, now, project, entry.name) }
                    }
                }
            }
        }
    }
    if (ruling) {
        AddRuleSheet(onDismiss = { ruling = false }) { added ->
            ruling = false
            if (!Rules.set(context, project, added, there = true)) problem = context.getString(R.string.rules_not_saved)
            rules = Rules.list(context, project)
        }
    }
    rule?.let { one ->
        ConfirmSheet(
            one.text,
            stringResource(if (one.shared) R.string.rules_remove_shared else R.string.rules_remove_mine),
            stringResource(R.string.action_remove),
            onDismiss = { rule = null },
        ) {
            rule = null
            if (!Rules.set(context, project, one, there = false)) problem = context.getString(R.string.rules_not_saved)
            rules = Rules.list(context, project)
        }
    }
}

private fun kindName(kind: Rules.Kind) = when (kind) {
    Rules.Kind.Allow -> R.string.rules_allow
    Rules.Kind.Ask -> R.string.rules_ask
    Rules.Kind.Deny -> R.string.rules_deny
}

@Composable
private fun AddServerSheet(onDismiss: () -> Unit, onAdd: (String, String, String, Mcp.Scope) -> Unit) {
    var name by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("") }
    var header by remember { mutableStateOf("") }
    var scope by remember { mutableStateOf(0) }
    KeepPrivate()
    Sheet(stringResource(R.string.mcp_add), onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Field(stringResource(R.string.mcp_name)) { TextInput(name, { name = it }, "github", Modifier.fillMaxWidth(), mono = true) }
            Field(stringResource(R.string.mcp_target), helper = stringResource(R.string.mcp_target_helper)) {
                TextInput(target, { target = it }, "https://", Modifier.fillMaxWidth(), mono = true)
            }
            if (Mcp.isAddress(target.trim())) {
                Field(stringResource(R.string.mcp_header), helper = stringResource(R.string.mcp_header_helper)) {
                    TextInput(header, { header = it }, "Authorization: Bearer …", Modifier.fillMaxWidth(), mono = true)
                }
            }
            Segmented(listOf(stringResource(R.string.mcp_everywhere), stringResource(R.string.mcp_here)), scope) { scope = it }
            PrimaryButton(
                stringResource(R.string.mcp_add_do), Modifier.fillMaxWidth(),
                enabled = Mcp.NAME.matches(name.trim()) && Mcp.words(target).isNotEmpty() && target.trim() !in setOf("https://", "http://"),
            ) { onAdd(name.trim(), target.trim(), if (Mcp.isAddress(target.trim())) header.trim() else "", Mcp.Scope.entries[scope]) }
        }
    }
}

@Composable
private fun AddRuleSheet(onDismiss: () -> Unit, onAdd: (Rules.Rule) -> Unit) {
    var text by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(0) }
    Sheet(stringResource(R.string.rules_add), onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Segmented(Rules.Kind.entries.map { stringResource(kindName(it)) }, kind) { kind = it }
            Field(stringResource(R.string.rules_rule), helper = stringResource(R.string.rules_rule_helper)) {
                TextInput(text, { text = it }, "Bash(npm test *)", Modifier.fillMaxWidth(), mono = true)
            }
            PrimaryButton(stringResource(R.string.action_save), Modifier.fillMaxWidth(), enabled = Rules.good(text)) {
                onAdd(Rules.Rule(Rules.Kind.entries[kind], text.trim(), shared = false))
            }
        }
    }
}
