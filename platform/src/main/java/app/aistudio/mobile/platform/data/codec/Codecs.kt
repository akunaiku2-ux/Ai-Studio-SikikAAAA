package app.aistudio.mobile.platform.data.codec

import app.aistudio.mobile.contract.Citation
import app.aistudio.mobile.contract.MediaResolution
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.SafetySetting
import app.aistudio.mobile.contract.ThinkingConfig
import app.aistudio.mobile.contract.ThinkingLevel
import app.aistudio.mobile.contract.ToolsConfig
import app.aistudio.mobile.contract.UsageInfo
import java.util.Base64

/**
 * Codec teks deterministik untuk kolom Room (Part, RunSettings, ToolsConfig, dst.).
 *
 * Format: field per bagian di-Base64URL-kan (tanpa padding, tanpa pemisah "."),
 * digabung dengan "." untuk satu nilai majemuk dan ";" antar elemen daftar.
 * Aman untuk teks arbitrer (termasuk "." dan ";") dan dapat diuji di JVM murni
 * tanpa org.json Android.
 */
object PartCodec {

    private val encoder: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder: Base64.Decoder = Base64.getUrlDecoder()

    fun enc(value: String): String = encoder.encodeToString(value.toByteArray(Charsets.UTF_8))

    fun dec(value: String): String =
        if (value.isEmpty()) "" else String(decoder.decode(value), Charsets.UTF_8)

    fun encNullable(value: String?): String = if (value == null) "~" else enc(value)

    fun decNullable(value: String?): String? =
        if (value == null || value == "~") null else dec(value)

    fun encodeParts(parts: List<Part>): String = parts.joinToString(";") { encodePart(it) }

    fun decodeParts(raw: String?): List<Part> {
        if (raw.isNullOrEmpty()) return emptyList()
        return raw.split(";").filter { it.isNotEmpty() }.mapNotNull { decodePart(it) }
    }

    private fun encodePart(part: Part): String = when (part) {
        is Part.Text -> listOf("T", enc(part.text), if (part.isThought) "1" else "0", encNullable(part.thoughtSignature)).joinToString(".")
        is Part.InlineData -> listOf("I", enc(part.mimeType), enc(part.base64)).joinToString(".")
        is Part.FileData -> listOf("F", enc(part.mimeType), enc(part.fileUri)).joinToString(".")
        is Part.FunctionCall -> listOf("C", enc(part.name), enc(part.argsJson)).joinToString(".")
        is Part.FunctionResponse -> listOf("R", enc(part.name), enc(part.responseJson)).joinToString(".")
    }

    private fun decodePart(raw: String): Part? {
        val f = raw.split(".")
        return when (f.firstOrNull()) {
            "T" -> Part.Text(
                text = dec(f.getOrElse(1) { "" }),
                isThought = f.getOrElse(2) { "0" } == "1",
                thoughtSignature = decNullable(f.getOrElse(3) { "~" }),
            )
            "I" -> Part.InlineData(dec(f.getOrElse(1) { "" }), dec(f.getOrElse(2) { "" }))
            "F" -> Part.FileData(dec(f.getOrElse(1) { "" }), dec(f.getOrElse(2) { "" }))
            "C" -> Part.FunctionCall(dec(f.getOrElse(1) { "" }), dec(f.getOrElse(2) { "" }))
            "R" -> Part.FunctionResponse(dec(f.getOrElse(1) { "" }), dec(f.getOrElse(2) { "" }))
            else -> null // tag tak dikenal dilewati agar data lama tetap terbaca
        }
    }

    fun encodeSettings(s: RunSettings): String {
        val thinking = s.thinking?.let {
            enc("${it.level?.name ?: ""}:${it.budgetTokens ?: ""}:${it.includeThoughts}")
        } ?: "~"
        val safety = if (s.safety.isEmpty()) "~" else s.safety.joinToString(";") {
            "${enc(it.category)}:${enc(it.threshold)}"
        }
        val stops = if (s.stopSequences.isEmpty()) "~" else s.stopSequences.joinToString(",") { enc(it) }
        return listOf(
            s.temperature?.toString() ?: "~",
            s.topP?.toString() ?: "~",
            s.topK?.toString() ?: "~",
            s.maxOutputTokens?.toString() ?: "~",
            stops,
            thinking,
            s.mediaResolution.name,
            encNullable(s.responseMimeType),
            encNullable(s.responseSchemaJson),
            safety,
        ).joinToString("|")
    }

    fun decodeSettings(raw: String?): RunSettings {
        if (raw.isNullOrEmpty()) return RunSettings()
        val f = raw.split("|")
        fun field(i: Int): String = f.getOrElse(i) { "~" }
        val thinkingRaw = field(5)
        val thinking = if (thinkingRaw == "~") {
            null
        } else {
            val p = dec(thinkingRaw).split(":")
            ThinkingConfig(
                level = p.getOrNull(0)?.takeIf { it.isNotEmpty() }?.let { runCatching { ThinkingLevel.valueOf(it) }.getOrNull() },
                budgetTokens = p.getOrNull(1)?.toIntOrNull(),
                includeThoughts = p.getOrElse(2) { "true" } != "false",
            )
        }
        val stopsRaw = field(4)
        val safetyRaw = field(9)
        return RunSettings(
            temperature = field(0).toDoubleOrNull(),
            topP = field(1).toDoubleOrNull(),
            topK = field(2).toIntOrNull(),
            maxOutputTokens = field(3).toIntOrNull(),
            stopSequences = if (stopsRaw == "~" || stopsRaw.isEmpty()) emptyList() else stopsRaw.split(",").map { dec(it) },
            thinking = thinking,
            mediaResolution = runCatching { MediaResolution.valueOf(field(6)) }.getOrDefault(MediaResolution.UNSPECIFIED),
            responseMimeType = decNullable(field(7)),
            responseSchemaJson = decNullable(field(8)),
            safety = if (safetyRaw == "~" || safetyRaw.isEmpty()) {
                emptyList()
            } else {
                safetyRaw.split(";").mapNotNull { entry ->
                    val p = entry.split(":")
                    if (p.size >= 2) SafetySetting(dec(p[0]), dec(p[1])) else null
                }
            },
        )
    }

    fun encodeTools(t: ToolsConfig): String = listOf(
        if (t.googleSearch) "1" else "0",
        if (t.googleMaps) "1" else "0",
        if (t.urlContext) "1" else "0",
        if (t.codeExecution) "1" else "0",
        encNullable(t.functionDeclarationsJson),
    ).joinToString("|")

    fun decodeTools(raw: String?): ToolsConfig {
        if (raw.isNullOrEmpty()) return ToolsConfig()
        val f = raw.split("|")
        fun flag(i: Int): Boolean = f.getOrElse(i) { "0" } == "1"
        return ToolsConfig(
            googleSearch = flag(0),
            googleMaps = flag(1),
            urlContext = flag(2),
            codeExecution = flag(3),
            functionDeclarationsJson = decNullable(f.getOrElse(4) { "~" }),
        )
    }

    fun encodeUsage(u: UsageInfo?): String =
        u?.let { "${it.promptTokens}|${it.outputTokens}|${it.thoughtTokens}|${it.totalTokens}" } ?: "~"

    fun decodeUsage(raw: String?): UsageInfo? {
        if (raw.isNullOrEmpty() || raw == "~") return null
        val f = raw.split("|")
        if (f.size != 4) return null
        val n = f.mapNotNull { it.toIntOrNull() }
        if (n.size != 4) return null
        return UsageInfo(n[0], n[1], n[2], n[3])
    }

    fun encodeCitations(citations: List<Citation>): String =
        citations.joinToString(";") {
            listOf(encNullable(it.title), enc(it.uri), enc(it.kind)).joinToString(".")
        }

    fun decodeCitations(raw: String?): List<Citation> {
        if (raw.isNullOrEmpty()) return emptyList()
        return raw.split(";").filter { it.isNotEmpty() }.map { entry ->
            val f = entry.split(".")
            Citation(
                title = decNullable(f.getOrElse(0) { "~" }),
                uri = dec(f.getOrElse(1) { "" }),
                kind = dec(f.getOrElse(2) { "" }),
            )
        }
    }
}
