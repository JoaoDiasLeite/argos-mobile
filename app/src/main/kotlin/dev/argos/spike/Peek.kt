package dev.argos.spike

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.semantics.Role as A11yRole

/** The words the user files a chat under. */
object Tags {
    private const val MOST = 8
    private const val LENGTH = 24

    /** What was typed, as tags: apart at commas, without "#", each once whatever its capitals. */
    fun read(text: String): List<String> = clean(text.split(',', '\n'))

    fun clean(tags: List<String>): List<String> = tags
        .map { tag -> tag.filter { !it.isISOControl() && it != ',' }.trim().trimStart('#').trim().take(LENGTH).trim() }
        .filter { it.isNotEmpty() }
        .distinctBy(Search::plain)
        .take(MOST)

    /** Every tag in use, the most used first. */
    fun all(records: List<ChatRecord>): List<String> = records.flatMap { it.tags }
        .groupBy(Search::plain).values
        .sortedWith(compareBy({ -it.size }, { Search.plain(it.first()) }))
        .map { it.first() }

    fun has(record: ChatRecord, tag: String): Boolean = record.tags.any { Search.plain(it) == Search.plain(tag) }
}

/** Tags to choose among, in one line that scrolls. */
@Composable
fun TagRow(tags: List<String>, chosen: (String) -> Boolean, modifier: Modifier = Modifier, onToggle: (String) -> Unit) {
    val c = LocalArgos.current
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        tags.forEach { tag ->
            val on = chosen(tag)
            Box(
                Modifier
                    .heightIn(min = 36.dp)
                    .clip(ControlShape)
                    .background(if (on) c.bg2 else Color.Transparent)
                    .border(1.dp, if (on) c.accent else c.border, ControlShape)
                    .toggleable(value = on, role = A11yRole.Checkbox) { onToggle(tag) }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) { Text(tag, color = if (on) c.text0 else c.text1, fontSize = 13.sp, maxLines = 1) }
        }
    }
}

/** The end of what was said in a terminal, as its CLI keeps it. */
private fun lastOf(record: ChatRecord): List<Pair<Role, String>> {
    val last = ArrayDeque<Pair<Role, String>>()
    Conversations.source(record)?.let { source ->
        Transcripts.read(source) { role, text ->
            if (role == Role.User || role == Role.Assistant) last.addLast(role to text)
            if (last.size > 8) last.removeFirst()
            true
        }
    }
    return last.toList()
}

/** A chat seen without opening it: where it was left, its tags, and what can be done with it. */
@Composable
fun PeekSheet(id: String, onDismiss: () -> Unit) {
    val c = LocalArgos.current
    val context = LocalContext.current
    val record = History.list.firstOrNull { it.id == id }
    if (record == null) {
        LaunchedEffect(id) { onDismiss() }
        return
    }
    var tagging by remember { mutableStateOf(false) }
    var last by remember(id) { mutableStateOf<List<Pair<Role, String>>?>(null) }
    LaunchedEffect(id) {
        val open = Chats.byId(id)?.messages?.map { it.role to it.text }
        val all = open ?: withContext(Dispatchers.IO) { if (record.chat) Chats.copy(context, id)?.messages else lastOf(record) }
        last = all.orEmpty().filter { (role, text) -> text.isNotBlank() && (role == Role.User || role == Role.Assistant) }.takeLast(4)
    }

    if (tagging) {
        TagSheet(record) { tagging = false }
        return
    }
    Sheet(record.title, onDismiss) {
        Text(
            recordDetail(record) + " · " + ago(record.lastUsed),
            color = c.text2,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!record.chat && last?.isEmpty() == true) Helper(stringResource(R.string.peek_terminal))
            last?.forEach { (role, text) ->
                Column {
                    Text(
                        if (role == Role.User) stringResource(R.string.peek_you) else Cli.byId(record.cliId)?.label.orEmpty(),
                        color = c.text2,
                        fontSize = 12.sp,
                    )
                    Text(styled(text.trim()), color = c.text0, fontSize = 14.sp, lineHeight = 20.sp, maxLines = 6, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (record.tags.isNotEmpty()) {
            Helper(record.tags.joinToString(" · "), Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GhostButton(stringResource(R.string.tags_title), Modifier.weight(1f)) { tagging = true }
            PrimaryButton(stringResource(R.string.peek_open), Modifier.weight(1f), compact = true) {
                onDismiss()
                Attention.open(context, id)
            }
        }
    }
}

/** The tags of a chat: those in use to tap, and new ones to write. */
@Composable
private fun TagSheet(record: ChatRecord, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var chosen by remember { mutableStateOf(record.tags) }
    var text by remember { mutableStateOf("") }
    val known = Tags.clean(record.tags) + Tags.all(History.list).filter { !Tags.has(record, it) }
    Sheet(stringResource(R.string.tags_title), onDismiss) {
        if (known.isNotEmpty()) {
            TagRow(known, { tag -> chosen.any { Search.plain(it) == Search.plain(tag) } }, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) { tag ->
                val without = chosen.filter { Search.plain(it) != Search.plain(tag) }
                chosen = if (without.size < chosen.size) without else chosen + tag
            }
        }
        TextInput(text, { text = it }, stringResource(R.string.tags_hint), Modifier.fillMaxWidth().padding(horizontal = 16.dp), capitalize = false)
        PrimaryButton(
            stringResource(R.string.action_save),
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp),
        ) {
            History.tag(context, record.id, chosen + Tags.read(text))
            onDismiss()
        }
    }
}
