package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.Part
import org.junit.Assert.*
import org.junit.Test

class ChatContentTest {
    @Test fun uploadProgressIsBoundedAndUnknownTotalStaysIndeterminate() {
        assertNull(uploadFraction(10, 0))
        assertEquals(0f, requireNotNull(uploadFraction(-1, 50)), 0f)
        assertEquals(.5f, requireNotNull(uploadFraction(25, 50)), 0f)
        assertEquals(1f, requireNotNull(uploadFraction(100, 50)), 0f)
    }

    @Test fun citationsOnlyOpenAbsoluteWebUrlsWithoutEmbeddedCredentials() {
        assertTrue(isWebCitation("https://maps.google.com/?q=Aceh"))
        assertFalse(isWebCitation("https://user:password@example.com/"))
        assertFalse(isWebCitation("intent://example.com/"))
        assertFalse(isWebCitation("https:///path"))
        assertFalse(isWebCitation("/relative"))
    }

    @Test fun attachmentDescriptionsDoNotExposeDataOrUris() {
        val parts = listOf(Part.Text("question"), Part.FileData("application/pdf", "https://private.example/file"),
            Part.InlineData("image/png", "sensitive-base64"), Part.FileData("", "another-uri"))
        assertEquals(listOf("application/pdf", "image/png", "application/octet-stream"), attachmentMimeTypes(parts))
    }

    @Test fun highlighterIgnoresKeywordsInsideStringsCommentsAndIdentifiers() {
        val code = "val returnValue = \"class\" // return\nfun example() = true"
        assertEquals(listOf("val", "fun", "true"), codeKeywordSpans(code).map { code.substring(it) })
    }

    @Test fun highlighterHandlesEscapedQuotesAndHashComments() {
        val code = "val s = \"a\\\" class\" # return\nfun"
        assertEquals(listOf("val", "fun"), codeKeywordSpans(code).map { code.substring(it) })
    }

    @Test fun highlighterSkipsBlocksOverTheSizeGuard() {
        val atLimit = "val " + " ".repeat(48_000 - 4)
        assertEquals(48_000, atLimit.length)
        assertEquals(listOf("val"), codeKeywordSpans(atLimit).map { atLimit.substring(it) })
        val overLimit = atLimit + " "
        assertEquals(emptyList<IntRange>(), codeKeywordSpans(overLimit))
    }
}
