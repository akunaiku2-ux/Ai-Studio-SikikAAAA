package app.aistudio.mobile.rustbridge

import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.MediaResolution
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.SafetySetting
import app.aistudio.mobile.contract.StudioChunk
import app.aistudio.mobile.contract.StudioPrompt
import app.aistudio.mobile.contract.ThinkingConfig
import app.aistudio.mobile.contract.ThinkingLevel
import org.json.JSONArray
import org.json.JSONObject

internal object JvmPromptJson {

    fun parse(json: String): StudioPrompt {
        val trimmed = json.trim()
        if (trimmed.isEmpty()) throw CoreError.Parse("invalid AI Studio prompt JSON: empty input")
        return try {
            if (trimmed.startsWith("[")) {
                val arr = JSONArray(trimmed)
                StudioPrompt(
                    title = "",
                    systemInstruction = null,
                    settings = RunSettings(),
                    model = null,
                    chunks = parseChunks(arr),
                    extraJson = "{}",
                )
            } else {
                val obj = JSONObject(trimmed)
                val title = obj.optString("title", "")
                val rs = obj.optJSONObject("runSettings")
                val model = rs?.optString("model", "")?.takeIf { it.isNotBlank() }
                    ?: obj.optString("model", "").takeIf { it.isNotBlank() }
                val settings = if (rs != null) parseRunSettings(rs) else RunSettings()
                val systemInstruction = parseSystemInstruction(obj.opt("systemInstruction"))
                val chunks = when {
                    obj.has("chunkedPrompt") && obj.optJSONObject("chunkedPrompt") != null ->
                        parseChunks(obj.getJSONObject("chunkedPrompt").optJSONArray("chunks"))
                    obj.has("contents") -> parseChunks(obj.optJSONArray("contents"))
                    obj.has("prompts") -> parseChunks(obj.optJSONArray("prompts"))
                    obj.has("messages") -> parseChunks(obj.optJSONArray("messages"))
                    else -> emptyList()
                }
                val extras = JSONObject(obj.toString())
                extras.remove("title")
                extras.remove("model")
                extras.remove("runSettings")
                extras.remove("systemInstruction")
                extras.remove("chunkedPrompt")
                StudioPrompt(
                    title = title,
                    systemInstruction = systemInstruction,
                    settings = settings,
                    model = model,
                    chunks = chunks,
                    extraJson = extras.toString(),
                )
            }
        } catch (e: CoreError) {
            throw e
        } catch (e: Exception) {
            throw CoreError.Parse("invalid AI Studio prompt JSON: ${e.message}")
        }
    }

    fun serialize(prompt: StudioPrompt): String {
        val root = try {
            if (prompt.extraJson.isNotBlank()) JSONObject(prompt.extraJson) else JSONObject()
        } catch (_: Exception) {
            JSONObject()
        }
        if (prompt.title.isNotEmpty()) {
            root.put("title", prompt.title)
        }
        val rs = JSONObject()
        prompt.model?.let { rs.put("model", it) }
        prompt.settings.temperature?.let { rs.put("temperature", it) }
        prompt.settings.topP?.let { rs.put("topP", it) }
        prompt.settings.topK?.let { rs.put("topK", it) }
        prompt.settings.maxOutputTokens?.let { rs.put("maxOutputTokens", it) }
        if (prompt.settings.stopSequences.isNotEmpty()) {
            rs.put("stopSequences", JSONArray(prompt.settings.stopSequences))
        }
        prompt.settings.responseMimeType?.let { rs.put("responseMimeType", it) }
        prompt.settings.responseSchemaJson?.let { rs.put("responseSchema", it) }
        if (prompt.settings.mediaResolution != MediaResolution.UNSPECIFIED) {
            rs.put("mediaResolution", prompt.settings.mediaResolution.name)
        }
        prompt.settings.thinking?.let { tc ->
            val tcObj = JSONObject()
            tc.level?.let { tcObj.put("thinkingLevel", it.name) }
            tc.budgetTokens?.let { tcObj.put("thinkingBudget", it) }
            tcObj.put("includeThoughts", tc.includeThoughts)
            rs.put("thinkingConfig", tcObj)
        }
        if (prompt.settings.safety.isNotEmpty()) {
            val safetyArr = JSONArray()
            for (s in prompt.settings.safety) {
                safetyArr.put(JSONObject().put("category", s.category).put("threshold", s.threshold))
            }
            rs.put("safetySettings", safetyArr)
        }
        if (rs.length() > 0) root.put("runSettings", rs)

        prompt.systemInstruction?.let { sys ->
            root.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sys))))
        }

        val chunkArr = JSONArray()
        for (chunk in prompt.chunks) {
            val cObj = JSONObject()
            cObj.put("role", chunk.role)
            if (chunk.text != null) cObj.put("text", chunk.text)
            if (chunk.isThought) cObj.put("isThought", true)
            if (chunk.parts.isNotEmpty()) {
                val pArr = JSONArray()
                for (part in chunk.parts) pArr.put(serializePart(part))
                cObj.put("parts", pArr)
            }
            chunkArr.put(cObj)
        }
        root.put("chunkedPrompt", JSONObject().put("chunks", chunkArr))
        return root.toString()
    }

    private fun parseSystemInstruction(raw: Any?): String? = when (raw) {
        is String -> raw.takeIf { it.isNotEmpty() }
        is JSONObject -> {
            val direct = raw.optString("text", "")
            if (direct.isNotEmpty()) {
                direct
            } else {
                val parts = raw.optJSONArray("parts") ?: return null
                buildString {
                    for (i in 0 until parts.length()) {
                        val p = parts.optJSONObject(i) ?: continue
                        append(p.optString("text", ""))
                    }
                }.takeIf { it.isNotEmpty() }
            }
        }
        else -> null
    }

    private fun parseRunSettings(rs: JSONObject): RunSettings {
        val stopSeqs = mutableListOf<String>()
        rs.optJSONArray("stopSequences")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optString(i)?.let { stopSeqs.add(it) }
            }
        }
        val safety = mutableListOf<SafetySetting>()
        rs.optJSONArray("safetySettings")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                safety.add(SafetySetting(item.optString("category", ""), item.optString("threshold", "")))
            }
        }
        val tcObj = rs.optJSONObject("thinkingConfig")
        val thinking = if (tcObj != null) {
            val level = tcObj.optString("thinkingLevel", "").uppercase().takeIf { it.isNotEmpty() }?.let { name ->
                runCatching { ThinkingLevel.valueOf(name) }.getOrNull()
            }
            val budget = if (tcObj.has("thinkingBudget") && !tcObj.isNull("thinkingBudget")) tcObj.optInt("thinkingBudget") else null
            ThinkingConfig(
                level = level,
                budgetTokens = budget,
                includeThoughts = tcObj.optBoolean("includeThoughts", true),
            )
        } else {
            null
        }
        val mediaRes = rs.optString("mediaResolution", "").uppercase().let { name ->
            runCatching { MediaResolution.valueOf(name) }.getOrDefault(MediaResolution.UNSPECIFIED)
        }
        return RunSettings(
            temperature = if (rs.has("temperature") && !rs.isNull("temperature")) rs.optDouble("temperature") else null,
            topP = if (rs.has("topP") && !rs.isNull("topP")) rs.optDouble("topP") else null,
            topK = if (rs.has("topK") && !rs.isNull("topK")) rs.optInt("topK") else null,
            maxOutputTokens = if (rs.has("maxOutputTokens") && !rs.isNull("maxOutputTokens")) rs.optInt("maxOutputTokens") else null,
            stopSequences = stopSeqs,
            thinking = thinking,
            mediaResolution = mediaRes,
            responseMimeType = rs.optString("responseMimeType", "").takeIf { it.isNotEmpty() },
            responseSchemaJson = rs.opt("responseSchema")?.toString()?.takeIf { it != "null" && it.isNotEmpty() },
            safety = safety,
        )
    }

    private fun parseChunks(arr: JSONArray?): List<StudioChunk> {
        if (arr == null) return emptyList()
        val result = mutableListOf<StudioChunk>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val role = obj.optString("role", "user")
            val isThought = obj.optBoolean("isThought", false)
            val text = if (obj.has("text") && !obj.isNull("text")) obj.optString("text") else null
            val parts = mutableListOf<Part>()
            obj.optJSONArray("parts")?.let { pArr ->
                for (j in 0 until pArr.length()) {
                    parsePart(pArr.optJSONObject(j) ?: continue)?.let { parts.add(it) }
                }
            }
            if (parts.isEmpty() && text != null) {
                parts.add(Part.Text(text, isThought = isThought))
            }
            result.add(StudioChunk(role = role, text = text, isThought = isThought, parts = parts))
        }
        return result
    }

    internal fun parsePart(obj: JSONObject): Part? = when {
        obj.has("text") -> Part.Text(
            text = obj.optString("text", ""),
            isThought = obj.optBoolean("thought", false),
            thoughtSignature = obj.optString("thoughtSignature", "").takeIf { it.isNotEmpty() },
        )
        obj.has("inlineData") -> {
            val inline = obj.optJSONObject("inlineData") ?: return null
            Part.InlineData(inline.optString("mimeType", ""), inline.optString("data", ""))
        }
        obj.has("fileData") -> {
            val fd = obj.optJSONObject("fileData") ?: return null
            Part.FileData(fd.optString("mimeType", ""), fd.optString("fileUri", ""))
        }
        obj.has("functionCall") -> {
            val fc = obj.optJSONObject("functionCall") ?: return null
            Part.FunctionCall(fc.optString("name", ""), fc.optJSONObject("args")?.toString() ?: "{}")
        }
        obj.has("functionResponse") -> {
            val fr = obj.optJSONObject("functionResponse") ?: return null
            Part.FunctionResponse(fr.optString("name", ""), fr.optJSONObject("response")?.toString() ?: "{}")
        }
        else -> null
    }

    internal fun serializePart(part: Part): JSONObject = when (part) {
        is Part.Text -> JSONObject().apply {
            put("text", part.text)
            if (part.isThought) put("thought", true)
            part.thoughtSignature?.let { put("thoughtSignature", it) }
        }
        is Part.InlineData -> JSONObject().put(
            "inlineData",
            JSONObject().put("mimeType", part.mimeType).put("data", part.base64),
        )
        is Part.FileData -> JSONObject().put(
            "fileData",
            JSONObject().put("mimeType", part.mimeType).put("fileUri", part.fileUri),
        )
        is Part.FunctionCall -> JSONObject().put(
            "functionCall",
            JSONObject().put("name", part.name).put("args", runCatching { JSONObject(part.argsJson) }.getOrDefault(JSONObject())),
        )
        is Part.FunctionResponse -> JSONObject().put(
            "functionResponse",
            JSONObject().put("name", part.name).put("response", runCatching { JSONObject(part.responseJson) }.getOrDefault(JSONObject())),
        )
    }
}
