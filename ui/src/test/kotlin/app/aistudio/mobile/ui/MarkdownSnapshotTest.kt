package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.*
import org.junit.Assert.*
import org.junit.Test

class MarkdownSnapshotTest {
    private class FakeMarkdown : MarkdownService {
        var created = 0
        val chunks = mutableListOf<String>()
        var finishes = 0
        var fail = false
        override fun newStream(): MarkdownStream {
            created++
            var text = ""
            return object : MarkdownStream {
                override fun append(chunk: String): List<MdBlock> {
                    if (fail) throw CoreError.Parse("failed")
                    chunks += chunk
                    text += chunk
                    return result(text)
                }
                override fun finish(): List<MdBlock> { finishes++; return result(text) }
            }
        }
    }
    companion object {
        private fun result(text: String): List<MdBlock> = listOf(MdBlock.Paragraph(listOf(MdInline.Text(text))))
    }

    @Test fun appendsOnlyTheNewSuffixAndFinishesOnce() {
        val service = FakeMarkdown()
        val renderer = MarkdownSnapshot(service)
        assertEquals(result("Hello"), renderer.render("Hello", true))
        assertEquals(result("Hello world"), renderer.render("Hello world", true))
        assertEquals(result("Hello world"), renderer.render("Hello world", false))
        assertEquals(result("Hello world"), renderer.render("Hello world", false))
        assertEquals(listOf("Hello", " world"), service.chunks)
        assertEquals(1, service.created)
        assertEquals(1, service.finishes)
    }

    @Test fun replacementOrNewStreamResetsParser() {
        val service = FakeMarkdown()
        val renderer = MarkdownSnapshot(service)
        renderer.render("Original", true)
        assertEquals(result("Edited"), renderer.render("Edited", false))
        assertEquals(result("Edited again"), renderer.render("Edited again", true))
        assertEquals(3, service.created)
    }

    @Test fun failedParserFallsBackToTextAndRetriesOnNextSnapshot() {
        val service = FakeMarkdown().apply { fail = true }
        val renderer = MarkdownSnapshot(service)
        assertEquals(result("partial"), renderer.render("partial", true))
        service.fail = false
        assertEquals(result("partial response"), renderer.render("partial response", false))
        assertEquals(listOf("partial response"), service.chunks)
    }
}
