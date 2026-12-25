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
    @Test fun unexpectedFailureAtAnyParserStageFallsBackAndStartsFresh() {
        for (stage in listOf("create", "append", "finish")) {
            var failing = true
            var streams = 0
            val service = object : MarkdownService {
                override fun newStream(): MarkdownStream {
                    if (failing && stage == "create") throw IllegalStateException("native unavailable")
                    streams++
                    var text = ""
                    return object : MarkdownStream {
                        override fun append(chunk: String): List<MdBlock> {
                            text += chunk
                            if (failing && stage == "append") throw IllegalStateException("parser failed")
                            return result(text)
                        }
                        override fun finish(): List<MdBlock> {
                            if (failing && stage == "finish") throw IllegalStateException("parser failed")
                            return result(text)
                        }
                    }
                }
            }
            val renderer = MarkdownSnapshot(service)
            assertEquals(result("first"), renderer.render("first", false))
            failing = false
            assertEquals(result("second"), renderer.render("second", false))
            assertEquals(if (stage == "create") 1 else 2, streams)
        }
    }

    @Test fun emptySnapshotResetsParserAndReturnsNoBlocks() {
        val service = FakeMarkdown()
        val renderer = MarkdownSnapshot(service)
        assertEquals(result("Hello"), renderer.render("Hello", false))
        assertEquals(emptyList<MdBlock>(), renderer.render("", true))
        assertEquals(result("Hello"), renderer.render("Hello", false))
        assertEquals(2, service.created)
        assertEquals(2, service.finishes)
    }

    @Test fun parserCancellationIsNotConvertedToText() {
        val service = object : MarkdownService {
            override fun newStream(): MarkdownStream = throw kotlinx.coroutines.CancellationException("cancelled")
        }
        try {
            MarkdownSnapshot(service).render("text", true)
            fail("Cancellation must propagate")
        } catch (_: kotlinx.coroutines.CancellationException) {
            // Expected: never turn cancellation into successful output.
        }
    }
}
