package dev.argos.spike

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

/** The app: Conversations, Accounts and System, and a session on top of them. */
class AppActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Follows the system's light or dark setting, like the theme does.
        val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        } catch (_: Exception) {
            ""
        }
        setContent {
            ArgosTheme {
                ArgosApp(
                    appVersion = version,
                    onOpenUrl = ::openUrl,
                    onOpenDiagnostics = { startActivity(Intent(this, MainActivity::class.java)) },
                    onSessionStarted = ::askForNotifications,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        SpikeApp.takeFailure(this)?.let { Setup.failure = it }
        Setup.refresh(this)
        if (Setup.ready) Accounts.refreshAll(this)
        Updater.check(this, manual = false)
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            // No app for this link.
        }
    }

    /** The notification of the foreground service needs this from Android 13 on. */
    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }
}
