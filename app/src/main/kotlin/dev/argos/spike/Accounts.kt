package dev.argos.spike

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.util.UUID

/** One sign-in of one CLI. All it owns is a config folder inside the guest. */
data class Account(val id: String, val name: String) {
    val configDir: String
        get() = if (id == Accounts.DEFAULT_ID) Accounts.DEFAULT_CONFIG_DIR else "/root/.argos/accounts/$id"
}

sealed interface AuthState {
    data object Unknown : AuthState
    data object Checking : AuthState
    data object SignedOut : AuthState
    data class SignedIn(val plan: String?) : AuthState
}

/**
 * The accounts and what the CLI says about each. Argos never opens the files in
 * an account's folder: it asks the CLI (`claude auth status`) and keeps two
 * fields of the answer, signed in or not and the plan's name.
 */
object Accounts {
    const val DEFAULT_ID = "default"

    /** The folder the spikes used, kept so that an existing sign-in survives. */
    const val DEFAULT_CONFIG_DIR = "/root/.claude-spike"

    val list = mutableStateListOf<Account>()
    val auth = mutableStateMapOf<String, AuthState>()
    var activeId by mutableStateOf(DEFAULT_ID)
        private set

    val active: Account get() = list.firstOrNull { it.id == activeId } ?: list.first()

    fun load(ctx: Context, defaultName: String) {
        if (list.isNotEmpty()) return
        val prefs = prefs(ctx)
        prefs.getString("accounts", null)?.lines()?.forEach { line ->
            val parts = line.split('\t', limit = 2)
            if (parts.size == 2 && parts[0].isNotEmpty()) list += Account(parts[0], parts[1])
        }
        if (list.isEmpty()) list += Account(DEFAULT_ID, defaultName)
        activeId = prefs.getString("active", null)?.takeIf { id -> list.any { it.id == id } } ?: list.first().id
    }

    fun add(ctx: Context, name: String): Account {
        val account = Account(UUID.randomUUID().toString(), name.replace('\t', ' ').replace('\n', ' ').trim())
        list += account
        auth[account.id] = AuthState.SignedOut
        save(ctx)
        return account
    }

    fun setActive(ctx: Context, account: Account) {
        activeId = account.id
        save(ctx)
    }

    /** Forgets the account and deletes its folder from the guest. */
    fun remove(ctx: Context, account: Account) {
        if (list.size <= 1) return
        list.remove(account)
        auth.remove(account.id)
        if (activeId == account.id) activeId = list.first().id
        save(ctx)
        val app = ctx.applicationContext
        Background.io.execute { Guest(app).run("rm -rf '${account.configDir}'") }
    }

    fun refreshAll(ctx: Context) {
        list.toList().forEach { refresh(ctx, it) }
    }

    fun refresh(ctx: Context, account: Account) {
        val app = ctx.applicationContext
        if (Guest(app).claudeVersion() == null) return
        auth[account.id] = AuthState.Checking
        Background.io.execute {
            val state = status(Guest(app), account)
            Background.main { if (list.contains(account)) auth[account.id] = state }
        }
    }

    fun signOut(ctx: Context, account: Account) {
        val app = ctx.applicationContext
        auth[account.id] = AuthState.Checking
        Background.io.execute {
            val guest = Guest(app)
            guest.run("claude auth logout", Guest.claudeEnv(account.configDir), timeoutSec = 60)
            val state = status(guest, account)
            Background.main { if (list.contains(account)) auth[account.id] = state }
        }
    }

    private fun status(guest: Guest, account: Account): AuthState {
        val output = guest.run("claude auth status", Guest.claudeEnv(account.configDir), timeoutSec = 60).output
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
            .putString("accounts", list.joinToString("\n") { "${it.id}\t${it.name}" })
            .putString("active", activeId)
            .apply()
    }
}
