package dev.argos.spike

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONObject
import java.util.UUID

/** One sign-in of one CLI. All it owns is a folder inside the guest. */
data class Account(val id: String, val cli: Cli, val name: String) {
    /** Claude Code: its config folder. The others: the home folder they run with. */
    val dir: String
        get() = when {
            id == Accounts.DEFAULT_ID -> Accounts.DEFAULT_CONFIG_DIR
            id != Accounts.HAND_ID -> "/root/.argos/accounts/$id"
            cli == Cli.CLAUDE -> "/root/.claude"
            else -> "/root"
        }

    /** What the CLI needs to find itself and to keep this account apart from the others. */
    val env: Map<String, String>
        get() = when (cli) {
            // By hand it was not told of a folder, and keeps a file of its own beside the one it takes.
            Cli.CLAUDE -> if (id == Accounts.HAND_ID) Guest.claudeEnv(dir) - "CLAUDE_CONFIG_DIR" else Guest.claudeEnv(dir)
            // A home folder per account separates the accounts whatever name the
            // CLI gives its own settings folder.
            else -> mapOf(
                "PATH" to cli.path,
                "HOME" to dir,
                "SHELL" to "/bin/bash",
                // There is no browser inside the guest: print the link instead.
                "NO_BROWSER" to "true",
            )
        }
}

sealed interface AuthState {
    data object Unknown : AuthState
    data object Checking : AuthState
    data object SignedOut : AuthState
    data class SignedIn(val plan: String?) : AuthState
}

/**
 * The accounts and what each CLI says about its own. Argos never opens the sign-in
 * in an account's folder: it asks the CLI (for example `claude auth status`) and
 * keeps, at most, signed in or not and the plan's name. What it reads there are the
 * conversations, to list them and to search them: see [Transcripts]. The conversations brought
 * from the desktop are the one thing it writes there: see [DesktopChats].
 */
object Accounts {
    const val DEFAULT_ID = "default"

    /** The folder the spikes used, kept so that an existing sign-in survives. */
    const val DEFAULT_CONFIG_DIR = "/root/.claude-spike"

    /** What a CLI started by hand in a shell of the phone uses. It is in no list of accounts. */
    const val HAND_ID = "hand"

    fun byHand(cli: Cli) = Account(HAND_ID, cli, "shell")

    /** The account a chat of the history ran with, or the one to go on with when it is gone. */
    fun of(record: ChatRecord, cli: Cli): Account? =
        if (record.accountId == HAND_ID) byHand(cli) else list.firstOrNull { it.id == record.accountId } ?: Settings.defaultAccount(cli)

    val list = mutableStateListOf<Account>()
    val auth = mutableStateMapOf<String, AuthState>()

    fun load(ctx: Context, defaultName: String) {
        if (list.isNotEmpty()) return
        prefs(ctx).getString("accounts", null)?.lines()?.forEach { line ->
            val parts = line.split('\t', limit = 3)
            val cli = parts.getOrNull(1)?.let(Cli::byId)
            when {
                // The first builds stored "id, name" and only knew Claude Code.
                parts.size == 2 && parts[0].isNotEmpty() -> list += Account(parts[0], Cli.CLAUDE, parts[1])
                parts.size == 3 && cli != null -> list += Account(parts[0], cli, parts[2])
            }
        }
        var added = false
        for (cli in Cli.entries) {
            if (list.none { it.cli == cli }) {
                val id = if (cli == Cli.CLAUDE) DEFAULT_ID else "default-${cli.id}"
                list += Account(id, cli, defaultName)
                added = true
            }
        }
        if (added) save(ctx)
    }

    fun add(ctx: Context, cli: Cli, name: String): Account {
        val clean = name.replace('\t', ' ').replace('\n', ' ').trim()
        val account = Account(UUID.randomUUID().toString(), cli, clean)
        list += account
        save(ctx)
        refresh(ctx, account)
        return account
    }

    /** Forgets the account and deletes its folder from the guest. */
    fun remove(ctx: Context, account: Account) {
        if (list.count { it.cli == account.cli } <= 1) return
        list.remove(account)
        auth.remove(account.id)
        Usage.forget(ctx, account)
        Artifacts.forget(ctx, account)
        save(ctx)
        val app = ctx.applicationContext
        Background.io.execute { Guest(app).run("rm -rf '${account.dir}'") }
    }

    fun refreshAll(ctx: Context) {
        list.toList().forEach { refresh(ctx, it) }
    }

    fun refresh(ctx: Context, account: Account) {
        val app = ctx.applicationContext
        val command = account.cli.statusCommand ?: return
        if (Guest(app).cliVersion(account.cli) == null) return
        auth[account.id] = AuthState.Checking
        Background.io.execute {
            val state = status(Guest(app), account, command) { Usage.heard(app, account, it) }
            Background.main {
                if (list.contains(account)) auth[account.id] = state
                Usage.refresh(app)
            }
        }
    }

    fun signOut(ctx: Context, account: Account) {
        val app = ctx.applicationContext
        val logout = account.cli.logoutCommand ?: return
        val command = account.cli.statusCommand ?: return
        auth[account.id] = AuthState.Checking
        Usage.forget(ctx, account)
        Artifacts.forget(ctx, account)
        Background.io.execute {
            val guest = Guest(app)
            guest.run("mkdir -p '${account.dir}' && $logout", account.env, timeoutSec = 60)
            val state = status(guest, account, command)
            Background.main { if (list.contains(account)) auth[account.id] = state }
        }
    }

    private fun status(guest: Guest, account: Account, command: String, heard: ((String) -> Unit)? = null): AuthState {
        val result = guest.run("mkdir -p '${account.dir}' && $command", account.env, timeoutSec = 60)
        if (account.cli == Cli.GEMINI) {
            // `agy usage --json` answers {"status": "SUCCESS", ...} only when signed in.
            val text = result.output
            heard?.invoke(text)
            val at = text.indexOf('{')
            val ok = at >= 0 && try {
                JSONObject(text.substring(at)).optString("status") == "SUCCESS"
            } catch (_: Exception) {
                false
            }
            return if (ok) AuthState.SignedIn(null) else AuthState.SignedOut
        }
        if (account.cli != Cli.CLAUDE) {
            // Codex answers with its exit code.
            return if (result.code == 0) AuthState.SignedIn(null) else AuthState.SignedOut
        }
        val output = result.output
        val start = output.indexOf('{')
        val end = output.lastIndexOf('}')
        if (start < 0 || end < start) return AuthState.SignedOut
        return try {
            val json = JSONObject(output.substring(start, end + 1))
            if (json.optBoolean("loggedIn")) {
                AuthState.SignedIn(json.optString("subscriptionType").takeIf { it.isNotEmpty() && it != "null" })
            } else {
                AuthState.SignedOut
            }
        } catch (_: Exception) {
            AuthState.SignedOut
        }
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("accounts", Context.MODE_PRIVATE)

    private fun save(ctx: Context) {
        prefs(ctx).edit()
            .putString("accounts", list.joinToString("\n") { "${it.id}\t${it.cli.id}\t${it.name}" })
            .apply()
    }
}
