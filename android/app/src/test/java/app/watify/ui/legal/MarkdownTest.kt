package app.watify.ui.legal

import app.watify.ui.legal.TextBlock.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTest {
    @Test
    fun `headings and paragraphs`() {
        val blocks = parseMarkdown("# Terms\n\n## Accounts\n\nBe kind.\n\nBe fair.\n")
        assertEquals(
            listOf(
                TextBlock(Kind.Title, "Terms"),
                TextBlock(Kind.Heading, "Accounts"),
                TextBlock(Kind.Paragraph, "Be kind."),
                TextBlock(Kind.Paragraph, "Be fair."),
            ),
            blocks,
        )
    }

    @Test
    fun `broken lines are one paragraph`() {
        assertEquals(listOf(TextBlock(Kind.Paragraph, "one two")), parseMarkdown("one\ntwo"))
    }

    @Test
    fun `items have a bullet or their number`() {
        val blocks = parseMarkdown("- milk\n- tea\n\n1. first\n2. second")
        assertTrue(blocks.all { it.kind == Kind.Item })
        assertEquals(listOf("milk", "tea", "first", "second"), blocks.map { it.text })
        assertTrue(blocks[0].marker.isNotBlank())
        assertTrue(blocks[2].marker.startsWith("1"))
        assertTrue(blocks[3].marker.startsWith("2"))
    }

    @Test
    fun `an empty text has no blocks`() {
        assertEquals(emptyList<TextBlock>(), parseMarkdown("\n \n"))
    }
}
