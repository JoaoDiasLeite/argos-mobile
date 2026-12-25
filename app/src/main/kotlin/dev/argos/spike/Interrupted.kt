package dev.argos.spike

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * What was running when Android ended the app, to say so the next time it opens:
 * without it the chats are just gone. Some phones, Samsung's among them, end
 * apps they were not told to leave alone.
 */
object Interrupted {
    /** The names of what was cut short; empty when nothing was. */
    var titles by mutableStateOf(emptyList<String>())

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("running", Context.MODE_PRIVATE)

    fun load(ctx: Context) {
        val left = prefs(ctx).getStringSet("titles", null).orEmpty().sorted()
        prefs(ctx).edit().clear().apply()
        if (left.isNotEmpty() && ended(ctx)) titles = left
    }

    /** Whether it was the phone that ended the app, and not the user, an update or a restart. */
    private fun ended(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 30) return true
        val last = try {
            ctx.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(ctx.packageName, 0, 1).firstOrNull()
        } catch (_: Exception) {
            null
        } ?: return false
        return last.reason in setOf(
            ApplicationExitInfo.REASON_LOW_MEMORY, ApplicationExitInfo.REASON_SIGNALED, ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
            ApplicationExitInfo.REASON_OTHER, ApplicationExitInfo.REASON_ANR,
        )
    }

    /** Main thread, whenever something starts or ends. */
    fun note(ctx: Context) {
        val now = (Sessions.list.filter { it.running }.map { it.title } + Chats.list.filter { it.busy }.map { it.title }).toSet()
        prefs(ctx).edit().apply { if (now.isEmpty()) remove("titles") else putStringSet("titles", now) }.apply()
    }
}

@Composable
fun InterruptedNotice(modifier: Modifier = Modifier) {
    val c = LocalArgos.current
    val host = LocalHost.current
    if (Interrupted.titles.isEmpty()) return
    Block(modifier, kind = BlockKind.Warn) {
        Text(
            stringResource(R.string.cut_body, Interrupted.titles.take(4).joinToString(", ")),
            color = c.text1, fontSize = 13.sp, lineHeight = 19.sp,
        )
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton(stringResource(R.string.cut_battery), Modifier.weight(1f)) { host.openBattery() }
            GhostButton(stringResource(R.string.cut_ok)) { Interrupted.titles = emptyList() }
        }
    }
}
