package app.watify.ui.legal

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import app.watify.player.queue.removeAt
import kotlinx.coroutines.flow.filter

/** A piece of a legal text. [marker] is the bullet or the number of an [Kind.Item]. */
data class TextBlock(val kind: Kind, val text: String, val marker: String = "") {
    enum class Kind { Title, Heading, Paragraph, Item }
}

private val ITEM = Regex("^\\s*([-*]|\\d+\\.)\\s+(.*)$")
private val HEADING = Regex("^(#{1,6})\\s+(.*)$")
private val TABLE_RULE = Regex("^[|\\s:-]+$")
private val INLINE = Regex("\\*\\*(.+?)\\*\\*|`(.+?)`|\\[([^\\]]+)]\\(([^)]+)\\)")

/** The little Markdown the legal texts use: headings, lists, quotes, tables and paragraphs. */
fun parseMarkdown(source: String): List<TextBlock> {
    val blocks = mutableListOf<TextBlock>()
    // Lines after the first of a paragraph or a list item belong to it until a blank line.
    var isOpen = false
    source.lines().forEach { raw ->
        val line = raw.trim().removePrefix(">").trim()
        val heading = HEADING.find(line)
        val item = ITEM.find(line)
        when {
            line.isEmpty() -> isOpen = false
            heading != null -> {
                val kind = if (heading.groupValues[1].length == 1) TextBlock.Kind.Title else TextBlock.Kind.Heading
                blocks += TextBlock(kind, heading.groupValues[2])
                isOpen = false
            }
            line.startsWith("|") -> {
                if (!TABLE_RULE.matches(line)) {
                    val cells = line.trim('|').split('|').map { it.trim() }
                    blocks += TextBlock(TextBlock.Kind.Paragraph, cells.filter { it.isNotEmpty() }.joinToString(" · "))
                }
                isOpen = false
            }
            item != null -> {
                val marker = item.groupValues[1].let { if (it == "-" || it == "*") "•" else it }
                blocks += TextBlock(TextBlock.Kind.Item, item.groupValues[2], marker)
                isOpen = true
            }
            isOpen -> blocks += blocks.removeAt(blocks.lastIndex).let { it.copy(text = it.text + " " + line) }
            else -> {
                blocks += TextBlock(TextBlock.Kind.Paragraph, line)
                isOpen = true
            }
        }
    }
    return blocks
}

/** Bold text, code and links inside one block; only https links can be opened. */
fun styled(text: String): AnnotatedString = buildAnnotatedString {
    var at = 0
    INLINE.findAll(text).forEach { match ->
        append(text.substring(at, match.range.first))
        val (bold, code, label, target) = match.destructured
        when {
            bold.isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(bold) }
            code.isNotEmpty() -> append(code)
            target.startsWith("https://") -> withLink(
                LinkAnnotation.Url(target, TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))),
            ) { append(label) }
            else -> append(label)
        }
        at = match.range.last + 1
    }
    append(text.substring(at))
}
