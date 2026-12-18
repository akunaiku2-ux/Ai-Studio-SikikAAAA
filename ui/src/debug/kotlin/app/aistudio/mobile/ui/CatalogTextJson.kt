package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.CoreError
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** The offline catalog supports only this explicit, lossless subset; Rust owns the real codec. */
internal data class CatalogTextPrompt(
    val title: String,
    val model: String?,
    val systemInstruction: String?,
    val chunks: List<Pair<String, String>>,
)

internal fun parseCatalogTextPrompt(json: String): CatalogTextPrompt = try {
    if (json.toByteArray(Charsets.UTF_8).size > 4 * 1024 * 1024) throw IllegalArgumentException()
    val tokener = JSONTokener(json)
    val root = tokener.nextValue() as? JSONObject ?: throw IllegalArgumentException()
    if (tokener.nextClean() != '\u0000') throw IllegalArgumentException()
    root.requireOnly("title", "runSettings", "systemInstruction", "chunkedPrompt")
    val title = root.optionalString("title") ?: ""
    val settings = root.optionalObject("runSettings") ?: JSONObject()
    settings.requireOnly("model")
    val model = settings.optionalString("model")
    val instruction = root.optionalObject("systemInstruction")?.let { sys ->
        sys.requireOnly("parts")
        val parts = sys.optionalArray("parts") ?: JSONArray()
        if (parts.length() > 1) throw IllegalArgumentException()
        if (parts.length() == 0) null else {
            val part = parts.get(0) as? JSONObject ?: throw IllegalArgumentException()
            part.requireOnly("text")
            part.requiredString("text")
        }
    }
    val prompt = root.optionalObject("chunkedPrompt") ?: JSONObject()
    prompt.requireOnly("chunks")
    val chunks = prompt.optionalArray("chunks") ?: JSONArray()
    val result = (0 until chunks.length()).map { index ->
        val chunk = chunks.get(index) as? JSONObject ?: throw IllegalArgumentException()
        chunk.requireOnly("role", "text")
        val role = chunk.requiredString("role")
        if (role != "user" && role != "model") throw IllegalArgumentException()
        role to chunk.requiredString("text")
    }
    CatalogTextPrompt(title, model, instruction, result)
} catch (_: Exception) {
    throw CoreError.Parse("Catalog JSON supports plain text and default settings only")
}

internal fun serializeCatalogTextPrompt(prompt: CatalogTextPrompt): String {
    val settings = JSONObject().apply { prompt.model?.let { put("model", it) } }
    val sysParts = JSONArray().apply {
        prompt.systemInstruction?.let { put(JSONObject().put("text", it)) }
    }
    val chunks = JSONArray().apply {
        prompt.chunks.forEach { (role, text) -> put(JSONObject().put("role", role).put("text", text)) }
    }
    return JSONObject().put("title", prompt.title).put("runSettings", settings)
        .put("systemInstruction", JSONObject().put("parts", sysParts))
        .put("chunkedPrompt", JSONObject().put("chunks", chunks)).toString()
}

private fun JSONObject.requireOnly(vararg allowed: String) {
    val valid = allowed.toSet()
    val keys = keys()
    while (keys.hasNext()) if (keys.next() !in valid) throw IllegalArgumentException()
}
private fun JSONObject.requiredString(key: String): String = get(key) as? String ?: throw IllegalArgumentException()
private fun JSONObject.optionalString(key: String): String? = if (!has(key)) null else requiredString(key)
private fun JSONObject.optionalObject(key: String): JSONObject? =
    if (!has(key)) null else get(key) as? JSONObject ?: throw IllegalArgumentException()
private fun JSONObject.optionalArray(key: String): JSONArray? =
    if (!has(key)) null else get(key) as? JSONArray ?: throw IllegalArgumentException()
