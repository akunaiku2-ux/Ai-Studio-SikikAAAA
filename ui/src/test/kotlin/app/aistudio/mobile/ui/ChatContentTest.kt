package app.aistudio.mobile.ui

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

    @Test fun highlighterIgnoresKeywordsInsideStringsCommentsAndIdentifiers() {
        val code = "val returnValue = \"class\" // return\nfun example() = true"
        assertEquals(listOf("val", "fun", "true"), codeKeywordSpans(code).map { code.substring(it) })
    }
}
