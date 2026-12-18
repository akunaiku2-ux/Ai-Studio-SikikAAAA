package app.aistudio.mobile.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.listSaver
import app.aistudio.mobile.contract.*
import org.json.JSONArray
import org.json.JSONObject

enum class ThinkingMode(val label: Int) { DEFAULT(R.string.run_default), LEVEL(R.string.run_mode_level), BUDGET(R.string.run_mode_budget) }
enum class ResponseFormat(val label: Int, val mime: String?) {
    DEFAULT(R.string.run_default, null), JSON(R.string.run_json, "application/json"), TEXT(R.string.run_text, "text/plain"),
    OTHER(R.string.run_other, null),
}
internal enum class SafetyCategory(val apiName: String, val label: Int) {
    HARASSMENT("HARM_CATEGORY_HARASSMENT", R.string.safety_harassment),
    HATE("HARM_CATEGORY_HATE_SPEECH", R.string.safety_hate),
    SEXUAL("HARM_CATEGORY_SEXUALLY_EXPLICIT", R.string.safety_sexual),
    DANGEROUS("HARM_CATEGORY_DANGEROUS_CONTENT", R.string.safety_dangerous),
}
internal val SAFETY_THRESHOLDS = listOf("BLOCK_LOW_AND_ABOVE", "BLOCK_MEDIUM_AND_ABOVE", "BLOCK_ONLY_HIGH", "BLOCK_NONE", "OFF")

internal class RunSettingsForm(session: ChatSession) {
    var system by mutableStateOf(session.systemInstruction.orEmpty())
    var useInteractions by mutableStateOf(session.useInteractionsApi)
    var temperature by mutableStateOf(session.settings.temperature?.toString().orEmpty())
    var topP by mutableStateOf(session.settings.topP?.toString().orEmpty())
    var topK by mutableStateOf(session.settings.topK?.toString().orEmpty())
    var maxTokens by mutableStateOf(session.settings.maxOutputTokens?.toString().orEmpty())
    var stops by mutableStateOf(session.settings.stopSequences.joinToString("\n"))
    var search by mutableStateOf(session.tools.googleSearch)
    var maps by mutableStateOf(session.tools.googleMaps)
    var url by mutableStateOf(session.tools.urlContext)
    var code by mutableStateOf(session.tools.codeExecution)
    var functions by mutableStateOf(session.tools.functionDeclarationsJson.orEmpty())
    var thinkingMode by mutableStateOf(when {
        session.settings.thinking?.level != null -> ThinkingMode.LEVEL
        session.settings.thinking?.budgetTokens != null -> ThinkingMode.BUDGET
        else -> ThinkingMode.DEFAULT
    })
    var thinkingEdited by mutableStateOf(false)
    var level by mutableStateOf(session.settings.thinking?.level ?: ThinkingLevel.LOW)
    var budget by mutableStateOf(session.settings.thinking?.budgetTokens?.toString().orEmpty())
    var includeThoughts by mutableStateOf(session.settings.thinking?.includeThoughts ?: true)
    var resolution by mutableStateOf(session.settings.mediaResolution)
    var responseFormat by mutableStateOf(ResponseFormat.entries.firstOrNull { it != ResponseFormat.OTHER && it.mime == session.settings.responseMimeType } ?: ResponseFormat.OTHER)
    var schema by mutableStateOf(session.settings.responseSchemaJson.orEmpty())
    var responseEdited by mutableStateOf(false)
    var safety by mutableStateOf(session.settings.safety)

    fun chooseResponseFormat(format: ResponseFormat) { responseFormat = format; responseEdited = true }
    fun updateSchema(value: String) { schema = value; responseEdited = true }
    fun chooseThinkingMode(mode: ThinkingMode) { thinkingMode = mode; thinkingEdited = true }
    fun setSafety(category: String, threshold: String) {
        safety = safety.filterNot { it.category == category } + if (threshold.isBlank()) emptyList() else listOf(SafetySetting(category, threshold))
    }

    fun valid(toolsEditable: Boolean = true, thinkingEditable: Boolean = true): Boolean = temperature.inRange(0.0..2.0) && topP.inRange(0.0..1.0) &&
        topK.isPositiveInt() && maxTokens.isPositiveInt() &&
        (!thinkingEditable || !thinkingEdited || thinkingMode != ThinkingMode.BUDGET || budget.trim().toIntOrNull()?.let { it >= -1 } == true) &&
        (!responseEdited || responseFormat != ResponseFormat.JSON || schema.isBlank() || schema.isJsonObject()) &&
        (!toolsEditable || functions.isBlank() || functions.isJsonArray() || functions.isJsonObject())

    fun applyTo(session: ChatSession, toolsEditable: Boolean = true, mediaEditable: Boolean = true,
        safetyEditable: Boolean = true, thinkingEditable: Boolean = true): ChatSession? = if (!valid(toolsEditable, thinkingEditable)) null else session.copy(
        useInteractionsApi = useInteractions,
        systemInstruction = system.takeUnless(String::isBlank),
        settings = session.settings.copy(
            temperature = temperature.number(), topP = topP.number(), topK = topK.trim().toIntOrNull(),
            maxOutputTokens = maxTokens.trim().toIntOrNull(), stopSequences = stops.lines().filterNot(String::isBlank),
            thinking = if (!thinkingEditable || !thinkingEdited) session.settings.thinking else when (thinkingMode) {
                ThinkingMode.DEFAULT -> null
                ThinkingMode.LEVEL -> ThinkingConfig(level = level, includeThoughts = includeThoughts)
                ThinkingMode.BUDGET -> ThinkingConfig(budgetTokens = budget.trim().toInt(), includeThoughts = includeThoughts)
            },
            mediaResolution = if (mediaEditable) resolution else session.settings.mediaResolution,
            responseMimeType = if (!responseEdited || responseFormat == ResponseFormat.OTHER) session.settings.responseMimeType else responseFormat.mime,
            responseSchemaJson = if (!responseEdited || responseFormat == ResponseFormat.OTHER) session.settings.responseSchemaJson
                else if (responseFormat == ResponseFormat.JSON) schema.takeUnless(String::isBlank) else null,
            safety = if (safetyEditable) safety else session.settings.safety,
        ),
        tools = if (!toolsEditable) session.tools else session.tools.copy(googleSearch = search, googleMaps = maps,
            urlContext = url, codeExecution = code, functionDeclarationsJson = functions.takeUnless(String::isBlank)),
    )

    private fun String.number() = trim().replace(',', '.').toDoubleOrNull()
    private fun String.inRange(range: ClosedFloatingPointRange<Double>) = isBlank() || number()?.let { it in range } == true
    private fun String.isPositiveInt() = isBlank() || trim().toIntOrNull()?.let { it > 0 } == true
    private fun String.isJsonObject() = try { JSONObject(this); true } catch (_: Exception) { false }
    private fun String.isJsonArray() = try { JSONArray(this); true } catch (_: Exception) { false }

    companion object {
        fun saver(session: ChatSession) = listSaver<RunSettingsForm, Any>(
            save = { listOf(it.system, it.temperature, it.topP, it.topK, it.maxTokens, it.stops,
                it.search, it.maps, it.url, it.code, it.functions, it.thinkingMode.name, it.thinkingEdited,
                it.level.name, it.budget, it.includeThoughts, it.resolution.name, it.responseFormat.name, it.schema,
                ArrayList(it.safety.flatMap { setting -> listOf(setting.category, setting.threshold) }), it.useInteractions, it.responseEdited) },
            restore = { saved -> RunSettingsForm(session).apply {
                system = saved[0] as String; temperature = saved[1] as String; topP = saved[2] as String
                topK = saved[3] as String; maxTokens = saved[4] as String; stops = saved[5] as String
                search = saved[6] as Boolean; maps = saved[7] as Boolean; url = saved[8] as Boolean; code = saved[9] as Boolean
                functions = saved[10] as String; thinkingMode = ThinkingMode.valueOf(saved[11] as String)
                thinkingEdited = saved[12] as Boolean; level = ThinkingLevel.valueOf(saved[13] as String)
                budget = saved[14] as String; includeThoughts = saved[15] as Boolean
                resolution = MediaResolution.valueOf(saved[16] as String); responseFormat = ResponseFormat.valueOf(saved[17] as String)
                schema = saved[18] as String
                @Suppress("UNCHECKED_CAST")
                safety = (saved[19] as List<String>).chunked(2).map { SafetySetting(it[0], it[1]) }
                useInteractions = saved.getOrNull(20) as? Boolean ?: session.useInteractionsApi
                responseEdited = saved.getOrNull(21) as? Boolean ?: false
            } },
        )
    }
}
