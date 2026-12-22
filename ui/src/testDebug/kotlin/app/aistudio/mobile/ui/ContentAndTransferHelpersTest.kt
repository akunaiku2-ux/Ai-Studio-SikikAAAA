package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.Part
import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

// Helper murni konten pesan dan transfer JSON: pemetaan mime lampiran,
// deteksi sitasi web, span kata kunci kode, dan pembaca JSON berbatas
// (UTF-8, BOM, limit ukuran, pembatalan) yang sebelumnya tanpa tes langsung.
class ContentAndTransferHelpersTest {

    @Test fun attachmentMimeTypesKeepOnlyDataPartsInOrder() {
        val parts = listOf(
            Part.Text("halo"),
            Part.FileData("image/png", "file:///a.png"),
            Part.FunctionCall("tool", "{}"),
            Part.InlineData("audio/wav", "AAAA"),
            Part.FunctionResponse("tool", "{}"),
            Part.FileData("", "file:///tanpa-mime"),
            Part.InlineData("  ", "BBBB"),
        )
        assertEquals(
            listOf("image/png", "audio/wav", "application/octet-stream", "application/octet-stream"),
            attachmentMimeTypes(parts),
        )
        assertEquals(emptyList<String>(), attachmentMimeTypes(emptyList()))
    }

    @Test fun webCitationRequiresHttpSchemeHostAndNoUserInfo() {
        assertTrue(isWebCitation("https://example.com/page?q=1"))
        assertTrue(isWebCitation("http://a.b"))
        assertTrue(isWebCitation("HTTPS://EXAMPLE.COM"))
        assertFalse(isWebCitation("https://user@example.com"))
        assertFalse(isWebCitation("ftp://example.com"))
        assertFalse(isWebCitation("example.com/page"))
        assertFalse(isWebCitation("https:///path"))
        assertFalse(isWebCitation(""))
        assertFalse(isWebCitation("http://exa mple.com"))
    }

    @Test fun codeKeywordSpansHighlightOnlyRealKeywords() {
        val code = "fun main() { return 1 }"
        val spans = codeKeywordSpans(code)
        assertEquals(listOf("fun", "return"), spans.map { code.substring(it) })
        assertEquals(0..2, spans[0])
        assertEquals(code.indexOf("return")..code.indexOf("return") + 5, spans[1])

        // Kata kunci di dalam literal string dan komentar bukan token kode.
        val quoted = "val s = \"return fun\" // class\n"
        assertEquals(listOf("val"), codeKeywordSpans(quoted).map { quoted.substring(it) })
        val commented = "// return\nfun x()"
        assertEquals(listOf("fun"), codeKeywordSpans(commented).map { commented.substring(it) })

        assertEquals(emptyList<IntRange>(), codeKeywordSpans("alpha beta gamma"))
        assertEquals(emptyList<IntRange>(), codeKeywordSpans("fun " + "a".repeat(48_000)))
    }

    @Test fun readPromptJsonDecodesUtf8StripsBomAndHonoursLimit() {
        val json = "{\"prompt\":\"héllo 😀\"}"
        val stream = ByteArrayInputStream(("\uFEFF" + json).toByteArray(Charsets.UTF_8))
        assertEquals(json, readPromptJson(stream, limit = 1024))

        assertThrows(JsonSizeLimit::class.java) {
            readPromptJson(ByteArrayInputStream("123456".toByteArray()), limit = 5)
        }
        assertEquals("12345", readPromptJson(ByteArrayInputStream("12345".toByteArray()), limit = 5))
        assertThrows(IllegalArgumentException::class.java) {
            readPromptJson(ByteArrayInputStream("x".toByteArray()), limit = 0)
        }
        assertThrows(IllegalStateException::class.java) {
            readPromptJson(ByteArrayInputStream("x".toByteArray()), limit = 8) {
                throw IllegalStateException("cancelled")
            }
        }
    }
}
