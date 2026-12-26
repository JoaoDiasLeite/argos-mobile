package dev.argos.spike

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** What the first installation needs while it unpacks; it keeps less than half. */
private const val ROOM = 1_000_000_000L

/** One thing to know before starting. */
@Composable
private fun Point(title: Int, body: Int) {
    val c = LocalArgos.current
    Row(Modifier.fillMaxWidth()) {
        Icon(Icons.Check, null, tint = c.accent, modifier = Modifier.padding(top = 1.dp, end = 12.dp).size(18.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), color = c.text0, fontSize = 15.sp, lineHeight = 20.sp)
            Helper(stringResource(body), Modifier.padding(top = 2.dp))
        }
    }
}

/** The first run: a welcome, then the installation with its four steps. */
@Composable
fun OnboardingScreen() {
    val c = LocalArgos.current
    val context = LocalContext.current
    val host = LocalHost.current
    val started = Setup.running || Setup.failure != null || Setup.steps.any { it != StepState.Pending }

    var paid by remember { mutableStateOf(false) }

    fun begin() {
        host.askForNotifications()
        Settings.guide.value = true
        Setup.start(context)
    }

    if (paid) {
        ConfirmSheet(
            stringResource(R.string.onb_paid_title), stringResource(R.string.onb_paid_body), stringResource(R.string.action_install),
            onDismiss = { paid = false }, danger = false,
        ) {
            paid = false
            begin()
        }
    }

    Column(Modifier.fillMaxSize().background(c.bg0).safeDrawingPadding()) {
        if (!started) {
            // Centred where there is room, and scrolled where large text leaves none.
            Column(
                Modifier.weight(1f).fillMaxWidth().wrapContentHeight().verticalScroll(rememberScrollState())
                    .padding(horizontal = 28.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Mark, null, tint = c.accent, modifier = Modifier.size(64.dp))
                Text(
                    stringResource(R.string.onb_title),
                    color = c.text0,
                    fontSize = 24.sp,
                    fontWeight = Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 22.dp),
                )
                Text(
                    stringResource(R.string.onb_body),
                    color = c.text1,
                    fontSize = 15.sp,
                    lineHeight = 22.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 10.dp),
                )
                Column(Modifier.fillMaxWidth().padding(top = 26.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Point(R.string.onb_account, R.string.onb_account_body)
                    Point(R.string.onb_here, R.string.onb_here_body)
                    Point(R.string.onb_private, R.string.onb_private_body)
                }
            }
            Column(Modifier.padding(16.dp)) {
                val free = remember { context.filesDir.usableSpace }
                if (free < ROOM) {
                    Block(Modifier.padding(bottom = 12.dp), kind = BlockKind.Warn) {
                        Text(stringResource(R.string.onb_little_room, megabytes(free)), color = c.text1, fontSize = 13.sp, lineHeight = 19.sp)
                    }
                }
                PrimaryButton(stringResource(R.string.onb_start), Modifier.fillMaxWidth()) {
                    if (Metered.now(context)) paid = true else begin()
                }
                Helper(
                    stringResource(R.string.onb_helper),
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                )
            }
            return@Column
        }

        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            PageHeader(stringResource(R.string.onb_preparing), stringResource(R.string.onb_preparing_body))
            val names = listOf(R.string.step_base, R.string.step_tools, R.string.step_claude, R.string.step_verify)
            names.forEachIndexed { index, name ->
                val state = Setup.steps[index]
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(28.dp), contentAlignment = Alignment.CenterStart) {
                        when (state) {
                            StepState.Done -> Icon(Icons.Check, null, tint = c.success, modifier = Modifier.size(18.dp))
                            StepState.Running -> CircularProgressIndicator(
                                Modifier.size(16.dp), color = c.accent, strokeWidth = 2.dp,
                            )
                            StepState.Failed -> Icon(Icons.Close, null, tint = c.error, modifier = Modifier.size(18.dp))
                            StepState.Pending -> Box(Modifier.padding(start = 5.dp).size(8.dp).background(c.bg3, CircleShape))
                        }
                    }
                    Text(
                        stringResource(name),
                        color = if (state == StepState.Pending) c.text2 else c.text0,
                        fontSize = 15.sp,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (index < names.size - 1) Hairline(Modifier.padding(horizontal = 16.dp))
            }
            if (Setup.running && Setup.lastLine.isNotBlank()) {
                Text(
                    Setup.lastLine,
                    color = c.text2,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                )
            }
            val failure = Setup.failure
            if (!Setup.running && failure != null) {
                Block(Modifier.padding(16.dp), kind = BlockKind.Error) {
                    Text(stringResource(R.string.onb_failed), color = c.error, fontSize = 14.sp)
                    whyStopped(failure)?.let {
                        Text(stringResource(it), color = c.text0, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 6.dp))
                    }
                    Text(
                        failure.takeLast(700),
                        color = c.text1,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    GhostButton(stringResource(R.string.report_title), Modifier.padding(top = 10.dp)) { Report.open = true }
                }
            }
        }
        Column(Modifier.padding(16.dp)) {
            if (Setup.running) {
                Helper(stringResource(R.string.onb_keep_open), Modifier.fillMaxWidth())
            } else {
                PrimaryButton(stringResource(R.string.onb_retry), Modifier.fillMaxWidth()) { Setup.start(context) }
            }
            Spacer(Modifier.size(4.dp))
        }
    }
}
