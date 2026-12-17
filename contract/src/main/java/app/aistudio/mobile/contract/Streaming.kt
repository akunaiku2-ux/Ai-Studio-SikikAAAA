package app.aistudio.mobile.contract

/* ---------- Hasil & stream ---------- */
data class Citation(val title: String?, val uri: String, val kind: String /* "search" | "maps" | "url" */)
data class UsageInfo(val promptTokens: Int, val outputTokens: Int, val thoughtTokens: Int, val totalTokens: Int)
sealed interface StreamEvent {
    data class TextDelta(val text: String) : StreamEvent
    data class ThoughtDelta(val text: String) : StreamEvent
    data class Grounding(val citations: List<Citation>) : StreamEvent
    data class Call(val name: String, val argsJson: String) : StreamEvent
    data class Usage(val usage: UsageInfo) : StreamEvent
    data class InteractionId(val id: String) : StreamEvent
    data class Finished(val reason: String) : StreamEvent
}
data class GenerateResult(
    val contents: List<Content>,
    val usage: UsageInfo?,
    val citations: List<Citation>,
    val interactionId: String?,
)
data class TokenCount(val totalTokens: Int)
data class ModelInfo(
    val id: String,
    val displayName: String,
    val description: String?,
    val inputTokenLimit: Int?,
    val outputTokenLimit: Int?,
    val supportsThinking: Boolean,
    val supportsMultimodal: Boolean,
    val isMedia: Boolean,
    val isFast: Boolean,
)
