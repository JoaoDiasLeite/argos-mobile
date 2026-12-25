package dev.argos.spike

import android.content.Context
import java.text.Normalizer

/** Looks for words in the names of the chats and in the copies kept of the conversations. */
object Search {
    class Hit(val record: ChatRecord, val line: String?)

    /** Without accents or capitals, letter for letter, so that a place in one text is the same in the other. */
    internal fun plain(text: String): String = buildString(text.length) {
        for (char in text) {
            append(if (char.code < 128) char.lowercaseChar() else Normalizer.normalize(char.toString(), Normalizer.Form.NFD)[0].lowercaseChar())
        }
    }

    /** The words around the first place where [wanted], already plain, is; null where it is not. */
    internal fun around(text: String, wanted: String): String? {
        val at = plain(text).indexOf(wanted)
        if (at < 0) return null
        val from = (at - 30).coerceAtLeast(0)
        val to = (at + wanted.length + 70).coerceAtMost(text.length)
        return (if (from > 0) "…" else "") + text.substring(from, to).replace(Regex("\\s+"), " ").trim() + if (to < text.length) "…" else ""
    }

    /** The newest first. Off the main thread. */
    fun run(ctx: Context, records: List<ChatRecord>, query: String): List<Hit> {
        val wanted = plain(query.trim())
        if (wanted.length < 2) return emptyList()
        return records.mapNotNull { record ->
            val line = if (record.chat) Chats.copy(ctx, record.id)?.messages?.asReversed()?.firstNotNullOfOrNull { around(it.second, wanted) } else null
            val named = wanted in plain(record.title) || record.tags.any { wanted.trimStart('#') in plain(it) }
            if (line != null || named) Hit(record, line) else null
        }
    }
}
