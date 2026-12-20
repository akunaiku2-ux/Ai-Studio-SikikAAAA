package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.MdBlock
import app.aistudio.mobile.contract.MdInline
import org.junit.Assert.assertEquals
import org.junit.Test

class CatalogMarkdownTest {
    @Test fun headingsParagraphsAndFencedCodeAppearInCatalog() {
        val stream = FakeUiDependencies(CatalogScenario.NORMAL).markdown.newStream()
        val actual = stream.append("# Demo\n\nText\n\n```kotlin\nprintln(1)\n```")
        assertEquals(listOf(
            MdBlock.Heading(1, listOf(MdInline.Text("Demo"))),
            MdBlock.Paragraph(listOf(MdInline.Text("Text"))),
            MdBlock.CodeBlock("kotlin", "println(1)", closed = true),
        ), actual)
        assertEquals(actual, stream.finish())
    }

    @Test fun splitDelimitersAndUnclosedCodeHaveStableSnapshots() {
        val source = "Intro\n\n```kt\nline one\nline two\n```\n\nEnd"
        val stream = CatalogMarkdown().newStream()
        stream.append("Intro\n\n``")
        val unclosed = stream.append("`kt\nline one")
        assertEquals(MdBlock.CodeBlock("kt", "line one", closed = false), unclosed.last())
        stream.append("\nline two\n``")
        stream.append("`\n\nEnd")
        assertEquals(parseCatalogMarkdown(source), stream.finish())
    }

    @Test fun independentStreamsDoNotShareText() {
        val markdown = CatalogMarkdown()
        markdown.newStream().append("first")
        assertEquals(listOf(MdBlock.Paragraph(listOf(MdInline.Text("second")))),
            markdown.newStream().append("second"))
        assertEquals(emptyList<MdBlock>(), markdown.newStream().finish())
    }
}
