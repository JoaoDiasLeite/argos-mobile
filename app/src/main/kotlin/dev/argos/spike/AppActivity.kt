package dev.argos.spike

import android.Manifest
import android.app.LocaleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.LocaleList
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember

/** The app: one activity, the tabs and whatever is open on top of them. */
class AppActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        } catch (_: Exception) {
            ""
        }
        val host = Host(
            version = version,
            openUrl = ::openUrl,
            openBattery = ::openBattery,
            openDiagnostics = { startActivity(Intent(this, MainActivity::class.java)) },
            askForNotifications = ::askForNotifications,
            notificationsAllowed = ::notificationsAllowed,
            withNetwork = ::withNetwork,
            copy = ::copy,
            language = ::language,
            setLanguage = ::setLanguage,
            importProfile = ::importProfile,
            makeBackup = ::makeBackup,
            pickBackup = ::pickBackup,
            pickBackupFolder = ::pickBackupFolder,
            unlock = { Lock.open(this, getString(R.string.lock_open)) },
            setLock = ::setLock,
        )
        // Before the first screen is drawn, so that none shows behind the lock.
        Lock.arrive(this)
        if (savedInstanceState == null) follow(intent)
        setContent {
            ArgosTheme {
                // The bars follow the app's own mode, which may differ from the phone's.
                val dark = LocalArgos.current.dark
                LaunchedEffect(dark) {
                    val style = if (dark) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    }
                    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                }
                CompositionLocalProvider(LocalHost provides remember { host }) {
                    ArgosApp()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        follow(intent)
    }

    /** Goes where a tapped notification points, or takes what another app shared. Started again from the recent apps, the same intent means nothing. */
    private fun follow(intent: Intent?) {
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        Attention.keyIn(intent)?.let { Attention.open(this, it) }
        Shortcuts.follow(intent)
        if (intent.data?.authority == "task") {
            Nav.start()
            Nav.go(Nav.PLANNER)
        }
        if (Shared.take(this, intent)) {
            // The first tab is picked once, on the first start: before going to another.
            Nav.start()
            Nav.go(Nav.HOME)
        }
    }

    override fun onPause() {
        Attention.front = false
        Lock.leave()
        Shortcuts.update(this)
        HomeWidget.update(this)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        Lock.arrive(this)
        Attention.front = true
        SpikeApp.takeFailure(this)?.let {
            // A crash is told on Home; what else failed, where the installations are.
            if (it.startsWith(SpikeApp.CRASH) && Setup.claudeVersion != null) Report.crashed = true else Setup.failure = it
        }
        Setup.refresh(this)
        if (Setup.ready) Accounts.refreshAll(this)
        Updater.check(this, manual = false)
    }

    private fun setLock(on: Boolean) {
        if (on && !Lock.possible(this)) {
            Toast.makeText(this, R.string.lock_none, Toast.LENGTH_LONG).show()
            return
        }
        Lock.ask(this, getString(R.string.lock_setting)) {
            if (it) {
                Settings.appLock.value = on
                Lock.cover(this)
            }
        }
    }

    private fun openBattery() {
        // The app's own page has its battery switch on most phones; the list is where that page is refused.
        for (intent in listOf(
            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
            Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        )) {
            try {
                startActivity(intent)
                return
            } catch (_: Exception) {
            }
        }
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            // No app for this link.
        }
    }

    private fun notificationsAllowed(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** The notification of the foreground service needs this from Android 13 on. */
    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && !notificationsAllowed()) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    /** What waits for the answer about the local network. It runs with either answer: the connection then says how it went. */
    private var afterNetwork: (() -> Unit)? = null

    private fun withNetwork(host: String, then: () -> Unit) {
        if (LocalNet.allowed(this) || !(LocalNet.isLocal(host) || host in Servers.localHosts)) return then()
        afterNetwork = then
        requestPermissions(arrayOf(LocalNet.PERMISSION), ASK_NETWORK)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != ASK_NETWORK) return
        LocalNet.answers++
        afterNetwork?.invoke()
        afterNetwork = null
    }

    private fun importProfile() {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(pick, PICK_PROFILE)
        } catch (_: Exception) {
            ProfileImport.problem = ProfileImport.Problem.Unreadable
        }
    }

    private fun makeBackup() {
        val where = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/gzip").putExtra(Intent.EXTRA_TITLE, Backup.fileName())
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(where, SAVE_BACKUP)
        } catch (_: Exception) {
            Backup.end = Backup.End.NotMade
        }
    }

    private fun pickBackupFolder() {
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK_BACKUP_FOLDER)
        } catch (_: Exception) {
            Toast.makeText(this, R.string.auto_no_folder, Toast.LENGTH_LONG).show()
        }
    }

    private fun pickBackup() {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(pick, PICK_BACKUP)
        } catch (_: Exception) {
            Backup.end = Backup.End.NoBackup
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode == PICK_PROFILE && resultCode == RESULT_OK && uri != null) {
            ProfileImport.read { contentResolver.openInputStream(uri) }
        }
        if (requestCode == SAVE_BACKUP && resultCode == RESULT_OK && uri != null) Backup.make(this, uri)
        if (requestCode == PICK_BACKUP_FOLDER && resultCode == RESULT_OK && uri != null && !AutoBackup.choose(this, uri)) {
            Toast.makeText(this, R.string.auto_no_folder, Toast.LENGTH_LONG).show()
        }
        if (requestCode == PICK_BACKUP && resultCode == RESULT_OK && uri != null) Backup.look(this, uri)
    }

    private fun copy(text: String) {
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Argos", text))
    }

    /** Android sets a language per app from version 13 on. */
    private fun language(): String? {
        if (Build.VERSION.SDK_INT < 33) return null
        return getSystemService(LocaleManager::class.java)?.applicationLocales?.toLanguageTags()
    }

    private fun setLanguage(tag: String) {
        if (Build.VERSION.SDK_INT < 33) return
        getSystemService(LocaleManager::class.java)?.applicationLocales =
            if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
    }

    private companion object {
        const val ASK_NETWORK = 2
        const val PICK_PROFILE = 41
        const val SAVE_BACKUP = 42
        const val PICK_BACKUP = 43
        const val PICK_BACKUP_FOLDER = 44
    }
}
