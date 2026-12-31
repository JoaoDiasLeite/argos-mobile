package dev.argos.spike

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** An answer with its Markdown drawn: see [Markdown] for what of it is read. Its pictures are files from [folder] on. */
@Composable
fun MarkdownText(text: String, folder: String? = null) {
    val c = LocalArgos.current
    val blocks = remember(text) { Markdown.blocks(text) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is Markdown.Block.Paragraph -> Text(styled(block.text), color = c.text0, fontSize = 15.sp, lineHeight = 22.sp)
                is Markdown.Block.Heading -> Text(
                    styled(block.text),
                    color = c.text0,
                    fontSize = if (block.level <= 2) 18.sp else 16.sp,
                    lineHeight = 24.sp,
                    fontWeight = Bold,
                    modifier = Modifier.padding(top = 4.dp),
                )
                is Markdown.Block.Item -> Row(Modifier.padding(start = (4 + 16 * block.depth.coerceAtMost(4)).dp)) {
                    Text(block.mark, color = c.text2, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.widthIn(min = 18.dp).padding(end = 6.dp))
                    Text(styled(block.text), color = c.text0, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.weight(1f))
                }
                is Markdown.Block.Quote -> Text(
                    styled(block.text),
                    color = c.text1,
                    fontSize = 15.sp,
                    lineHeight = 22.sp,
                    modifier = Modifier.fillMaxWidth().background(c.bg1, SurfaceShape).padding(horizontal = 12.dp, vertical = 8.dp),
                )
                is Markdown.Block.Code -> CodeBlock(block.text, block.language)
                is Markdown.Block.Table -> CodeBlock(block.text, null)
                is Markdown.Block.Picture -> PictureView(folder, block)
                Markdown.Block.Rule -> Hairline()
            }
        }
    }
}

/** Code as the terminal would draw it. Long lines scroll to the side instead of breaking. */
@Composable
private fun CodeBlock(text: String, language: String?) {
    val host = LocalHost.current
    Column(Modifier.fillMaxWidth().background(TerminalColors.background, SurfaceShape)) {
        // No language at all is a table: there is nothing in it to run elsewhere.
        if (language != null) {
            DisableSelection {
                Row(Modifier.fillMaxWidth().padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        language,
                        color = TerminalColors.foreground.copy(alpha = 0.6f),
                        fontSize = 12.sp,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                    IconBtn(
                        Icons.Copy, stringResource(R.string.talk_copy_code),
                        tint = TerminalColors.foreground.copy(alpha = 0.8f),
                    ) { host.copy(text) }
                }
            }
        }
        Text(
            remember(text, language) { coloured(text, language.orEmpty()) },
            color = TerminalColors.foreground,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            fontFamily = FontFamily.Monospace,
            softWrap = false,
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(start = 10.dp, end = 10.dp, top = if (language == null) 10.dp else 0.dp, bottom = 10.dp),
        )
    }
}

@Composable
internal fun styled(text: String): AnnotatedString {
    val c = LocalArgos.current
    val host = LocalHost.current
    return remember(text, c) {
        buildAnnotatedString {
            Markdown.spans(text).forEach { span ->
                val look = SpanStyle(
                    fontWeight = if (span.bold) Bold else null,
                    fontStyle = if (span.italic) FontStyle.Italic else null,
                    fontFamily = if (span.code) FontFamily.Monospace else null,
                    fontSize = if (span.code) 13.sp else androidx.compose.ui.unit.TextUnit.Unspecified,
                    background = if (span.code) c.bg2 else androidx.compose.ui.graphics.Color.Unspecified,
                )
                val link = span.link
                if (link == null) {
                    withStyle(look) { append(span.text) }
                } else {
                    val styles = TextLinkStyles(SpanStyle(color = c.accentText, textDecoration = TextDecoration.Underline))
                    withLink(LinkAnnotation.Url(link, styles) { host.openUrl(link) }) {
                        withStyle(look) { append(span.text) }
                    }
                }
            }
        }
    }
}

/** On the terminal's dark ground, whatever the app's mode. */
private fun coloured(text: String, language: String): AnnotatedString = buildAnnotatedString {
    append(text)
    CodeColours.marks(text, language).forEach { mark ->
        addStyle(SpanStyle(color = colourOf(mark.kind)), mark.from, mark.to)
    }
}

/** As it is on the terminal's ground. */
internal fun colourOf(kind: CodeColours.Kind) = androidx.compose.ui.graphics.Color(
    when (kind) {
        CodeColours.Kind.Comment -> 0xFF8A919E
        CodeColours.Kind.Text, CodeColours.Kind.Added -> 0xFF98C379
        CodeColours.Kind.Number -> 0xFFD19A66
        CodeColours.Kind.Word -> 0xFFC792EA
        CodeColours.Kind.Removed -> 0xFFE88388
    },
)
