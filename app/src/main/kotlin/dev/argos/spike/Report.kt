package dev.argos.spike

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.net.URLEncoder

/**
 * What the user may send when something fails. Nothing leaves by itself: the text is shown
 * whole, can be changed, and goes where the user takes it.
 */
object Report {
    private const val ISSUES = "https://github.com/JoaoDiasLeite/argos-mobile/issues/new"

    /** GitHub refuses addresses over 8 KB, and the browser may have a limit of its own. */
    private const val LONGEST = 6000

    /** The sheet is open. */
    var open by mutableStateOf(false)

    /** The app ended by an error the last time, and the user was not told yet. */
    var crashed by mutableStateOf(false)

    private val RULES = listOf(
        Regex("-----BEGIN [^-]*-----[\\s\\S]*?(-----END [^-]*-----|$)") to "[key]",
        // user:password@ in an address, then an e-mail or a login on a server.
        Regex("(?<=://)[^/\\s@]+@") to "[login]@",
        Regex("[\\w.+-]+@[\\w.-]+") to "[address]",
        Regex("(?i)\\b(bearer|basic)\\s+[\\w.~+/=-]{6,}") to "$1 [key]",
        Regex("(?i)([\\w-]*(?:token|secret|passw(?:or)?d|passphrase|api[-_]?key)[\"']?\\s*[=:]\\s*[\"']?)[^\\s\"'&,}]+") to "$1[key]",
        Regex("\\b(sk|pk|ghp|gho|ghs|ghu|github_pat|glpat|xox[a-z]|npm|AIza|ya29)[-_.]?[\\w.-]{12,}") to "[key]",
        Regex("\\b\\d{1,3}(\\.\\d{1,3}){3}\\b") to "[address]",
        Regex("(/root/projects/)[^/\\s'\":]+") to "$1[project]",
        Regex("((?:content|file)://)[^\\s'\")]+") to "$1[file]",
        // What is long and has no words in it is a key more often than not.
        Regex("(?<![\\w/.$])(?=[\\w+=-]*\\d)(?=[\\w+=-]*[A-Za-z])[\\w+=-]{32,}(?![\\w.])") to "[key]",
    )

    /** [text] without what looks like a key, an address, a login or a project's name. */
    internal fun clean(text: String): String = RULES.fold(text) { now, (what, instead) -> what.replace(now, instead) }

    /** The installation that did not finish, and the last error with its day. */
    private fun failures(ctx: Context): List<String> = listOfNotNull(Setup.failure, SpikeApp.lastFailure(ctx)).map { it.trim() }.filter { it.isNotEmpty() }

    fun about(ctx: Context, version: String): String = buildString {
        val test = if (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) " (test build)" else ""
        appendLine("Argos $version$test")
        appendLine("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT}), ${Build.SUPPORTED_ABIS.firstOrNull()}")
        appendLine(Cli.entries.joinToString(", ") { "${it.label} ${Setup.versions[it] ?: "-"}" })
        failures(ctx).forEach {
            appendLine()
            append(clean(it).lines().take(40).joinToString("\n").take(2500))
            appendLine()
        }
    }.trim()

    /** The address of a new issue with it all in place, cut to what an address may hold. */
    internal fun address(what: String, details: String): String {
        fun code(text: String) = URLEncoder.encode(text, "UTF-8")
        val said = what.trim()
        val title = code(said.lineSequence().firstOrNull().orEmpty().take(80))
        var told = said
        var rest = details.trim().replace("```", "'''")
        while (true) {
            val url = "$ISSUES?title=$title&body=" + code("$told\n\n```\n$rest\n```\n")
            if (url.length <= LONGEST) return url
            // The end of the details goes first: what the user wrote is worth more. Never half of a two-part character.
            if (rest.isNotEmpty()) rest = shorter(rest) else told = shorter(told)
        }
    }

    private fun shorter(text: String): String = text.take(text.length * 9 / 10).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }

    fun share(ctx: Context, text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Argos").putExtra(Intent.EXTRA_TEXT, text)
        try {
            ctx.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: RuntimeException) {
            // No app takes text: Copy is there.
        }
    }
}

@Composable
fun ReportSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val host = LocalHost.current
    var what by rememberSaveable { mutableStateOf("") }
    var details by rememberSaveable { mutableStateOf(Report.about(context, host.version)) }
    val all = listOf(what.trim(), details.trim()).filter { it.isNotEmpty() }.joinToString("\n\n")
    Sheet(stringResource(R.string.report_title), onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Field(stringResource(R.string.report_what)) {
                TextInput(what, { what = it }, stringResource(R.string.report_what_hint), Modifier.fillMaxWidth(), singleLine = false, minHeight = 72.dp)
            }
            Field(stringResource(R.string.report_details), helper = stringResource(R.string.report_details_helper)) {
                TextInput(details, { details = it }, "", Modifier.fillMaxWidth(), singleLine = false, mono = true, minHeight = 96.dp, maxHeight = 220.dp)
            }
            PrimaryButton(stringResource(R.string.report_github), Modifier.fillMaxWidth(), enabled = what.isNotBlank()) {
                host.openUrl(Report.address(what, details))
                onDismiss()
            }
            Helper(stringResource(R.string.report_public))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GhostButton(stringResource(R.string.files_share), Modifier.weight(1f)) { Report.share(context, all) }
                GhostButton(stringResource(R.string.action_copy), Modifier.weight(1f), icon = Icons.Copy) { host.copy(all) }
            }
        }
    }
}

/** On Home after the app ended by an error: what happened, and the way to tell of it. */
@Composable
fun CrashNotice(modifier: Modifier = Modifier) {
    if (!Report.crashed) return
    Block(modifier, kind = BlockKind.Warn) {
        Text(stringResource(R.string.report_crashed), color = LocalArgos.current.text1, fontSize = 13.sp, lineHeight = 19.sp)
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton(stringResource(R.string.report_title), Modifier.weight(1f)) {
                Report.crashed = false
                Report.open = true
            }
            GhostButton(stringResource(R.string.cut_ok)) { Report.crashed = false }
        }
    }
}
