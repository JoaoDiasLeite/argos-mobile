package dev.argos.spike

import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The earlier chats listed at first. */
private const val PAGE = 12

@Composable
fun ChatScreen() {
    val c = LocalArgos.current
    val m = LocalMetrics.current
    val context = LocalContext.current
    val host = LocalHost.current
    var creating by remember { mutableStateOf(false) }
    val untitled = stringResource(R.string.chat_untitled)

    val running = Sessions.chats.filter { it.running }
    val stopped = Sessions.chats.filter { !it.running }
    val open = Sessions.list.mapNotNull { it.recordId }.toSet() + Chats.list.map { it.id }
    var shown by rememberSaveable { mutableStateOf(PAGE) }
    var peeking by rememberSaveable { mutableStateOf<String?>(null) }
    var tag by rememberSaveable { mutableStateOf<String?>(null) }
    val tags = Tags.all(History.list)
    if (tag != null && tag !in tags) tag = null
    val peekLabel = stringResource(R.string.peek_label)
    fun hold(id: String?) = id?.takeIf { wanted -> History.list.any { it.id == wanted } }?.let { RowHold(peekLabel) { peeking = it } }
    val all = History.list.filter { it.id !in open }
    val earlier = all.take(shown)
    var query by rememberSaveable { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<Search.Hit>?>(null) }
    var searching by remember { mutableStateOf(false) }
    LookForConversations()
    LaunchedEffect(query) {
        if (query.trim().length < 2) {
            hits = null
            searching = false
            return@LaunchedEffect
        }
        // Not at each letter: the copies are read from their files.
        delay(250)
        searching = true
        suspend fun search(terminals: Boolean): List<Search.Hit> {
            val records = History.list.toList()
            return withContext(Dispatchers.IO) { Search.run(context, records, query, terminals) { isActive } }
        }
        hits = search(terminals = false)
        // The files of the terminals are many more words: what is found in them joins the rest when it is ready.
        Conversations.look(context)
        hits = search(terminals = true)
        searching = false
    }
    peeking?.let { PeekSheet(it) { peeking = null } }
    val empty = Sessions.chats.isEmpty() && Chats.list.isEmpty() && earlier.isEmpty()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageHeader(stringResource(R.string.chat_title), stringResource(R.string.chat_subtitle)) {
            if (!empty) {
                PrimaryButton(stringResource(R.string.chat_new), icon = Icons.Plus, compact = true) { creating = true }
            }
        }

        if (empty) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = m.gutter, vertical = 36.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Mark, null, tint = c.accent, modifier = Modifier.size(44.dp))
                Text(
                    stringResource(R.string.chat_welcome),
                    color = c.text0,
                    fontSize = 18.sp,
                    fontWeight = Bold,
                    modifier = Modifier.padding(top = 14.dp),
                )
                Text(
                    stringResource(R.string.chat_welcome_body),
                    color = c.text2,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(top = 4.dp, bottom = 22.dp),
                )
                PrimaryButton(stringResource(R.string.chat_new), Modifier.fillMaxWidth(), icon = Icons.Plus) { creating = true }
            }
            return@Column
        }

        TextInput(
            query, { query = it }, stringResource(R.string.search_hint),
            Modifier.fillMaxWidth().padding(horizontal = m.gutter), leading = Icons.Search,
        )
        if (tags.isNotEmpty() && hits == null) {
            TagRow(tags, { it == tag }, Modifier.padding(start = m.gutter, end = m.gutter, top = 10.dp, bottom = 6.dp)) {
                tag = if (tag == it) null else it
            }
        }
        Spacer(Modifier.height(8.dp))
        val wanted = tag
        if (wanted != null && hits == null) {
            val found = History.list.filter { Tags.has(it, wanted) }
            found.forEachIndexed { index, record ->
                ListRow(
                    record.title,
                    subtitle = recordDetail(record),
                    meta = ago(record.lastUsed),
                    divider = index < found.size - 1,
                    onHold = hold(record.id),
                ) { Attention.open(context, record.id) }
            }
            return@Column
        }
        hits?.let { found ->
            if (found.isEmpty()) EmptyState(stringResource(if (searching) R.string.search_going else R.string.search_none))
            found.take(60).forEachIndexed { index, hit ->
                ListRow(
                    hit.record.title,
                    subtitle = hit.line ?: recordDetail(hit.record),
                    meta = ago(hit.record.lastUsed),
                    divider = index < found.size - 1,
                    onHold = hold(hit.record.id),
                ) { Attention.open(context, hit.record.id) }
            }
            Helper(stringResource(if (searching && found.isNotEmpty()) R.string.search_going else R.string.search_helper), Modifier.padding(horizontal = m.gutter, vertical = 12.dp))
            return@Column
        }

        if (Chats.list.isNotEmpty()) {
            Eyebrow(stringResource(R.string.chat_open), count = Chats.list.size)
            TalkRows(Chats.list) { peeking = it }
            Spacer(Modifier.height(m.sectionGap))
        }
        if (running.isNotEmpty()) {
            Eyebrow(stringResource(R.string.home_running), count = running.size)
            running.forEachIndexed { index, session ->
                EndableRow(session) {
                    ListRow(
                        session.title,
                        subtitle = session.detail,
                        meta = lasting(session.startedAt),
                        divider = index < running.size - 1,
                        leading = { StatusDot(c.success) },
                        onHold = hold(session.recordId),
                    ) { Nav.open(session) }
                }
            }
            Spacer(Modifier.height(m.sectionGap))
        }
        if (stopped.isNotEmpty()) {
            Eyebrow(stringResource(R.string.chat_stopped), count = stopped.size)
            stopped.forEachIndexed { index, session ->
                EndableRow(session) {
                    ListRow(
                        session.title,
                        subtitle = session.detail,
                        divider = index < stopped.size - 1,
                        leading = { StatusDot(c.text2) },
                        onHold = hold(session.recordId),
                    ) { Nav.open(session) }
                }
            }
            Spacer(Modifier.height(m.sectionGap))
        }
        if (earlier.isNotEmpty()) {
            Eyebrow(stringResource(R.string.chat_history))
            earlier.forEachIndexed { index, record ->
                ForgettableRow(record) {
                    ListRow(
                        record.title,
                        subtitle = recordDetail(record),
                        meta = ago(record.lastUsed),
                        divider = index < earlier.size - 1,
                        onHold = hold(record.id),
                    ) { openRecord(context, record) }
                }
            }
            if (all.size > shown) {
                GhostButton(
                    stringResource(R.string.chat_older, all.size - shown),
                    Modifier.fillMaxWidth().padding(horizontal = m.gutter, vertical = 12.dp),
                ) { shown += 3 * PAGE }
            }
        }
        Spacer(Modifier.height(28.dp))
    }

    if (creating) {
        NewChatSheet(null, onDismiss = { creating = false }) { target ->
            creating = false
            startChat(context, host, target, "", untitled)
        }
    }
}

@Composable
fun NewChatSheet(project: Project?, onDismiss: () -> Unit, onStart: (ChatTarget) -> Unit) {
    val target = remember { ChatTarget(project) }
    Sheet(stringResource(R.string.chat_new), onDismiss) {
        TargetPickers(target, Modifier.fillMaxWidth().padding(horizontal = 16.dp), stacked = true)
        PrimaryButton(
            stringResource(R.string.action_start),
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 20.dp),
            icon = Icons.Play,
            enabled = target.account != null,
        ) { onStart(target) }
    }
}
