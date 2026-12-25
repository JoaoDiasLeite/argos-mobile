package dev.argos.spike

import android.app.Activity
import android.app.KeyguardManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The app behind the phone's own lock: a finger, a face or the phone's code.
 * It closes the screens and nothing else: what runs goes on running. It is
 * not what protects the saved passwords; those are sealed on their own.
 */
object Lock {
    var closed by mutableStateOf(false)
        private set

    /** How long the app may be out of sight before it asks again. */
    private const val AWAY_MS = 60_000L

    private var leftAt: Long? = null
    private var begun = false
    private var asking: CancellationSignal? = null

    /** Whether the phone has a lock at all. Without one there is nothing to ask for. */
    fun possible(activity: Activity): Boolean =
        activity.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    /** The app comes to the front. */
    fun arrive(activity: Activity) {
        val left = leftAt
        val due = !begun || (left != null && SystemClock.elapsedRealtime() - left > AWAY_MS)
        begun = true
        leftAt = null
        // A phone whose lock was taken off since cannot open the app any other way.
        if (Settings.appLock.value && due && possible(activity)) closed = true
        if (!possible(activity)) closed = false
        cover(activity)
    }

    fun leave() {
        leftAt = SystemClock.elapsedRealtime()
    }

    /** With the lock on, the recent apps show no picture of what was on screen. */
    fun cover(activity: Activity) {
        if (Build.VERSION.SDK_INT >= 33) activity.setRecentsScreenshotEnabled(!Settings.appLock.value)
    }

    /** Asks for the phone's lock, and answers with whether it was opened. */
    fun ask(activity: Activity, title: String, done: (Boolean) -> Unit) {
        if (asking != null) return
        val cancel = CancellationSignal()
        asking = cancel
        fun end(ok: Boolean) {
            asking = null
            done(ok)
        }
        val builder = BiometricPrompt.Builder(activity).setTitle(title)
        if (Build.VERSION.SDK_INT >= 30) {
            builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        } else {
            @Suppress("DEPRECATION")
            builder.setDeviceCredentialAllowed(true)
        }
        try {
            builder.build().authenticate(
                cancel, activity.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = end(true)
                    override fun onAuthenticationError(code: Int, text: CharSequence?) = end(false)
                },
            )
        } catch (e: Exception) {
            SpikeApp.recordFailure(activity, "Could not ask for the phone's lock", e)
            end(false)
        }
    }

    fun open(activity: Activity, title: String) = ask(activity, title) { if (it) closed = false }
}

@Composable
fun LockScreen() {
    val c = LocalArgos.current
    val host = LocalHost.current
    // Once when it shows; after a no, the button asks again.
    LaunchedEffect(Attention.front) { if (Attention.front) host.unlock() }
    Column(
        Modifier.fillMaxSize().background(c.bg0).padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Key, null, tint = c.accent, modifier = Modifier.size(32.dp))
        Text(stringResource(R.string.lock_closed), color = c.text1, fontSize = 15.sp, modifier = Modifier.padding(top = 14.dp, bottom = 22.dp))
        PrimaryButton(stringResource(R.string.lock_open)) { host.unlock() }
    }
}
