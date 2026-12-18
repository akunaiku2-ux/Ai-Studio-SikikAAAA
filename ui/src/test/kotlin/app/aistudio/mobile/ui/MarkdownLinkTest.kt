package app.aistudio.mobile.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import app.aistudio.mobile.contract.MdInline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownLinkTest {
    @Test fun onlySafeWebUrlsBecomeLinksAndTextIsPreserved() {
        val text = styled(listOf(
            MdInline.Text("Read "),
            MdInline.Link("https://example.org/help", listOf(MdInline.Bold(listOf(MdInline.Text("guide"))))),
            MdInline.Text(" and "),
            MdInline.Link("javascript:alert(1)", listOf(MdInline.Text("unsafe"))),
            MdInline.Text(" "),
            MdInline.Link("https://user:password@example.org/", listOf(MdInline.Text("credentials"))),
        ), Color.Blue) { }
        assertEquals("Read guide and unsafe credentials", text.text)
        val links = text.getLinkAnnotations(0, text.length)
        assertEquals(1, links.size)
        assertEquals("https://example.org/help", (links.single().item as LinkAnnotation.Url).url)
        assertEquals("guide", text.text.substring(links.single().start, links.single().end))
        assertTrue(text.spanStyles.isNotEmpty())
    }

    @Test fun nestedLinksDoNotCreateOverlappingInteractiveRanges() {
        val text = styled(listOf(MdInline.Link("https://example.org/", listOf(
            MdInline.Text("outer "), MdInline.Link("https://example.com/", listOf(MdInline.Text("inner"))),
        ))), Color.Blue) { }
        assertEquals("outer inner", text.text)
        assertEquals(1, text.getLinkAnnotations(0, text.length).size)
    }

    @Test fun safeLinkInvokesTheProvidedHandlerWithItsOwnUrl() {
        var opened: String? = null
        val text = styled(listOf(MdInline.Link("https://example.org/guide", listOf(MdInline.Text("Guide")))), Color.Blue) {
            opened = it
        }
        val link = text.getLinkAnnotations(0, text.length).single().item
        requireNotNull(link.linkInteractionListener).onClick(link)
        assertEquals("https://example.org/guide", opened)
    }

}
