package app.aistudio.mobile.contract

/* ---------- Konten ---------- */
sealed interface Part {
    data class Text(val text: String, val isThought: Boolean = false, val thoughtSignature: String? = null) : Part
    data class InlineData(val mimeType: String, val base64: String) : Part
    data class FileData(val mimeType: String, val fileUri: String) : Part
    data class FunctionCall(val name: String, val argsJson: String) : Part
    data class FunctionResponse(val name: String, val responseJson: String) : Part
}
data class Content(val role: String, val parts: List<Part>) // role: "user" | "model"

enum class ThinkingLevel { MINIMAL, LOW, MEDIUM, HIGH }
data class ThinkingConfig(val level: ThinkingLevel? = null, val budgetTokens: Int? = null, val includeThoughts: Boolean = true)
enum class MediaResolution { UNSPECIFIED, LOW, MEDIUM, HIGH, ULTRA_HIGH }
data class SafetySetting(val category: String, val threshold: String)

data class RunSettings(
    val temperature: Double? = null,
    val topP: Double? = null,
    val topK: Int? = null,
    val maxOutputTokens: Int? = null,
    val stopSequences: List<String> = emptyList(),
    val thinking: ThinkingConfig? = null,
    val mediaResolution: MediaResolution = MediaResolution.UNSPECIFIED,
    val responseMimeType: String? = null,
    val responseSchemaJson: String? = null,
    val safety: List<SafetySetting> = emptyList(),
)
data class ToolsConfig(
    val googleSearch: Boolean = false,
    val googleMaps: Boolean = false,
    val urlContext: Boolean = false,
    val codeExecution: Boolean = false,
    val functionDeclarationsJson: String? = null,
)
data class GenerateRequest(
    val model: String,
    val systemInstruction: String? = null,
    val contents: List<Content>,
    val settings: RunSettings = RunSettings(),
    val tools: ToolsConfig = ToolsConfig(),
    val useInteractionsApi: Boolean = false,
    val previousInteractionId: String? = null,
)
