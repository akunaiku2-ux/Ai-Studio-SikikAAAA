package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.MarkdownService
import app.aistudio.mobile.contract.MarkdownStream
import app.aistudio.mobile.contract.MdBlock
import app.aistudio.mobile.contract.MdInline
import kotlinx.coroutines.CancellationException

/** Adapts repository snapshots to the incremental MarkdownService contract. */
internal class MarkdownSnapshot(private val service: MarkdownService) {
    private var stream: MarkdownStream? = null
    private var text = ""
    private var finished = false
    private var blocks: List<MdBlock> = emptyList()

    fun render(snapshot: String, streaming: Boolean): List<MdBlock> {
        if (snapshot.isEmpty()) {
            reset()
            return emptyList()
        }
        return try {
            if (stream == null || !snapshot.startsWith(text) || (finished && (streaming || snapshot != text))) reset()
            val parser = stream ?: service.newStream().also { stream = it }
            if (snapshot.length > text.length) {
                blocks = parser.append(snapshot.substring(text.length))
                text = snapshot
            }
            if (!streaming && !finished) {
                blocks = parser.finish()
                finished = true
            }
            blocks
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Native and fake implementations can fail outside CoreError too;
            // discard the possibly mutated stream before trying another snapshot.
            reset()
            listOf(MdBlock.Paragraph(listOf(MdInline.Text(snapshot))))
        }
    }

    private fun reset() {
        stream = null
        text = ""
        finished = false
        blocks = emptyList()
    }
}
