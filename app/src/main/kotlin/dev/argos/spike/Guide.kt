package dev.argos.spike

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** What stopped the installation, for the two reasons a person can do something about; null for any other. */
fun whyStopped(output: String): Int? {
    fun says(vararg signs: String) = signs.any { output.contains(it, ignoreCase = true) }
    return when {
        says("ENOSPC", "no space left") -> R.string.onb_why_space
        says(
            "UnknownHostException", "Unable to resolve host", "SocketTimeout", "ConnectException", "SSLException", "Connection reset",
            "EAI_AGAIN", "ENOTFOUND", "ECONNRESET", "ETIMEDOUT", "fetch failed", "temporary error", "network error", "Network unreachable",
        ) -> R.string.onb_why_network
        else -> null
    }
}

/**
 * The first steps, at the top of Home after the first installation: an account, then
 * something to ask. It goes away with the first chat of a signed-in account ([startChat]) or with Skip.
 */
@Composable
fun Guide(modifier: Modifier = Modifier, onTry: (String) -> Unit) {
    if (!Settings.guide.value) return
    val c = LocalArgos.current
    val context = LocalContext.current
    val signedIn = Accounts.list.any { Accounts.auth[it.id] is AuthState.SignedIn }

    // Antigravity signs in on its own screen, which stays open: asked again on the way back from it.
    val atHome = Nav.stack.isEmpty()
    LaunchedEffect(atHome) {
        if (atHome) Accounts.list.filter { Accounts.auth[it.id] == AuthState.SignedOut }.forEach { Accounts.refresh(context, it) }
    }

    Column(
        modifier.fillMaxWidth().background(c.bg1, SurfaceShape).border(1.dp, c.border, SurfaceShape).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.guide_title), color = c.text0, fontSize = 17.sp, fontWeight = Bold,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            GhostButton(stringResource(R.string.guide_skip)) { Settings.guide.value = false }
        }
        Step(stringResource(R.string.guide_installed), done = true)
        Step(stringResource(R.string.guide_sign_in), done = signedIn) {
            if (!signedIn) {
                Helper(stringResource(R.string.guide_sign_in_body), Modifier.padding(top = 3.dp))
                Cli.entries.forEach { CliRow(it) }
            }
        }
        Step(stringResource(R.string.guide_ask), done = false) {
            if (signedIn) {
                Helper(stringResource(R.string.guide_ask_body), Modifier.padding(top = 3.dp))
                listOf(R.string.guide_try_what, R.string.guide_try_page, R.string.guide_try_list).forEach { id ->
                    val text = stringResource(id)
                    GhostButton(text, Modifier.fillMaxWidth().padding(top = 8.dp)) { onTry(text) }
                }
            }
        }
    }
}

@Composable
private fun Step(title: String, done: Boolean, content: @Composable () -> Unit = {}) {
    val c = LocalArgos.current
    Row {
        Box(Modifier.width(28.dp).heightIn(min = 20.dp), contentAlignment = Alignment.CenterStart) {
            if (done) {
                Icon(Icons.Check, stringResource(R.string.guide_done), tint = c.success, modifier = Modifier.size(18.dp))
            } else {
                Box(Modifier.padding(start = 4.dp).size(10.dp).border(1.5.dp, c.accent, CircleShape))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = if (done) c.text2 else c.text0, fontSize = 15.sp, lineHeight = 20.sp)
            content()
        }
    }
}

/** One of the CLIs: what it is signed in with, and the button to install it or to sign in. */
@Composable
private fun CliRow(cli: Cli) {
    val c = LocalArgos.current
    val context = LocalContext.current
    val account = Settings.defaultAccount(cli)
    val installed = Setup.versions[cli] != null
    val step = Setup.cliSteps[cli]
    val checking = installed && account != null && Accounts.auth[account.id] == AuthState.Checking
    val plan = stringResource(
        when (cli) {
            Cli.CLAUDE -> R.string.guide_plan_claude
            Cli.CODEX -> R.string.guide_plan_codex
            Cli.GEMINI -> R.string.guide_plan_antigravity
        },
    )
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(cli.label, color = c.text0, fontSize = 14.sp)
            Helper(
                when {
                    step == StepState.Running -> Setup.lastLine.ifBlank { stringResource(R.string.set_cli_installing) }.take(60)
                    step == StepState.Failed -> stringResource(Setup.failure?.let(::whyStopped) ?: R.string.set_cli_failed)
                    checking -> stringResource(R.string.acc_checking)
                    installed -> plan
                    else -> plan + " · " + stringResource(R.string.guide_size, cli.installedMb)
                },
            )
        }
        if (installed && account != null) {
            val title = stringResource(R.string.acc_sign_in_title, cli.label)
            GhostButton(stringResource(R.string.acc_sign_in), enabled = !checking) { signIn(context, account, title) }
        } else {
            GhostButton(stringResource(R.string.action_install), enabled = !Setup.running) {
                if (Metered.allows(context)) Setup.installCli(context, cli)
            }
        }
    }
}
