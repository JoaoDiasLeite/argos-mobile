package dev.argos.spike

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/**
 * What a text file says, and how it is written: its line ends and the mark some
 * programs put at its start. A change to the text then changes nothing else in
 * the file. In [text] a line ends in \n alone, unless the file mixes the two
 * kinds of end: then it is left as it is.
 */
class PlainText(val text: String, private val crlf: Boolean = false, private val bom: Boolean = false) {
    /** The bytes of [changed], written as this file is. */
    fun bytes(changed: String): ByteArray {
        // What is pasted may bring ends of its own.
        val lines = if (crlf) changed.replace("\r\n", "\n").replace("\n", "\r\n") else changed
        return (if (bom) BOM + lines else lines).toByteArray(Charsets.UTF_8)
    }

    fun with(changed: String) = PlainText(changed, crlf, bom)

    /** The whole text is laid out again at each letter, so a long one is only read. */
    val editable: Boolean by lazy(LazyThreadSafetyMode.NONE) {
        text.length <= MOST && text.count { it == '\n' } < MOST_LINES && text.lineSequence().all { it.length <= LONGEST_LINE }
    }

    companion object {
        private const val BOM = "\uFEFF"
        const val MOST = 100_000
        const val MOST_LINES = 4_000
        const val LONGEST_LINE = 5_000

        /** As git tells them apart: what is not text has a zero near its start. */
        fun isBinary(bytes: ByteArray): Boolean = (0 until minOf(bytes.size, 8000)).any { bytes[it] == 0.toByte() }

        /** Null for what is not text in UTF-8: written back, it would not be the same. */
        fun read(bytes: ByteArray): PlainText? {
            if (isBinary(bytes)) return null
            val all = try {
                Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            } catch (_: CharacterCodingException) {
                return null
            }
            val bom = all.startsWith(BOM)
            val text = all.removePrefix(BOM)
            val ends = text.count { it == '\n' }
            val crlf = ends > 0 && text.indices.all { text[it] != '\n' || (it > 0 && text[it - 1] == '\r') }
            return PlainText(if (crlf) text.replace("\r\n", "\n") else text, crlf, bom)
        }

        /** Where each [wanted] begins, whatever its capitals. */
        fun find(text: String, wanted: String): List<Int> {
            if (wanted.isEmpty()) return emptyList()
            val found = mutableListOf<Int>()
            var at = text.indexOf(wanted, 0, ignoreCase = true)
            while (at >= 0) {
                found += at
                at = text.indexOf(wanted, at + wanted.length, ignoreCase = true)
            }
            return found
        }

        /** The blanks the line that ends at [end] begins with, for the next one to begin with too. */
        fun indent(text: CharSequence, end: Int): String {
            var from = end
            while (from > 0 && text[from - 1] != '\n') from--
            var to = from
            while (to < end && (text[to] == ' ' || text[to] == '\t')) to++
            return text.subSequence(from, to).toString()
        }

        /** What one step to the right is in this file: a tab, or as many spaces as its lines begin with. */
        fun step(text: String): String {
            var spaces = 0
            for (line in text.lineSequence().take(2000)) {
                if (line.startsWith('\t')) return "\t"
                val blanks = line.indexOfFirst { it != ' ' }
                if (blanks in 2..8 && (spaces == 0 || blanks < spaces)) spaces = blanks
            }
            return " ".repeat(if (spaces == 0) 4 else spaces)
        }

        /** Where the line [number] begins, counted from 0. */
        fun lineStart(text: String, number: Int): Int {
            var at = 0
            repeat(number) {
                val end = text.indexOf('\n', at)
                if (end < 0) return at
                at = end + 1
            }
            return at
        }
    }
}
