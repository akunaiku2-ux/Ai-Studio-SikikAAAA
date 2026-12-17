package app.aistudio.mobile.platform.markdown

import app.aistudio.mobile.contract.CoreGateway
import app.aistudio.mobile.contract.MarkdownService
import app.aistudio.mobile.contract.MarkdownStream

/** Parser Markdown tinggal di inti Rust; platform hanya membungkus titik masuk kontraknya. */
class MarkdownServiceImpl(
    private val core: CoreGateway,
) : MarkdownService {
    override fun newStream(): MarkdownStream = core.newMarkdownStream()
}
