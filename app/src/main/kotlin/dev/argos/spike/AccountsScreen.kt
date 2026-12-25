package dev.argos.spike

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The subscriptions. Each is a folder of its own that only its CLI reads and
 * writes; signing in happens in the CLI's own screen, shown in a terminal.
 */
@Composable
fun AccountsScreen() {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    val context = LocalContext.current
    var selected by remember { mutableStateOf<Account?>(null) }
    var removing by remember { mutableStateOf<Account?>(null) }
    var newName by remember { mutableStateOf("") }
    var newCli by remember { mutableStateOf(ChatTarget.firstCli()) }
    var picking by remember { mutableStateOf(false) }
    val clis = Settings.enabledClis.filter { Setup.versions[it] != null }

    TopBar(stringResource(R.string.set_accounts), onBack = { Nav.pop() })
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(
            stringResource(R.string.acc_subtitle),
            color = c.text1,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            modifier = Modifier.padding(horizontal = m.gutter, vertical = 16.dp),
        )
        clis.forEach { cli ->
            val accounts = Accounts.list.filter { it.cli == cli }
            Eyebrow(cli.label, Modifier.padding(top = 10.dp))
            val only = accounts.singleOrNull()
            if (only != null && Accounts.auth[only.id] == AuthState.SignedOut) {
                // Nothing to list yet: an account exists for the user once it is signed in.
                val title = stringResource(R.string.acc_sign_in_title, cli.label)
                ListRow(
                    stringResource(R.string.acc_signed_out),
                    divider = false,
                    trailing = { GhostButton(stringResource(R.string.acc_sign_in)) { signIn(context, only, title) } },
                )
                Spacer(Modifier.height(12.dp))
                return@forEach
            }
            accounts.forEachIndexed { index, account ->
                val state = Accounts.auth[account.id]
                ListRow(
                    account.name,
                    subtitle = listOfNotNull(authLabel(account), usageLine(account)).joinToString(" · "),
                    divider = index < accounts.size - 1,
                    leading = {
                        StatusDot(
                            when (state) {
                                is AuthState.SignedIn -> c.success
                                AuthState.SignedOut -> c.warn
                                else -> c.text2
                            },
                        )
                    },
                    badge = if (accounts.size > 1 && Settings.defaultAccount(cli) == account) {
                        { Chip(stringResource(R.string.acc_default)) }
                    } else {
                        null
                    },
                    trailing = { Icon(Icons.More, null, tint = c.text2, modifier = Modifier.size(18.dp)) },
                ) { selected = account }
            }
            Spacer(Modifier.height(12.dp))
        }

        Column(Modifier.padding(horizontal = m.gutter, vertical = 16.dp)) {
            Field(stringResource(R.string.acc_new)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextInput(newName, { newName = it }, stringResource(R.string.acc_new_hint), Modifier.weight(1f))
                    SelectTrigger(newCli.label, Modifier.height(46.dp), Icons.of(newCli)) { picking = true }
                }
            }
            val title = stringResource(R.string.acc_sign_in_title, newCli.label)
            PrimaryButton(
                stringResource(R.string.acc_add),
                Modifier.fillMaxWidth().padding(top = 14.dp),
                enabled = newName.isNotBlank() && Setup.versions[newCli] != null,
            ) {
                val account = Accounts.add(context, newCli, newName)
                newName = ""
                signIn(context, account, title)
            }
        }
    }

    if (picking) {
        OptionSheet(
            stringResource(R.string.pick_cli),
            clis.map { Option(it.id, it.label, icon = Icons.of(it)) },
            newCli.id,
            onDismiss = { picking = false },
        ) { id ->
            Cli.byId(id)?.let { newCli = it }
            picking = false
        }
    }

    selected?.let { account ->
        val state = Accounts.auth[account.id]
        val title = stringResource(R.string.acc_sign_in_title, account.cli.label)
        val several = Accounts.list.count { it.cli == account.cli } > 1
        Sheet("${account.cli.label} · ${account.name}", onDismiss = { selected = null }) {
            MenuRow(
                stringResource(if (state is AuthState.SignedIn) R.string.acc_sign_in_again else R.string.acc_sign_in),
            ) {
                selected = null
                signIn(context, account, title)
            }
            if (several && Settings.defaultAccount(account.cli) != account) {
                MenuRow(stringResource(R.string.acc_make_default)) {
                    Settings.setDefaultAccount(account)
                    selected = null
                }
            }
            if (state is AuthState.SignedIn && account.cli.logoutCommand != null) {
                MenuRow(stringResource(R.string.acc_sign_out)) {
                    Accounts.signOut(context, account)
                    selected = null
                }
            }
            if (several) {
                MenuRow(stringResource(R.string.action_remove), danger = true) {
                    selected = null
                    removing = account
                }
            }
        }
    }

    removing?.let { account ->
        ConfirmSheet(
            stringResource(R.string.acc_remove_title, account.name),
            stringResource(R.string.acc_remove_body),
            stringResource(R.string.action_remove),
            onDismiss = { removing = null },
        ) {
            Accounts.remove(context, account)
            removing = null
        }
    }
}
