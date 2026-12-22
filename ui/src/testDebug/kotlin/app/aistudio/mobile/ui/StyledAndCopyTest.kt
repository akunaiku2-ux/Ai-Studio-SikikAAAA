package app.aistudio.mobile.ui

import android.content.ClipboardManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import app.aistudio.mobile.contract.MdInline
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StyledAndCopyTest {

    @Test fun styledBuildsTextStylesAndOnlyOuterWebLinkAnnotations() {
        val result = styled(
            listOf(
                MdInline.Text("Lihat "),
                MdInline.Bold(listOf(MdInline.Text("penting"))),
                MdInline.Text(" lalu "),
                MdInline.Code("run()"),
                MdInline.Text(" dan "),
                MdInline.Link("https://example.com/docs", listOf(MdInline.Text("dokumen"))),
                MdInline.Text(" juga "),
                MdInline.Link("ftp://example.com/no", listOf(MdInline.Italic(listOf(MdInline.Text("arsip"))))),
                MdInline.Link(
                    "https://outer.example",
                    listOf(
                        MdInline.Text("luar "),
                        MdInline.Link("https://inner.example", listOf(MdInline.Text("dalam"))),
                    ),
                ),
            ),
            linkColor = Color.Blue,
            onLinkClick = {},
        )
        assertEquals("Lihat penting lalu run() dan dokumen juga arsipluar dalam", result.text)

        val bold = result.spanStyles.single { it.item.fontWeight == FontWeight.Bold }
        assertEquals("penting", result.text.substring(bold.start, bold.end))
        val code = result.spanStyles.single { it.item.fontFamily == FontFamily.Monospace }
        assertEquals("run()", result.text.substring(code.start, code.end))
        val italic = result.spanStyles.single { it.item.fontStyle == FontStyle.Italic }
        assertEquals("arsip", result.text.substring(italic.start, italic.end))

        // Hanya tautan web terluar yang menjadi anotasi; ftp tidak
        // diaktifkan dan tautan bersarang tidak membuat anotasi kedua.
        val ranges = result.getLinkAnnotations(0, result.length)
        assertEquals(
            listOf("https://example.com/docs", "https://outer.example"),
            ranges.map { (it.item as LinkAnnotation.Url).url },
        )
        assertEquals("dokumen", result.text.substring(ranges[0].start, ranges[0].end))
        assertEquals("luar dalam", result.text.substring(ranges[1].start, ranges[1].end))
    }

    @Test fun tryClipboardCopySwallowsFailuresButRethrowsCancellation() {
        assertTrue(tryClipboardCopy { true })
        assertTrue(!tryClipboardCopy { false })
        assertTrue(!tryClipboardCopy { throw IllegalStateException("denied") })
        assertThrows(CancellationException::class.java) {
            tryClipboardCopy { throw CancellationException("stop") }
        }
    }

    @Test fun copyTextWritesPlainClipWithLabel() {
        val context = RuntimeEnvironment.getApplication()
        assertTrue(copyText(context, "label", "isi salinan"))
        val clipboard = context.getSystemService(ClipboardManager::class.java)!!
        val clip = clipboard.primaryClip!!
        assertEquals("label", clip.description.label.toString())
        assertEquals("isi salinan", clip.getItemAt(0).coerceToText(context).toString())
    }
}
