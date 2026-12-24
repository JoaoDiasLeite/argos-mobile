package dev.argos.spike

import dev.argos.spike.Markdown.Block
import dev.argos.spike.Markdown.Span
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownTest {
    private fun blocks(vararg lines: String) = Markdown.blocks(lines.joinToString("\n"))

    @Test
    fun takesAnAnswerApart() {
        assertEquals(
            listOf(
                Block.Heading(2, "Título"), Block.Paragraph("um\ndois"), Block.Rule, Block.Quote("a\nb"), Block.Paragraph("fim"),
            ),
            blocks("## Título", "um", "dois", "", "---", "> a", "> b", "fim"),
        )
        assertEquals(listOf(Block.Quote("a")), blocks("> a"))
        assertEquals(listOf(Block.Quote("a"), Block.Item(0, "•", "b")), blocks("> a", "- b"))
        assertEquals(emptyList<Block>(), blocks("", " "))
        assertEquals(listOf(Block.Paragraph("#não é título")), blocks("#não é título"))
    }

    @Test
    fun listsKeepTheirDepthAndNumbers() {
        assertEquals(
            listOf(
                Block.Item(0, "1.", "a\nmais"), Block.Item(1, "•", "b"), Block.Item(2, "•", "c"), Block.Item(0, "2.", "d"),
            ),
            blocks("1. a", "   mais", "   - b", "     * c", "2. d"),
        )
    }

    @Test
    fun codeStaysAsItIs() {
        assertEquals(listOf(Block.Code("kotlin", "- a\n\n  **b**")), blocks("```kotlin", "- a", "", "  **b**", "```"))
        // In a list, less the list's own indentation.
        assertEquals(listOf(Block.Item(0, "•", "x"), Block.Code("", "a\n  b")), blocks("- x", "  ```", "  a", "    b", "  ```"))
        // Longer fences hold shorter ones.
        assertEquals(listOf(Block.Code("md", "```\na\n```")), blocks("````md", "```", "a", "```", "````"))
        // Still arriving.
        assertEquals(listOf(Block.Paragraph("a"), Block.Code("sh", "ls")), blocks("a", "```sh", "ls"))
    }

    @Test
    fun tablesHaveEvenColumns() {
        assertEquals(
            listOf(Block.Table("Nome  N\n────  ──\na     10\nb|c"), Block.Paragraph("fim")),
            blocks("| Nome | N |", "|---|:-:|", "| `a` | **10** |", "| b\\|c |", "", "fim"),
        )
        assertEquals(listOf(Block.Paragraph("a | b")), blocks("a | b"))
    }

    @Test
    fun readsTheLooksOfAText() {
        assertEquals(
            listOf(Span("a "), Span("b ", bold = true), Span("c", bold = true, code = true), Span(" "), Span("d", italic = true)),
            Markdown.spans("a **b `c`** *d*"),
        )
        assertEquals(listOf(Span("x"), Span("y", bold = true), Span("z")), Markdown.spans("x**y**z"))
        assertEquals(listOf(Span("a`b", code = true)), Markdown.spans("``a`b``"))
    }

    @Test
    fun leavesWhatIsNoMarkdown() {
        listOf("snake_case_name", "2 * 3 * 4", "**aberto", "`aberto", "a*b*c", "[x] feito", "f(x)[0](", "https://", "__init__.py", "* ", "_").forEach {
            assertEquals(it, listOf(Span(it)), Markdown.spans(it))
        }
        assertEquals(listOf(Span("*a*")), Markdown.spans("\\*a\\*"))
        assertEquals(listOf(Span("C:\\dir")), Markdown.spans("C:\\dir"))
    }

    @Test
    fun onlyWebAddressesAreLinks() {
        assertEquals(
            listOf(Span("ver "), Span("aqui", link = "https://a.pt/x"), Span(" ou "), Span("https://b.pt/(c)", link = "https://b.pt/(c)"), Span(").")),
            Markdown.spans("ver [aqui](https://a.pt/x) ou https://b.pt/(c))."),
        )
        assertEquals(listOf(Span("App (src/App.kt)")), Markdown.spans("[App](src/App.kt)"))
        assertEquals(listOf(Span("App.kt")), Markdown.spans("[App.kt](App.kt)"))
        assertEquals(listOf(Span("x (javascript:a)")), Markdown.spans("[x](javascript:a)"))
    }

    @Test
    fun anyCutOfAnAnswerIsRead() {
        val text = "# T\n1. **a** _b_ [c](https://d.pt)\n   ```sh\n   ls\n   ```\n> q\n\n| a | b |\n|---|---|\n| 1 | 2 |\n`x` https://e.pt."
        for (n in 0..text.length) Markdown.blocks(text.take(n)).forEach { if (it is Block.Item) Markdown.spans(it.text) }
        for (n in 0..text.length) Markdown.spans(text.take(n))
    }
}
