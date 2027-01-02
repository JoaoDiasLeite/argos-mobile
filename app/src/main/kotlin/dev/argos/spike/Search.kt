package dev.argos.spike

import android.content.Context
import java.text.Normalizer

/**
 * Looks for words in the names of the chats, in the copies kept of the conversations and in
 * what the CLIs keep of what was said in their terminals.
 */
object Search {
    class Hit(val record: ChatRecord, val line: String?)

    /** Without accents or capitals, letter for letter, so that a place in one text is the same in the other. */
    internal fun plain(text: String): String = buildString(text.length) {
        for (char in text) {
            append(plain(char))
        }
    }

    private fun bare(char: Char): Char = Normalizer.normalize(char.toString(), Normalizer.Form.NFD)[0].lowercaseChar()

    /** The letters of Europe, which a long file has by the thousand. */
    private val LETTERS = CharArray(0x250) { bare(it.toChar()) }

    private fun plain(char: Char): Char = if (char.code < LETTERS.size) LETTERS[char.code] else bare(char)

    /** Whether [wanted], already plain, is in [text], without making a copy of a text that may be long. */
    internal fun has(text: String, wanted: String): Boolean {
        val first = wanted[0]
        for (at in 0..text.length - wanted.length) {
            if (plain(text[at]) != first) continue
            var n = 1
            while (n < wanted.length && plain(text[at + n]) == wanted[n]) n++
            if (n == wanted.length) return true
        }
        return false
    }

    /** The words around the first place where [wanted], already plain, is; null where it is not. */
    internal fun around(text: String, wanted: String): String? {
        val at = plain(text).indexOf(wanted)
        if (at < 0) return null
        val from = (at - 30).coerceAtLeast(0)
        val to = (at + wanted.length + 70).coerceAtMost(text.length)
        return (if (from > 0) "…" else "") + text.substring(from, to).replace(Regex("\\s+"), " ").trim() + if (to < text.length) "…" else ""
    }

    /** The newest first. [terminals] says whether what was said there is read too, which takes longer. Off the main thread. */
    fun run(ctx: Context, records: List<ChatRecord>, query: String, terminals: Boolean, going: () -> Boolean): List<Hit> {
        val wanted = plain(query.trim())
        if (wanted.length < 2) return emptyList()
        return records.mapNotNull { record ->
            if (!going()) return emptyList()
            val line = when {
                record.chat -> Chats.copy(ctx, record.id)?.messages?.asReversed()?.firstNotNullOfOrNull { around(it.second, wanted) }
                terminals -> Conversations.source(record)?.let { said(it, wanted, going) }
                else -> null
            }
            val named = wanted in plain(record.title) || record.tags.any { wanted.trimStart('#') in plain(it) }
            if (line != null || named) Hit(record, line) else null
        }
    }

    /** The last place where it was said. */
    internal fun said(source: Transcripts.Source, wanted: String, going: () -> Boolean): String? {
        var line: String? = null
        Transcripts.read(source, wanted) { _, text ->
            around(text, wanted)?.let { line = it }
            going()
        }
        return line
    }
}
