package dev.argos.spike

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect

/** Asks [server] for [remote] when shown and at each press of the arrows, and draws the answer or why there is none. */
@Composable
private fun Asked(server: Server, title: String, remote: () -> String, again: Int = 0, answer: @Composable ColumnScope.(RemoteRun.End.Said) -> Unit) {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    val context = LocalContext.current
    val host = LocalHost.current
    val opener = rememberServerOpener { Nav.open(it) }
    var end by remember { mutableStateOf<RemoteRun.End?>(null) }
    var asking by remember { mutableStateOf(true) }
    var asked by remember { mutableStateOf(0) }

    LaunchedEffect(asked, again) {
        asking = true
        if (server.host == "web.example.com") {
            end = RemoteRun.End.Said("@@argos list docker\n0123456789a1|shop-web-1|nginx:1.29|0.0.0.0:8080->80/tcp|shop|Up 3 days\n0123456789a2|shop-api-1|shop/api:latest|0.0.0.0:3000->3000/tcp|shop|Up 3 days\n0123456789a3|shop-db-1|postgres:18|5432/tcp|shop|Up 3 days\n0123456789a4|shop-seed-1|shop/api:latest||shop|Exited (0) 3 days ago\n0123456789a5|blog-ghost-1|ghost:6|0.0.0.0:2368->2368/tcp|blog|Up 2 weeks\n0123456789a6|registry|registry:3|0.0.0.0:5000->5000/tcp||Up 2 weeks\n@@argos list /usr/sbin/pct\n102 running web\n", 0)
            asking = false
            return@LaunchedEffect
        }
        host.withNetwork(Servers.book.gateway(server)?.host ?: server.host) {
            val line = Servers.sshQuiet(server, remote())
            Background.net.execute {
                val got = if (line == null) RemoteRun.End.Broken(null) else {
                    runCatching { RemoteRun.run(context.applicationContext, server, line) }.getOrElse { RemoteRun.End.Broken(null) }
                }
                Background.main {
                    end = got
                    asking = false
                }
            }
        }
    }
    TopBar(title, onBack = { Nav.pop() }, chip = server.name) {
        IconBtn(Icons.Refresh, stringResource(R.string.action_refresh), tint = if (asking) c.text2 else c.text0) { if (!asking) asked++ }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        when (val got = end) {
            null -> EmptyState(stringResource(R.string.changes_looking))
            is RemoteRun.End.Said -> answer(got)
            RemoteRun.End.InTerminal -> Block(Modifier.padding(m.gutter), kind = BlockKind.Warn) {
                Text(stringResource(R.string.rs_terminal_first), color = c.text1, fontSize = 13.sp, lineHeight = 19.sp)
                GhostButton(stringResource(R.string.srv_connect), Modifier.fillMaxWidth().padding(top = 10.dp)) { opener.open(server) }
            }
            is RemoteRun.End.Broken -> Block(Modifier.padding(m.gutter), kind = BlockKind.Warn) {
                Text(stringResource(got.problem?.let(::problemText) ?: R.string.rs_no_answer), color = c.text1, fontSize = 13.sp, lineHeight = 19.sp)
            }
        }
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
fun StatusScreen(server: Server) {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    Asked(server, stringResource(R.string.rs_title), { RemoteText.statusCommand(server.services) }) { said ->
        val status = remember(said) { RemoteText.status(said.text, server.services) }
        if (status == null) {
            EmptyState(stringResource(R.string.rs_no_answer))
            return@Asked
        }
        status.load?.let { load ->
            // Work waiting for as many processors as there are is a server at its limit.
            val busy = load.cpus != null && load.one >= load.cpus
            ListRow(
                stringResource(R.string.rs_load), subtitle = load.cpus?.let { stringResource(R.string.rs_cpus, it) },
                meta = "%.2f".format(load.one), leading = { StatusDot(if (busy) c.warn else c.success) },
            )
        }
        if (status.memoryKb != null && status.memoryFreeKb != null) {
            val used = (100 - status.memoryFreeKb * 100 / status.memoryKb).toInt().coerceIn(0, 100)
            ListRow(
                stringResource(R.string.rs_memory), subtitle = stringResource(R.string.rs_of, megabytes(status.memoryKb * 1024)),
                meta = "$used%", leading = { StatusDot(if (used >= 90) c.warn else c.success) },
            )
        }
        status.uptimeSec?.let { up ->
            ListRow(
                stringResource(R.string.rs_uptime), divider = false,
                meta = if (up >= 172_800) stringResource(R.string.usage_days, (up / 86_400).toInt()) else stringResource(R.string.usage_hours, (up / 3600).toInt()),
            )
        }
        if (status.disks.isNotEmpty()) Eyebrow(stringResource(R.string.rs_disks), Modifier.padding(top = m.sectionGap))
        status.disks.forEachIndexed { index, disk ->
            ListRow(
                disk.mount, subtitle = stringResource(R.string.rs_of, megabytes(disk.sizeKb * 1024)), meta = "${disk.percent}%",
                divider = index < status.disks.size - 1,
                leading = { StatusDot(if (disk.percent >= RemoteText.DISK_ALERT) c.error else if (disk.percent >= RemoteText.DISK_WARN) c.warn else c.success) },
            )
        }
        if (!status.failed.isNullOrEmpty()) {
            Eyebrow(stringResource(R.string.rs_failed), Modifier.padding(top = m.sectionGap), count = status.failed.size)
            status.failed.forEach { ListRow(it, leading = { StatusDot(c.error) }) }
        }
        if (status.services.isNotEmpty()) Eyebrow(stringResource(R.string.rs_services), Modifier.padding(top = m.sectionGap))
        status.services.forEachIndexed { index, service ->
            ListRow(
                service.name, meta = service.state, divider = index < status.services.size - 1,
                leading = { StatusDot(if (service.state == "active") c.success else if (service.state == "failed") c.error else c.text2) },
            )
        }
        Helper(stringResource(R.string.rs_helper), Modifier.padding(horizontal = m.gutter, vertical = 14.dp))
    }
}

/** Something to be done to a container or to a project, once it is confirmed. */
private class Acting(val act: RemoteText.Act, val name: String, val command: String, val seconds: Long, /** Of a project. */ val count: Int? = null)

/**
 * What the containers of [listing] use, for as long as they are looked at: the connection is
 * closed when the screen or the app is left. Without an answer there is nothing to show, and
 * the arrows ask again.
 */
@Composable
private fun usage(server: Server, said: RemoteRun.End.Said, listing: RemoteText.Listing?): Map<String, RemoteText.Usage> {
    val context = LocalContext.current
    var now by remember { mutableStateOf(emptyMap<String, RemoteText.Usage>()) }
    LifecycleResumeEffect(said) {
        val leash = RemoteRun.Leash()
        var watching = true
        val program = listing?.containers?.firstOrNull { it.running && !it.lxc }?.program
        val line = program?.let { Servers.sshQuiet(server, RemoteText.usageCommand(it)) }
        if (server.host == "web.example.com") {
            now = RemoteText.UsageFeed().take("@@argos usage\n0123456789a1|0.42%|18.5MiB / 7.6GiB|0.24%\n0123456789a2|134.80%|1.2GiB / 7.6GiB|15.8%\n0123456789a3|3.10%|6.4GiB / 7.6GiB|84.2%\n0123456789a5|1.05%|212MiB / 7.6GiB|2.7%\n0123456789a6|0.00%|24MiB / 7.6GiB|0.3%\n@@argos end\n").orEmpty()
        } else if (line != null) {
            // A thread of its own: it would hold one of the few that the other questions wait for.
            Thread {
                val feed = RemoteText.UsageFeed()
                runCatching {
                    RemoteRun.run(context.applicationContext, server, line, RemoteText.USAGE_SECONDS, leash) { piece ->
                        feed.take(piece)?.let { Background.main { if (watching) now = it } }
                    }
                }
                // Old figures would pass for new ones.
                Background.main { if (watching) now = emptyMap() }
            }.start()
        }
        onPauseOrDispose {
            watching = false
            leash.cut()
        }
    }
    return now
}

@Composable
private fun ContainerRow(container: RemoteText.Container, usage: RemoteText.Usage?, divider: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = LocalArgos.current
    val figures = usage?.takeIf { container.running }?.let { its ->
        listOfNotNull(its.cpu?.let { stringResource(R.string.ct_cpu, "%.1f".format(it)) }, its.memory).joinToString(" · ").ifEmpty { null }
    }
    ListRow(
        container.name, modifier,
        subtitle = listOf(container.image, container.ports.joinToString(" ")).filter { it.isNotEmpty() }.joinToString(" · "),
        figures = figures,
        figuresTint = if (usage == null || usage.most <= RemoteText.USAGE_WARN) c.text2 else if (usage.most > RemoteText.USAGE_ALERT) c.error else c.warn,
        meta = container.status.substringBefore(" ("),
        divider = divider,
        leading = { StatusDot(if (container.running) c.success else c.text2) },
        onClick = onClick,
    )
}

@Composable
fun ContainersScreen(server: Server) {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    val context = LocalContext.current
    var picked by remember { mutableStateOf<RemoteText.Container?>(null) }
    var pickedProject by remember { mutableStateOf<RemoteText.Project?>(null) }
    var acting by remember { mutableStateOf<Acting?>(null) }
    var changed by remember { mutableStateOf(0) }
    var working by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<String?>(null) }

    Asked(server, stringResource(R.string.ct_title), { RemoteText.containersCommand() }, changed) { said ->
        val listing = remember(said) { RemoteText.containers(said.text) }
        val usage = usage(server, said, listing)
        if (working) Helper(stringResource(R.string.set_base_working), Modifier.padding(horizontal = m.gutter, vertical = 8.dp))
        failed?.let { why ->
            Block(Modifier.padding(m.gutter), kind = BlockKind.Error) { Text(why, color = c.text1, fontSize = 13.sp, lineHeight = 18.sp) }
        }
        if (listing == null) {
            EmptyState(stringResource(R.string.rs_no_answer))
            return@Asked
        }
        // One that refuses does not hide what the other one listed.
        listing.refused.forEach { refusal ->
            val what = if (refusal.program == RemoteText.PCT) stringResource(R.string.ct_pct_refused, RemoteText.PCT) else stringResource(R.string.ct_refused, refusal.program)
            Block(Modifier.padding(m.gutter), kind = BlockKind.Warn) {
                Text((what + "\n" + refusal.why.take(400)).trim(), color = c.text1, fontSize = 13.sp, lineHeight = 18.sp)
            }
        }
        val containers = listing.containers
        if (containers == null) {
            if (listing.refused.isEmpty()) EmptyState(stringResource(R.string.ct_no_program))
            return@Asked
        }
        if (containers.isEmpty()) EmptyState(stringResource(R.string.ct_none))
        val projects = remember(said) { RemoteText.projects(containers) }
        projects.forEachIndexed { index, project ->
            val all = project.running == project.containers.size
            ListRow(
                project.name, Modifier.padding(top = if (index == 0) 0.dp else m.sectionGap),
                subtitle = stringResource(R.string.ct_project_running, project.running, project.containers.size),
                leading = { Icon(Icons.Grid, null, tint = if (all) c.success else if (project.running > 0) c.warn else c.text2, modifier = Modifier.size(16.dp)) },
                trailing = { Icon(Icons.More, null, tint = c.text2, modifier = Modifier.size(18.dp)) },
            ) { pickedProject = project }
            project.containers.forEachIndexed { at, container ->
                ContainerRow(container, RemoteText.usage(usage, container), at < project.containers.size - 1, Modifier.padding(start = 16.dp)) { picked = container }
            }
        }
        val (lxc, loose) = containers.filter { it.lxc || it.project.isEmpty() }.partition { it.lxc }
        listOf(loose to R.string.ct_loose, lxc to R.string.ct_lxc).forEach { (group, title) ->
            val first = projects.isEmpty() && (group === loose || loose.isEmpty())
            // Alone on the page, the usual ones need no name.
            if (group.isNotEmpty() && !(first && group === loose)) {
                Eyebrow(stringResource(title), Modifier.padding(top = if (first) 0.dp else m.sectionGap), count = group.size)
            }
            group.forEachIndexed { index, container ->
                ContainerRow(container, RemoteText.usage(usage, container), index < group.size - 1) { picked = container }
            }
        }
        if (usage.isNotEmpty()) Helper(stringResource(R.string.ct_usage_helper), Modifier.padding(horizontal = m.gutter, vertical = 14.dp))
        pickedProject?.let { project ->
            Sheet(project.name, onDismiss = { pickedProject = null }) {
                if (working) Helper(stringResource(R.string.set_base_working), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                RemoteText.Act.entries.filter { if (it == RemoteText.Act.Start) project.running < project.containers.size else project.running > 0 }.forEach { act ->
                    if (!working) {
                        MenuRow(stringResource(act.projectLabel), danger = act == RemoteText.Act.Stop) {
                            pickedProject = null
                            acting = Acting(act, project.name, RemoteText.act(project, act), RemoteText.actSeconds(project), project.containers.size)
                        }
                    }
                }
            }
        }
        picked?.let { container ->
            Sheet(container.name, onDismiss = { picked = null }) {
                if (container.running) {
                    MenuRow(stringResource(R.string.ct_shell)) {
                        picked = null
                        Sessions.openRemote(context, server, RemoteText.shell(container), container.name)?.let { Nav.open(it) }
                    }
                }
                RemoteText.logs(container)?.let { logs ->
                    MenuRow(stringResource(R.string.ct_logs)) {
                        picked = null
                        Sessions.openRemote(context, server, logs, container.name)?.let { Nav.open(it) }
                    }
                }
                val acts = if (container.running) listOf(RemoteText.Act.Restart, RemoteText.Act.Stop) else listOf(RemoteText.Act.Start)
                if (!working) {
                    acts.forEach { act ->
                        MenuRow(stringResource(act.label), danger = act == RemoteText.Act.Stop) {
                            picked = null
                            acting = Acting(act, container.name, RemoteText.act(container, act), RemoteText.actSeconds(container, act))
                        }
                    }
                }
            }
        }
        acting?.let { asked ->
            val label = stringResource(if (asked.count == null) asked.act.label else asked.act.projectLabel)
            ConfirmSheet(
                label + " · " + asked.name,
                listOfNotNull(
                    asked.count?.let { stringResource(R.string.ct_project_body, it) },
                    if (server.production) stringResource(R.string.prod_title, server.name) else stringResource(R.string.ct_act_body, server.name),
                ).joinToString("\n"),
                label, onDismiss = { acting = null },
            ) {
                acting = null
                working = true
                failed = null
                val line = Servers.sshQuiet(server, asked.command + " 2>&1")
                Background.net.execute {
                    val end = runCatching {
                        RemoteRun.run(context.applicationContext, server, line!!, timeoutSec = asked.seconds)
                    }.getOrNull()
                    Background.main {
                        working = false
                        val said = end as? RemoteRun.End.Said
                        // The end of it: Compose says what it is doing before what went wrong.
                        if (said?.status != 0) failed = said?.text?.trim()?.takeLast(400).orEmpty().ifEmpty { context.getString(R.string.rs_no_answer) }
                        changed++
                    }
                }
            }
        }
    }
}

private val RemoteText.Act.label: Int
    get() = when (this) {
        RemoteText.Act.Start -> R.string.ct_start
        RemoteText.Act.Stop -> R.string.talk_stop
        RemoteText.Act.Restart -> R.string.ct_restart
    }

private val RemoteText.Act.projectLabel: Int
    get() = when (this) {
        RemoteText.Act.Start -> R.string.ct_project_start
        RemoteText.Act.Stop -> R.string.ct_project_stop
        RemoteText.Act.Restart -> R.string.ct_project_restart
    }

/** The ports of the server's side brought to the phone, each opened and closed here. */
@Composable
fun Tunnels(server: Server) {
    val c = LocalArgos.current
    val context = LocalContext.current
    val host = LocalHost.current
    var picked by remember { mutableStateOf<Forward?>(null) }
    var adding by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
        Text(stringResource(R.string.tn_title), color = c.text1, fontSize = 13.sp)
        server.forwards.forEach { forward ->
            val open = Sessions.tunnel(server, forward)
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton(
                    (if (forward.name.isEmpty()) "" else forward.name + " · ") + "${forward.localPort} → ${forward.host}:${forward.port}",
                    Modifier.weight(1f),
                ) { picked = forward }
                StatusDot(if (open != null) c.success else c.text2, Modifier.padding(top = 18.dp))
            }
        }
        GhostButton(stringResource(R.string.tn_new), Modifier.fillMaxWidth().padding(top = 8.dp), icon = Icons.Plus) { adding = true }
        Helper(stringResource(R.string.tn_helper), Modifier.padding(top = 8.dp))
    }
    picked?.let { forward ->
        val open = Sessions.tunnel(server, forward)
        val title = stringResource(R.string.tn_name, forward.name.ifEmpty { "${forward.localPort}" })
        Sheet(title, onDismiss = { picked = null }) {
            if (open == null) {
                MenuRow(stringResource(R.string.tn_open)) {
                    picked = null
                    host.withNetwork(Servers.book.gateway(server)?.host ?: server.host) {
                        host.askForNotifications()
                        // Its terminal is shown: that is where a password or a key would be asked about.
                        Sessions.openTunnel(context, server, forward, title)?.let { Nav.open(it) }
                    }
                }
            } else {
                MenuRow(stringResource(R.string.tn_browser)) {
                    picked = null
                    host.openUrl("http://127.0.0.1:${forward.localPort}")
                }
                MenuRow(stringResource(R.string.tn_terminal)) {
                    picked = null
                    Nav.open(open)
                }
                MenuRow(stringResource(R.string.tn_close)) {
                    picked = null
                    Sessions.close(context, open)
                }
            }
            MenuRow(stringResource(R.string.action_remove), danger = true) {
                picked = null
                open?.let { Sessions.close(context, it) }
                Servers.save(context, server.copy(forwards = server.forwards - forward))
            }
        }
    }
    if (adding) {
        var name by remember { mutableStateOf("") }
        var far by remember { mutableStateOf("localhost") }
        var port by remember { mutableStateOf("") }
        var near by remember { mutableStateOf("") }
        val at = port.toIntOrNull()
        val here = near.toIntOrNull() ?: at?.let { if (it < 1024) it + 8000 else it }
        val good = at != null && at in 1..65535 && here != null && here in 1024..65535 && Servers.validHost(far) &&
            server.forwards.none { it.localPort == here }
        Sheet(stringResource(R.string.tn_new), onDismiss = { adding = false }) {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Field(stringResource(R.string.tn_port)) {
                    TextInput(port, { port = it.filter(Char::isDigit) }, "3000", Modifier.fillMaxWidth(), mono = true, keyboardType = KeyboardType.Number)
                }
                Field(stringResource(R.string.tn_host), helper = stringResource(R.string.tn_host_helper)) {
                    TextInput(far, { far = it.trim() }, "localhost", Modifier.fillMaxWidth(), mono = true, keyboardType = KeyboardType.Uri)
                }
                Field(stringResource(R.string.tn_local), helper = stringResource(R.string.tn_local_helper)) {
                    TextInput(near, { near = it.filter(Char::isDigit) }, here?.toString() ?: "3000", Modifier.fillMaxWidth(), mono = true, keyboardType = KeyboardType.Number)
                }
                Field(stringResource(R.string.field_name)) { TextInput(name, { name = it }, "", Modifier.fillMaxWidth()) }
                PrimaryButton(stringResource(R.string.action_save), Modifier.fillMaxWidth(), enabled = good) {
                    adding = false
                    Servers.save(context, server.copy(forwards = server.forwards + Forward(here!!, far, at!!, name.trim().take(80))))
                }
            }
        }
    }
}
