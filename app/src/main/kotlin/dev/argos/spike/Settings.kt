package dev.argos.spike

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf

/** One stored setting that the screens can read as state. */
class Pref<T>(private val key: String, default: T) {
    private val state = mutableStateOf(default)

    var value: T
        get() = state.value
        set(v) {
            state.value = v
            val editor = Settings.store?.edit() ?: return
            when (v) {
                is Boolean -> editor.putBoolean(key, v)
                is Int -> editor.putInt(key, v)
                is String -> editor.putString(key, v)
            }
            editor.apply()
        }

    @Suppress("UNCHECKED_CAST")
    fun load(prefs: SharedPreferences) {
        if (!prefs.contains(key)) return
        val current = state.value
        try {
            state.value = when (current) {
                is Boolean -> prefs.getBoolean(key, current) as T
                is Int -> prefs.getInt(key, current) as T
                is String -> (prefs.getString(key, current) ?: current) as T
                else -> current
            }
        } catch (_: ClassCastException) {
            // A value of another type from an older build: keep the default.
        }
    }
}

/** What the Settings screen changes. Read anywhere; stored on the phone only. */
object Settings {
    internal var store: SharedPreferences? = null

    /** "system", "light" or "dark". */
    val themeMode = Pref("themeMode", "system")
    val palette = Pref("palette", "warm-rust")
    val compact = Pref("compact", false)
    val terminalTextSize = Pref("terminalTextSize", 11)

    /** The keyboard under a terminal: its suggestions (true) or its row of numbers (false). */
    val terminalSuggestions = Pref("terminalSuggestions", false)

    /** The height of the keyboard as last seen under a terminal, in pixels; 0 before the first. */
    val terminalKeyboardRoom = Pref("terminalKeyboardRoom", 0)

    /** The id of a TerminalTheme. */
    val terminalTheme = Pref("terminalTheme", "argos")

    /** "home", "chat" or "last". */
    val openOn = Pref("openOn", "home")
    val lastTab = Pref("lastTab", "home")

    /** Ids of the CLIs switched off in Settings, separated by commas. */
    val disabledClis = Pref("disabledClis", "")

    /** "cli=accountId" pairs separated by commas: the account a new chat proposes. */
    val defaultAccounts = Pref("defaultAccounts", "")

    /** True: Claude Code chats open as a conversation. False: in its terminal, like the others. */
    val chatForm = Pref("chatForm", true)

    /** Codex in a conversation too. Off to begin with: there it cannot ask before it does something. */
    val codexTalk = Pref("codexTalk", false)

    /** The model and the effort chosen last in a conversation, with which the next one starts; "" leaves it to the CLI. */
    val talkModel = Pref("talkModel", "")
    val talkEffort = Pref("talkEffort", "")

    /** Minutes of quiet after which open sessions no longer keep the processor awake; 0 is never. */
    val idleSleep = Pref("idleSleep", 0)

    /** The app asks for the phone's lock when it is opened. */
    val appLock = Pref("appLock", false)

    /** Updates and CLIs are not downloaded over a network paid by the megabyte. */
    val wifiOnly = Pref("wifiOnly", true)

    /** The first steps are on Home: from the first installation until the first chat. */
    val guide = Pref("guide", false)
    val devMode = Pref("devMode", false)
    val alphaShell = Pref("alphaShell", false)
    val alphaDiagnostics = Pref("alphaDiagnostics", false)

    private val all: List<Pref<*>> = listOf(
        themeMode, palette, compact, terminalTextSize, terminalSuggestions, terminalKeyboardRoom, terminalTheme, openOn, lastTab, disabledClis, defaultAccounts, chatForm, codexTalk, talkModel, talkEffort, idleSleep, appLock, wifiOnly,
        guide, devMode, alphaShell, alphaDiagnostics,
    )

    fun load(ctx: Context) {
        val prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
        all.forEach { it.load(prefs) }
        store = prefs
    }

    fun enabled(cli: Cli): Boolean = cli.id !in disabledClis.value.split(',')

    /** Switches a CLI on or off; the last one on stays on. */
    fun setEnabled(cli: Cli, on: Boolean) {
        val off = disabledClis.value.split(',').filter { it.isNotEmpty() }.toMutableSet()
        if (on) off.remove(cli.id) else off.add(cli.id)
        if (off.size >= Cli.entries.size) return
        disabledClis.value = off.joinToString(",")
    }

    val enabledClis: List<Cli> get() = Cli.entries.filter(::enabled)

    fun defaultAccount(cli: Cli): Account? {
        val accounts = Accounts.list.filter { it.cli == cli }
        val wanted = defaultAccounts.value.split(',')
            .firstOrNull { it.startsWith("${cli.id}=") }?.substringAfter('=')
        return accounts.firstOrNull { it.id == wanted } ?: accounts.firstOrNull()
    }

    fun setDefaultAccount(account: Account) {
        val others = defaultAccounts.value.split(',')
            .filter { it.isNotEmpty() && !it.startsWith("${account.cli.id}=") }
        defaultAccounts.value = (others + "${account.cli.id}=${account.id}").joinToString(",")
    }

    val alphaOn: Int get() = listOf(alphaShell, alphaDiagnostics).count { it.value }
    const val ALPHA_TOTAL = 2
}
