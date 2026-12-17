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
import org.junit.Assert.assertEquals
import org.junit.Test

class CodecTest {

    @Test
    fun parts_roundtripAllSubtypes() {
        val parts = listOf(
            Part.Text("halo; dunia. apa kabar", isThought = true, thoughtSignature = "sig=="),
            Part.Text("jawaban"),
            Part.InlineData("image/png", "aGVsbG8="),
            Part.FileData("application/pdf", "file:///tmp/x.pdf"),
            Part.FunctionCall("cari", "{\"q\":\"a;b\"}"),
            Part.FunctionResponse("cari", "{\"hasil\":1}"),
        )
        assertEquals(parts, PartCodec.decodeParts(PartCodec.encodeParts(parts)))
    }

    @Test
    fun parts_emptyAndNullSafe() {
        assertEquals(emptyList<Part>(), PartCodec.decodeParts(""))
        assertEquals(emptyList<Part>(), PartCodec.decodeParts(null))
    }

    @Test
    fun settings_roundtrip() {
        val settings = RunSettings(
            temperature = 0.7, topP = 0.9, topK = 40, maxOutputTokens = 1024,
            stopSequences = listOf("STOP", "a|b"),
            thinking = ThinkingConfig(ThinkingLevel.MEDIUM, budgetTokens = 512, includeThoughts = false),
            mediaResolution = MediaResolution.HIGH,
            responseMimeType = "application/json",
            responseSchemaJson = "{\"type\":\"object\"}",
            safety = listOf(SafetySetting("HARASSMENT", "BLOCK_ONLY_HIGH")),
        )
        assertEquals(settings, PartCodec.decodeSettings(PartCodec.encodeSettings(settings)))
        assertEquals(RunSettings(), PartCodec.decodeSettings(null))
    }

    @Test
    fun toolsAndUsageAndCitations_roundtrip() {
        val tools = ToolsConfig(true, false, true, false, "{\"name\":\"f\"}")
        assertEquals(tools, PartCodec.decodeTools(PartCodec.encodeTools(tools)))
        val usage = UsageInfo(10, 20, 3, 33)
        assertEquals(usage, PartCodec.decodeUsage(PartCodec.encodeUsage(usage)))
        assertEquals(null, PartCodec.decodeUsage("~"))
        val citations = listOf(Citation("Judul; aneh", "https://x.y/z", "maps"))
        assertEquals(citations, PartCodec.decodeCitations(PartCodec.encodeCitations(citations)))
    }
}
