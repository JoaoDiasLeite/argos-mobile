package dev.argos.spike

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** What the screens need from the activity. */
class Host(
    val version: String,
    val openUrl: (String) -> Unit,
    /** The phone's list of the apps it may put to sleep. */
    val openBattery: () -> Unit,
    val openDiagnostics: () -> Unit,
    val askForNotifications: () -> Unit,
    val notificationsAllowed: () -> Boolean,
    /** Runs what follows once the user answered whether Argos may reach the local network, or at once if [host] is not on it. */
    val withNetwork: (host: String, then: () -> Unit) -> Unit,
    val copy: (String) -> Unit,
    /** The app's language tag ("" follows the phone), or null where Android cannot set one per app. */
    val language: () -> String?,
    val setLanguage: (String) -> Unit,
    /** Lets the user pick a file exported by the desktop Argos; ProfileImport holds what comes of it. */
    val importProfile: () -> Unit,
    /** Asks where to save a backup, or which one to put back; Backup holds what comes of it. */
    val makeBackup: () -> Unit,
    val pickBackup: () -> Unit,
    /** Lets the user pick the folder of the automatic backups. */
    val pickBackupFolder: () -> Unit,
    val unlock: () -> Unit,
    /** Turns the app's lock on or off, once the phone's lock said yes. */
    val setLock: (Boolean) -> Unit,
)

val LocalHost = staticCompositionLocalOf<Host> { error("no host") }

sealed interface Route {
    data class Chat(val sessionId: Long) : Route
    data class Conversation(val talkId: String) : Route
    data class ProjectDetail(val projectId: String) : Route
    data class ServerDetail(val serverId: String) : Route
    data class ServerEdit(val serverId: String?) : Route
    data object SshKeys : Route

    data class Reach(val projectId: String) : Route
    data class Changes(val projectId: String) : Route
    data class Change(val projectId: String, val entry: dev.argos.spike.Changes.Entry) : Route

    /** A text file of the guest, read in the app. */
    data class Read(val path: String) : Route

    data object StorageUse : Route

    data class ServerStatus(val serverId: String) : Route
    data class Containers(val serverId: String) : Route

    /** A folder of a server; "" is where its files start. */
    data class ServerFolder(val serverId: String, val path: String = "") : Route
    data class RemoteFile(val serverId: String, val path: String) : Route

    /** The servers' groups and shared logins. */
    data object Logins : Route
    data class LoginEdit(val loginId: String?) : Route

    /** A folder of a project; [sub] is the way down from the project's own folder, "" or "/a/b". */
    data class Files(val projectId: String, val sub: String = "") : Route

    /** The servers to open in a new terminal, in place of the one on screen. */
    data object Connect : Route
    data object AccountList : Route

    /** The limits of every account's plan. */
    data object Limits : Route

    /** Every artifact of the accounts of Claude Code. */
    data object Artifacts : Route
}

/** Where the user is: a tab, and the screens opened on top of it. */
object Nav {
    const val HOME = "home"
    const val CHAT = "chat"
    const val PROJECTS = "projects"
    const val PLANNER = "planner"
    const val SERVERS = "servers"
    const val SETTINGS = "settings"

    var tab by mutableStateOf(HOME)
        private set
    val stack = mutableStateListOf<Route>()

    /** The Settings section to show next time the tab opens: 0 appearance, 1 general, 2 system. */
    var settingsSection by mutableStateOf(0)

    private var started = false

    /** Picks the first tab from the "Open on" setting, once per process. */
    fun start() {
        if (started) return
        started = true
        tab = when (Settings.openOn.value) {
            "chat" -> CHAT
            "last" -> Settings.lastTab.value
            else -> HOME
        }
    }

    fun go(next: String) {
        stack.clear()
        tab = next
        Settings.lastTab.value = next
    }

    /** Whether the tabs stand beside what is opened from them, as on a tablet. */
    var wide = false

    fun push(route: Route) {
        if (stack.lastOrNull() == route) return
        // Beside its list, another one of the same kind takes the place of the first, with what was over it.
        if (wide && stack.firstOrNull()?.javaClass == route.javaClass && picks(route)) stack.clear()
        stack += route
    }

    /** What a tab lists, and is picked one after the other. */
    private fun picks(route: Route) = route is Route.Conversation || route is Route.ProjectDetail || route is Route.ServerDetail

    fun pop() {
        if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
    }

    /** Shows [session] in place of the one on screen. */
    fun swap(session: Session) {
        if (stack.isNotEmpty()) stack[stack.size - 1] = Route.Chat(session.id)
    }

    fun open(session: Session?) {
        if (session != null) push(Route.Chat(session.id))
    }
}

@Composable
fun ArgosApp() {
    Nav.start()
    // What was being written waits behind the lock, and is there when it opens.
    val behind = rememberSaveableStateHolder()
    if (Lock.closed) LockScreen() else behind.SaveableStateProvider("app") { Screens() }
}

@Composable
private fun Screens() {
    val c = LocalArgos.current
    BackHandler(enabled = Nav.stack.isNotEmpty()) { Nav.pop() }
    val context = LocalContext.current
    val shown = Attention.shown()
    DisposableEffect(shown) {
        if (shown != null) Attention.clear(context, shown)
        onDispose {
            // Left without an answer: it still waits for one.
            val talk = Chats.byId(shown)
            if (talk != null && talk.asks.isNotEmpty()) {
                Background.main { if (talk.asks.isNotEmpty()) Attention.raise(context, talk.id, talk.title, talk.detail, talk.asking) }
            }
            if (shown != null && talk == null) Background.main { Sessions.left(context.applicationContext, shown) }
        }
    }

    if (Report.open) ReportSheet { Report.open = false }
    if (Setup.claudeVersion == null) {
        OnboardingScreen()
        return
    }

    val wide = LocalConfiguration.current.screenWidthDp >= WIDE
    SideEffect { Nav.wide = wide }
    val route = Nav.stack.lastOrNull()
    when {
        // A terminal takes the whole screen on a tablet too: its program has more columns to draw in.
        wide && route !is Route.Chat -> Row(Modifier.fillMaxSize().background(c.bg0)) {
            Tabs(Modifier.width(SIDE.dp))
            Box(Modifier.width(1.dp).fillMaxHeight().background(c.border))
            Box(Modifier.weight(1f).fillMaxHeight()) { if (route == null) NothingOpen() else key(route) { Opened(route) } }
        }
        route == null -> Tabs(Modifier.fillMaxWidth())
        // One of its own for each: what was typed or open in one conversation is not the next one's.
        else -> key(route) { Opened(route) }
    }
}

/** From this width on, in dp, the tabs and what is opened from them stand side by side. */
private const val WIDE = 720
private const val SIDE = 360

@Composable
private fun NothingOpen() {
    val c = LocalArgos.current
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Mark, null, tint = c.bg3, modifier = Modifier.size(56.dp))
        Text(stringResource(R.string.wide_nothing), color = c.text2, fontSize = 14.sp, modifier = Modifier.padding(top = 14.dp))
    }
}

@Composable
private fun Opened(route: Route) {
    when (route) {
        is Route.Chat -> {
            val session = Sessions.list.firstOrNull { it.id == route.sessionId }
            if (session == null) LaunchedEffect(route) { Nav.pop() } else SessionScreen(session)
        }
        is Route.Conversation -> {
            val talk = Chats.byId(route.talkId)
            if (talk == null) LaunchedEffect(route) { Nav.pop() } else TalkScreen(talk)
        }
        is Route.ProjectDetail -> Overlay { ProjectScreen(Projects.byId(route.projectId)) }
        is Route.ServerDetail -> {
            val server = Servers.byId(route.serverId)
            if (server == null) LaunchedEffect(route) { Nav.pop() } else Overlay { ServerScreen(server) }
        }
        is Route.ServerEdit -> Overlay { ServerEditScreen(Servers.byId(route.serverId)) }
        Route.SshKeys -> Overlay { SshKeysScreen() }
        is Route.Reach -> Overlay { ReachScreen(Projects.byId(route.projectId)) }
        is Route.Changes -> Overlay { ChangesScreen(Projects.byId(route.projectId)) }
        is Route.Change -> Overlay { ChangeScreen(Projects.byId(route.projectId), route.entry) }
        is Route.Read -> Overlay { ReadScreen(route.path) }
        Route.StorageUse -> Overlay { StorageScreen() }
        is Route.ServerStatus -> Servers.byId(route.serverId)?.let { Overlay { StatusScreen(it) } }
        is Route.Containers -> Servers.byId(route.serverId)?.let { Overlay { ContainersScreen(it) } }
        is Route.ServerFolder -> Servers.byId(route.serverId)?.let { Overlay { ServerFolderScreen(it, route.path) } }
        is Route.RemoteFile -> Servers.byId(route.serverId)?.let { Overlay { RemoteFileScreen(it, route.path) } }
        Route.Logins -> Overlay { LoginsScreen() }
        is Route.LoginEdit -> Overlay { LoginEditScreen(Servers.logins.firstOrNull { it.id == route.loginId }) }
        is Route.Files -> Overlay { FilesScreen(Projects.byId(route.projectId), route.sub) }
        Route.Connect -> Overlay { ConnectScreen() }
        Route.AccountList -> Overlay { AccountsScreen() }
        Route.Limits -> Overlay { LimitsScreen() }
        Route.Artifacts -> Overlay { ArtifactsScreen() }
    }
}

@Composable
private fun Tabs(modifier: Modifier) {
    Column(
        modifier
            .fillMaxHeight()
            .background(LocalArgos.current.bg0)
            .statusBarsPadding()
            .imePadding(),
    ) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (Nav.tab) {
                Nav.CHAT -> ChatScreen()
                Nav.PROJECTS -> ProjectsScreen()
                Nav.PLANNER -> TasksScreen()
                Nav.SERVERS -> ServersScreen()
                Nav.SETTINGS -> SettingsScreen()
                else -> HomeScreen()
            }
        }
        BottomBar()
    }
}

/** A screen on top of the tabs: full height, no bottom bar. */
@Composable
private fun Overlay(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .background(LocalArgos.current.bg0)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) { content() }
}

/** The desktop app's rail, laid along the bottom edge. */
@Composable
private fun BottomBar() {
    val c = LocalArgos.current
    Column(Modifier.fillMaxWidth().background(c.bg1)) {
        Hairline()
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().height(62.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BarItem(Nav.HOME, Icons.Home, stringResource(R.string.nav_home))
            BarItem(Nav.CHAT, Icons.Chat, stringResource(R.string.nav_chat), dot = Sessions.chats.count { it.running } + Chats.busyCount > 0)
            BarItem(Nav.PROJECTS, Icons.Projects, stringResource(R.string.nav_projects))
            BarItem(Nav.PLANNER, Icons.Planner, stringResource(R.string.nav_planner), dot = Tasks.pending.any { it.dueAt in 1..System.currentTimeMillis() })
            BarItem(Nav.SERVERS, Icons.Servers, stringResource(R.string.nav_servers), dot = Sessions.connections.any { it.running })
            BarItem(Nav.SETTINGS, Icons.Settings, stringResource(R.string.nav_settings))
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.BarItem(
    id: String,
    icon: ImageVector,
    label: String,
    dot: Boolean = false,
) {
    val c = LocalArgos.current
    val active = Nav.tab == id
    val tint = if (active) c.accentText else c.text2
    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 3.dp)
                .height(50.dp)
                .clip(ControlShape)
                .background(if (active) c.bg2 else Color.Transparent)
                .selectable(selected = active, role = Role.Tab) { Nav.go(id) },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box {
                Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
                if (dot) StatusDot(c.success, Modifier.align(Alignment.TopEnd).size(7.dp))
            }
            Text(
                label,
                color = tint,
                fontSize = 10.5.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
    }
}

/** "2 h ago", from a moment in the past. */
@Composable
fun ago(millis: Long): String {
    if (millis <= 0) return ""
    val minutes = (System.currentTimeMillis() - millis) / 60000
    return when {
        minutes < 1 -> stringResource(R.string.time_now)
        minutes < 60 -> stringResource(R.string.time_min, minutes.toInt())
        minutes < 60 * 24 -> stringResource(R.string.time_hour, (minutes / 60).toInt())
        else -> stringResource(R.string.time_day, (minutes / (60 * 24)).toInt())
    }
}

/** "6 min", for something still going on. */
@Composable
fun lasting(since: Long): String {
    val minutes = ((System.currentTimeMillis() - since) / 60000).coerceAtLeast(0)
    return when {
        minutes < 60 -> stringResource(R.string.dur_min, minutes.toInt())
        else -> stringResource(R.string.dur_hour, (minutes / 60).toInt())
    }
}
