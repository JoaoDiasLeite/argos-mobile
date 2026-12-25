package dev.argos.spike

/**
 * The Markdown of an answer, taken apart for the screen: what the CLIs do write,
 * not the whole of the language. What is not recognised stays as it was written, and
 * a text cut anywhere, as one that is still arriving is, reads as far as it goes.
 */
object Markdown {
    sealed interface Block {
        data class Paragraph(val text: String) : Block
        data class Heading(val level: Int, val text: String) : Block
        data class Item(val depth: Int, val mark: String, val text: String) : Block
        data class Quote(val text: String) : Block
        data class Code(val language: String, val text: String) : Block

        /** Drawn as text of one width: its columns are made even here. */
        data class Table(val text: String) : Block

        /** A file of the project, on a line of its own. One of the web is a link instead. */
        data class Picture(val label: String, val target: String) : Block
        data object Rule : Block
    }

    /** A run of text of one look. [link] is a web address, never anything else. */
    data class Span(
        val text: String,
        val bold: Boolean = false,
        val italic: Boolean = false,
        val code: Boolean = false,
        val link: String? = null,
    )

    private val FENCE = Regex("^\\s*(`{3,}|~{3,})\\s*([^`]*)$")
    private val HEADING = Regex("^ {0,3}(#{1,6})\\s+(.*?)\\s*#*\\s*$")
    private val RULE = Regex("^ {0,3}(-{3,}|\\*{3,}|_{3,})\\s*$")
    private val ITEM = Regex("^(\\s*)([-*+]|\\d{1,9}[.)])\\s+(.*)$")
    private val QUOTE = Regex("^ {0,3}>\\s?(.*)$")
    private val PICTURE = Regex("^\\s*!\\[([^\\]\\n]*)]\\(\\s*(<[^>\\n]+>|[^)\\s]+)(?:\\s+[\"'][^\\n]*)?\\s*\\)\\s*$")
    private val TABLE_LINE = Regex("^\\s*\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)*\\|?\\s*$")

    private val PICTURE_HERE = Regex("!\\[[^\\]\\n]+]\\([^)\\n]+\\)")

    fun blocks(text: String): List<Block> {
        val out = mutableListOf<Block>()
        val lines = text.replace("\r\n", "\n").split('\n')
        val open = StringBuilder()
        // The indentation of the lists around the line being read, outermost first.
        val depths = ArrayDeque<Int>()

        fun end() {
            if (open.isNotBlank()) out += Block.Paragraph(open.toString().trim('\n'))
            open.setLength(0)
        }

        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val fence = FENCE.find(line)
            val heading = HEADING.find(line)
            val item = ITEM.find(line)
            val quote = QUOTE.find(line)
            val picture = PICTURE.find(line)?.takeIf { !web(it.groupValues[2]) }
            when {
                fence != null -> {
                    end()
                    val mark = fence.groupValues[1]
                    val indent = line.length - line.trimStart().length
                    val code = mutableListOf<String>()
                    i++
                    while (i < lines.size && !closes(lines[i], mark)) {
                        val own = lines[i].length - lines[i].trimStart().length
                        code += lines[i].drop(minOf(indent, own))
                        i++
                    }
                    out += Block.Code(fence.groupValues[2].trim().substringBefore(' '), code.joinToString("\n").trimEnd())
                }
                heading != null -> {
                    end()
                    depths.clear()
                    out += Block.Heading(heading.groupValues[1].length, heading.groupValues[2])
                }
                picture != null -> {
                    end()
                    out += Block.Picture(picture.groupValues[1].trim(), picture.groupValues[2].trim('<', '>'))
                }
                RULE.matches(line) -> {
                    end()
                    depths.clear()
                    out += Block.Rule
                }
                '|' in line && i + 1 < lines.size && '|' in lines[i + 1] && TABLE_LINE.matches(lines[i + 1]) -> {
                    end()
                    val rows = mutableListOf(cells(line))
                    i += 2
                    while (i < lines.size && '|' in lines[i]) rows += cells(lines[i++])
                    out += Block.Table(even(rows))
                    i--
                }
                item != null -> {
                    end()
                    val indent = item.groupValues[1].replace("\t", "    ").length
                    while (depths.isNotEmpty() && depths.last() > indent) depths.removeLast()
                    if (depths.isEmpty() || depths.last() < indent) depths.addLast(indent)
                    val mark = item.groupValues[2].let { if (it[0].isDigit()) it else "•" }
                    out += Block.Item(depths.size - 1, mark, item.groupValues[3])
                }
                quote != null -> {
                    end()
                    val said = mutableListOf<String>()
                    while (i < lines.size) {
                        said += (QUOTE.find(lines[i]) ?: break).groupValues[1]
                        i++
                    }
                    out += Block.Quote(said.joinToString("\n"))
                    i--
                }
                line.isBlank() -> end()
                // A line set in under an item goes on with it.
                open.isEmpty() && line.startsWith("  ") && out.lastOrNull() is Block.Item -> {
                    val last = out.removeAt(out.size - 1) as Block.Item
                    out += last.copy(text = (last.text + "\n" + line.trim()).trim('\n'))
                }
                else -> {
                    if (!line.startsWith("  ")) depths.clear()
                    open.append(line).append('\n')
                }
            }
            i++
        }
        end()
        return out
    }

    private fun closes(line: String, mark: String): Boolean {
        val text = line.trim()
        return text.length >= mark.length && text.all { it == mark[0] }
    }

    private fun cells(line: String): List<String> =
        line.trim().removePrefix("|").removeSuffix("|").replace("\\|", "\u0000").split('|')
            .map { cell -> spans(cell.trim().replace('\u0000', '|')).joinToString("") { it.text } }

    private fun even(rows: List<List<String>>): String {
        val wide = IntArray(rows.maxOf { it.size }) { column -> rows.maxOf { it.getOrElse(column) { "" }.length } }
        fun row(cells: List<String>) = wide.indices.joinToString("  ") { cells.getOrElse(it) { "" }.padEnd(wide[it]) }.trimEnd()
        return (listOf(row(rows.first()), wide.joinToString("  ") { "─".repeat(it) }) + rows.drop(1).map(::row)).joinToString("\n")
    }

    fun spans(text: String): List<Span> {
        val out = mutableListOf<Span>()
        read(text, Span(""), out)
        // Neighbours of one look are one run.
        return out.fold(mutableListOf()) { runs, span ->
            val last = runs.lastOrNull()
            if (last != null && last.copy(text = "") == span.copy(text = "")) {
                runs[runs.size - 1] = last.copy(text = last.text + span.text)
            } else if (span.text.isNotEmpty()) {
                runs += span
            }
            runs
        }
    }

    private fun read(text: String, look: Span, out: MutableList<Span>) {
        val plain = StringBuilder()
        fun flush() {
            if (plain.isNotEmpty()) out += look.copy(text = plain.toString())
            plain.setLength(0)
        }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val before = text.getOrNull(i - 1)
            when {
                c == '\\' && text.getOrNull(i + 1)?.let { it in "\\`*_[]()#+-.!|>~" } == true -> {
                    plain.append(text[i + 1])
                    i += 2
                    continue
                }
                c == '`' -> {
                    val mark = text.substring(i).takeWhile { it == '`' }
                    val end = text.indexOf(mark, i + mark.length)
                    if (end > i + mark.length) {
                        flush()
                        val code = text.substring(i + mark.length, end)
                        out += look.copy(text = if (mark.length > 1) code.trim() else code, code = true)
                        i = end + mark.length
                        continue
                    }
                }
                c == '*' || c == '_' -> {
                    val double = text.getOrNull(i + 1) == c
                    val mark = if (double) "$c$c" else "$c"
                    val end = close(text, i + mark.length, mark)
                    val opens = before == null || !before.isLetterOrDigit() || (double && c == '*')
                    if (opens && end > 0) {
                        flush()
                        val inside = if (double) look.copy(bold = true) else look.copy(italic = true)
                        read(text.substring(i + mark.length, end), inside, out)
                        i = end + mark.length
                        continue
                    }
                }
                // A picture in the middle of a text, or of the web: its name, as a link where there is one to follow.
                c == '!' && look.link == null && PICTURE_HERE.matchesAt(text, i) -> {
                    i++
                    continue
                }
                c == '[' && look.link == null -> {
                    val middle = text.indexOf("](", i)
                    val end = if (middle > 0) text.indexOf(')', middle) else -1
                    val label = if (middle > 0) text.substring(i + 1, middle) else ""
                    if (end > 0 && label.isNotBlank() && '\n' !in text.substring(i, end) && '[' !in label) {
                        flush()
                        val target = text.substring(middle + 2, end).trim().substringBefore(' ')
                        if (web(target)) {
                            read(label, look.copy(link = target), out)
                        } else {
                            // A file of the project, usually: named, as there is nothing to open it with here.
                            read(label, look, out)
                            if (target.isNotEmpty() && target !in label) out += look.copy(text = " ($target)")
                        }
                        i = end + 1
                        continue
                    }
                }
                c == 'h' && look.link == null && (before == null || !before.isLetterOrDigit()) && web(text.substring(i, minOf(i + 9, text.length))) -> {
                    var url = text.substring(i).takeWhile { !it.isWhitespace() && it !in "<>\"`" }
                    while (url.last() in ".,;:!?'*_" || (url.last() == ')' && url.count { it == ')' } > url.count { it == '(' })) url = url.dropLast(1)
                    flush()
                    out += look.copy(text = url, link = url)
                    i += url.length
                    continue
                }
            }
            plain.append(c)
            i++
        }
        flush()
    }

    private fun web(address: String): Boolean =
        (address.startsWith("https://") && address.length > 8) || (address.startsWith("http://") && address.length > 7)

    /** Where the emphasis opened before [from] ends, or -1: marks hold a text without blanks at its ends. */
    private fun close(text: String, from: Int, mark: String): Int {
        if (from >= text.length || text[from].isWhitespace()) return -1
        var at = text.indexOf(mark, from + 1)
        while (at > 0) {
            val after = text.getOrNull(at + mark.length)
            // "__init__.py" is a name, not a bold word before a full stop.
            val name = mark[0] == '_' && after == '.' && text.getOrNull(at + mark.length + 1)?.isLetterOrDigit() == true
            val word = name || (after != null && after.isLetterOrDigit())
            // A single mark is not half of a double one.
            val half = mark.length == 1 && (after == mark[0] || text[at - 1] == mark[0])
            if (!text[at - 1].isWhitespace() && !half && !(word && (mark.length == 1 || mark[0] == '_'))) {
                return if ("\n\n" in text.substring(from, at)) -1 else at
            }
            at = text.indexOf(mark, at + if (half) 2 else 1)
        }
        return -1
    }
}
