package app.aistudio.mobile.contract

/* ---------- Drive: skema JSON AI Studio (defensif) ---------- */
data class DriveFileMeta(val id: String, val name: String, val modifiedTimeIso: String, val mimeType: String)
data class StudioChunk(val role: String, val text: String?, val isThought: Boolean, val parts: List<Part>)
data class StudioPrompt(
    val title: String,
    val systemInstruction: String?,
    val settings: RunSettings,
    val model: String?,
    val chunks: List<StudioChunk>,
    val extraJson: String, // field tak dikenal, WAJIB dikembalikan utuh saat tulis balik
)

/* ---------- Markdown AST (dari Rust) ---------- */
sealed interface MdInline {
    data class Text(val text: String) : MdInline
    data class Bold(val children: List<MdInline>) : MdInline
    data class Italic(val children: List<MdInline>) : MdInline
    data class Code(val text: String) : MdInline
    data class Link(val url: String, val children: List<MdInline>) : MdInline
}
sealed interface MdBlock {
    data class Heading(val level: Int, val inlines: List<MdInline>) : MdBlock
    data class Paragraph(val inlines: List<MdInline>) : MdBlock
    data class CodeBlock(val language: String?, val code: String, val closed: Boolean) : MdBlock
    data class Quote(val children: List<MdBlock>) : MdBlock
    data class ListBlock(val ordered: Boolean, val items: List<List<MdBlock>>) : MdBlock
    data class Table(val header: List<List<MdInline>>, val rows: List<List<List<MdInline>>>) : MdBlock
    data class MathBlock(val latex: String) : MdBlock
    data object Rule : MdBlock
}
interface MarkdownStream { // inkremental: kirim potongan, dapat snapshot blok terkini
    fun append(chunk: String): List<MdBlock>
    fun finish(): List<MdBlock>
}
