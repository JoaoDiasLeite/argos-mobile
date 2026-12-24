package dev.argos.spike

import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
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
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    val state = rememberLazyListState()
    val last = talk.messages.lastOrNull()

    // Follows the answer as it grows.
    LaunchedEffect(talk.messages.size, last?.text?.length, talk.busy) {
        val count = talk.messages.size + if (talk.busy) 1 else 0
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
                itemsIndexed(talk.messages) { _, message -> Bubble(message) }
                if (talk.busy) {
                    item {
                        Text(
                            stringResource(R.string.talk_working),
                            color = c.text2,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }
        Hairline()

        Row(
            Modifier.fillMaxWidth().background(c.bg1).padding(8.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextInput(
                draft, { draft = it }, stringResource(R.string.composer_hint),
                Modifier.weight(1f), singleLine = false, minHeight = 46.dp, maxHeight = 132.dp,
            )
            val stop = stringResource(R.string.talk_stop)
            val send = stringResource(R.string.talk_send)
            Box(
                Modifier
                    .size(46.dp)
                    .clip(ControlShape)
                    .background(if (talk.busy) c.bg3 else c.accent)
                    .clickable(role = A11yRole.Button) {
                        if (talk.busy) {
                            Chats.stop(talk)
                        } else if (draft.isNotBlank()) {
                            Chats.send(context, talk, draft)
                            draft = ""
                        }
                    }
                    .semantics { contentDescription = if (talk.busy) stop else send },
                contentAlignment = Alignment.Center,
            ) {
                if (talk.busy) {
                    Box(Modifier.size(14.dp).background(c.text0, ChipShape))
                } else {
                    Icon(Icons.Send, null, tint = c.onAccent, modifier = Modifier.size(20.dp))
                }
            }
        }
    }

    if (menu) {
        Sheet(talk.title, onDismiss = { menu = false }) {
            SettingRow(stringResource(R.string.talk_can_edit), hint = stringResource(R.string.talk_can_edit_hint)) {
                Toggle(talk.canEdit, stringResource(R.string.talk_can_edit)) { talk.canEdit = it }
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
                        Sessions.resume(context, record.copy(chat = false))?.let { Nav.open(it) }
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

@Composable
private fun Bubble(message: Msg) {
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
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Odd pieces sit between ``` fences: code, drawn as the terminal would.
                message.text.split("```").forEachIndexed { index, piece ->
                    if (index % 2 == 1) {
                        Text(
                            piece.substringAfter('\n', piece).trimEnd(),
                            color = TerminalColors.foreground,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(TerminalColors.background, SurfaceShape)
                                .padding(10.dp),
                        )
                    } else if (piece.isNotBlank()) {
                        Text(inline(piece.trim('\n'), c.bg2), color = c.text0, fontSize = 15.sp, lineHeight = 22.sp)
                    }
                }
            }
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

/** The little Markdown an answer leans on: **bold** and `code`. The rest stays as written. */
private fun inline(text: String, codeBackground: Color): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        if (text.startsWith("**", i)) {
            val end = text.indexOf("**", i + 2)
            if (end > i + 2 && '\n' !in text.substring(i, end)) {
                withStyle(SpanStyle(fontWeight = Bold)) { append(text.substring(i + 2, end)) }
                i = end + 2
                continue
            }
        } else if (text[i] == '`') {
            val end = text.indexOf('`', i + 1)
            if (end > i + 1 && '\n' !in text.substring(i, end)) {
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground, fontSize = 13.sp)) {
                    append(text.substring(i + 1, end))
                }
                i = end + 1
                continue
            }
        }
        append(text[i])
        i++
    }
}
