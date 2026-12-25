package dev.argos.spike

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.Role as A11yRole

/**
 * A conversation in chat form: what was said, a box to say more, nothing else.
 * The CLI answers behind it, one run per message.
 */
@Composable
fun TalkScreen(talk: Talk) {
    val c = LocalArgos.current
    val context = LocalContext.current
    var draft by rememberSaveable(talk.id) { mutableStateOf("") }
    // The files of the next message, already in the project: their paths there.
    var files by rememberSaveable(talk.id) { mutableStateOf(arrayListOf<String>()) }
    var copying by remember { mutableStateOf(0) }
    var unread by remember { mutableStateOf(0) }
    fun bring(picked: List<android.net.Uri>) {
        copying++
        unread = 0
        Attachments.bringIn(context, picked, talk.project.path) { paths, failed ->
            copying--
            unread = failed
            files = ArrayList(files + paths)
        }
    }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    val state = rememberLazyListState()
    val last = talk.messages.lastOrNull()

    // Follows the answer as it grows.
    LaunchedEffect(talk.messages.size, last?.text?.length, talk.busy, talk.asks.size, talk.queue.size) {
        val count = state.layoutInfo.totalItemsCount.coerceAtLeast(talk.messages.size)
        if (count > 0) state.scrollToItem(count - 1, Int.MAX_VALUE / 2)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg0)
            .safeDrawingPadding(),
    ) {
        TopBar(talk.title, onBack = { Nav.pop() }, chip = talk.project.name) {
            IconBtn(Icons.More, stringResource(R.string.action_more)) { menu = true }
        }

        if (talk.messages.isEmpty() && !talk.busy) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
                    Icon(Icons.of(talk.account.cli), null, tint = c.text2, modifier = Modifier.size(28.dp))
                    Text(
                        talk.detail,
                        color = c.text2,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                state = state,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                itemsIndexed(talk.messages) { _, message -> Bubble(message, talk.project.path) }
                items(talk.asks, key = { it.id }) { AskCard(talk, it) }
                itemsIndexed(talk.queue) { index, text -> Waiting(text) { Chats.unqueue(context, talk, index) } }
                item {
                    if (!talk.busy && talk.queue.isNotEmpty()) {
                        GhostButton(stringResource(R.string.talk_send_waiting), Modifier.padding(bottom = 8.dp), icon = Icons.Send) {
                            Chats.send(context, talk, talk.queue.removeAt(0))
                        }
                    }
                    when {
                        talk.busy && talk.asks.isEmpty() -> Text(
                            stringResource(R.string.talk_working),
                            color = c.text2,
                            fontSize = 13.sp,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        // Cut short or failed: the same message again, or put right first.
                        !talk.busy && (last?.role == Role.Error || last?.role == Role.User || talk.stopped) -> Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            GhostButton(stringResource(R.string.talk_again), icon = Icons.Refresh) { Chats.again(context, talk) }
                            GhostButton(stringResource(R.string.talk_edit)) {
                                draft = talk.messages.lastOrNull { it.role == Role.User }?.text.orEmpty()
                            }
                        }

                    }
                }
            }
        }
        Hairline()

        if (files.isNotEmpty() || copying > 0 || unread > 0) {
            Column(Modifier.fillMaxWidth().background(c.bg1).padding(start = 8.dp, end = 8.dp, top = 8.dp)) {
                FileChips(files.map { it.substringAfterLast('/') }) { index ->
                    files = ArrayList(files.filterIndexed { at, _ -> at != index })
                }
                if (copying > 0) Helper(stringResource(R.string.attach_copying))
                if (unread > 0) Helper(stringResource(R.string.attach_failed, unread))
            }
        }
        UsageNotice(talk.account, Modifier.fillMaxWidth().background(c.bg1).padding(horizontal = 12.dp))
        ChoiceBar(talk, Modifier.background(c.bg1).padding(start = 8.dp, end = 8.dp, top = 8.dp))
        Row(
            Modifier.fillMaxWidth().background(c.bg1).padding(8.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AddButton(::bring) { draft = if (draft.isBlank()) it else draft.trimEnd() + " " + it }
            TextInput(
                draft, { draft = it }, stringResource(R.string.composer_hint),
                Modifier.weight(1f), singleLine = false, minHeight = 46.dp, maxHeight = 132.dp,
            )
            val stop = stringResource(R.string.talk_stop)
            val send = stringResource(R.string.talk_send)
            // While an answer arrives the button stops it, until something is written: that is sent when its turn comes.
            val stops = talk.busy && draft.isBlank() && files.isEmpty()
            Box(
                Modifier
                    .size(46.dp)
                    .clip(ControlShape)
                    .background(if (stops) c.bg3 else c.accent)
                    .clickable(role = A11yRole.Button) {
                        if (stops) {
                            Chats.stop(talk)
                        } else if ((draft.isNotBlank() || files.isNotEmpty()) && copying == 0) {
                            Chats.send(context, talk, Attachments.message(draft, files))
                            draft = ""
                            files = arrayListOf()
                            unread = 0
                        }
                    }
                    .semantics { contentDescription = if (stops) stop else send },
                contentAlignment = Alignment.Center,
            ) {
                if (stops) {
                    Box(Modifier.size(14.dp).background(c.text0, ChipShape))
                } else {
                    Icon(Icons.Send, null, tint = c.onAccent, modifier = Modifier.size(20.dp))
                }
            }
        }
    }

    if (menu) {
        Sheet(talk.title, onDismiss = { menu = false }) {
            MenuRow(stringResource(R.string.files_title)) {
                menu = false
                Nav.push(Route.Files(talk.project.id))
            }
            MenuRow(stringResource(R.string.changes_title)) {
                menu = false
                Nav.push(Route.Changes(talk.project.id))
            }
            MenuRow(stringResource(R.string.action_rename)) {
                menu = false
                renaming = true
            }
            if (!talk.busy) {
                MenuRow(stringResource(R.string.talk_to_terminal)) {
                    menu = false
                    val record = History.list.firstOrNull { it.id == talk.id }
                    if (record != null) {
                        Chats.close(context, talk)
                        Nav.pop()
                        Sessions.resume(context, record.copy(chat = false, conversation = talk.thread))?.let { Nav.open(it) }
                    }
                }
            }
            MenuRow(stringResource(R.string.talk_close)) {
                menu = false
                Chats.close(context, talk)
                Nav.pop()
            }
        }
    }
    if (renaming) {
        RenameSheet(stringResource(R.string.action_rename), talk.title, onDismiss = { renaming = false }) {
            Chats.rename(context, talk, it)
            renaming = false
        }
    }
}

/** A message that waits for the answer in progress to end. */
@Composable
private fun Waiting(text: String, onRemove: () -> Unit) {
    val c = LocalArgos.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Icons.Close, stringResource(R.string.talk_unqueue), tint = c.text2, onClick = onRemove)
        Column(Modifier.widthIn(max = 280.dp).border(1.dp, c.border, SurfaceShape).padding(horizontal = 12.dp, vertical = 9.dp)) {
            Text(text, color = c.text1, fontSize = 15.sp, lineHeight = 21.sp)
            Helper(stringResource(R.string.talk_waiting), Modifier.padding(top = 3.dp))
        }
    }
}

@Composable
private fun Bubble(message: Msg, folder: String) {
    val c = LocalArgos.current
    when (message.role) {
        Role.User -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            SelectionContainer {
                Text(
                    message.text,
                    color = c.text0,
                    fontSize = 15.sp,
                    lineHeight = 21.sp,
                    modifier = Modifier
                        .widthIn(max = 300.dp)
                        .background(c.bg2, SurfaceShape)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                )
            }
        }
        Role.Assistant -> SelectionContainer {
            MarkdownText(message.text, folder)
        }
        Role.Tool -> Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Tool, null, tint = c.text2, modifier = Modifier.size(13.dp))
            Text(
                message.text,
                color = c.text2,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        Role.Note -> Block(kind = BlockKind.Warn) {
            Text(stringResource(R.string.talk_denied), color = c.text1, fontSize = 13.sp, lineHeight = 19.sp)
        }
        Role.Fresh -> Block(kind = BlockKind.Warn) {
            Text(stringResource(R.string.talk_fresh), color = c.text1, fontSize = 13.sp, lineHeight = 19.sp)
        }
        Role.Error -> Block(kind = BlockKind.Error) {
            SelectionContainer {
                Text(message.text, color = c.text1, fontSize = 13.sp, lineHeight = 19.sp)
            }
        }
    }
}
