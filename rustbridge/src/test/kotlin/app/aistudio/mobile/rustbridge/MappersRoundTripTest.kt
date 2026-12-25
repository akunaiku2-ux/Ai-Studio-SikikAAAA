package app.aistudio.mobile.rustbridge

import app.aistudio.mobile.contract.AuthContext
import app.aistudio.mobile.contract.Content
import app.aistudio.mobile.contract.GenerateRequest
import app.aistudio.mobile.contract.MediaResolution
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.SafetySetting
import app.aistudio.mobile.contract.StudioChunk
import app.aistudio.mobile.contract.StudioPrompt
import app.aistudio.mobile.contract.ThinkingConfig
import app.aistudio.mobile.contract.ThinkingLevel
import app.aistudio.mobile.contract.ToolsConfig
import org.junit.Assert.assertEquals
import org.junit.Test

class MappersRoundTripTest {
    private val parts = listOf(
        Part.Text("halo 🌏", isThought = true, thoughtSignature = "sig"),
        Part.InlineData("image/png", "AA=="),
        Part.FileData("text/plain", "https://example.test/file"),
        Part.FunctionCall("call", "{\"value\":1}"),
        Part.FunctionResponse("call", "{\"ok\":true}"),
    )
    private val settings = RunSettings(
        temperature = 0.35,
        topP = 0.81,
        topK = 17,
        maxOutputTokens = 1234,
        stopSequences = listOf("stop", "akhir"),
        thinking = ThinkingConfig(ThinkingLevel.MEDIUM, 512, includeThoughts = false),
        mediaResolution = MediaResolution.HIGH,
        responseMimeType = "application/json",
        responseSchemaJson = "{\"type\":\"object\"}",
        safety = listOf(SafetySetting("CATEGORY", "THRESHOLD")),
    )

    @Test
    fun generateRequestMapsAllFieldsAndEveryPartVariant() {
        val request = GenerateRequest(
            model = "models/example",
            systemInstruction = "system",
            contents = listOf(Content("user", parts), Content("model", listOf(Part.Text("done")))),
            settings = settings,
            tools = ToolsConfig(
                googleSearch = true,
                googleMaps = true,
                urlContext = true,
                codeExecution = true,
                functionDeclarationsJson = "[{\"name\":\"f\"}]",
            ),
            useInteractionsApi = true,
            previousInteractionId = "previous-id",
        )
        val mapped = request.toFfi()
        assertEquals(request.model, mapped.model)
        assertEquals(request.systemInstruction, mapped.systemInstruction)
        assertEquals(request.contents, mapped.contents.map { it.toContract() })
        assertEquals(request.settings, mapped.settings.toContract())
        assertEquals(request.tools.googleSearch, mapped.tools.googleSearch)
        assertEquals(request.tools.googleMaps, mapped.tools.googleMaps)
        assertEquals(request.tools.urlContext, mapped.tools.urlContext)
        assertEquals(request.tools.codeExecution, mapped.tools.codeExecution)
        assertEquals(request.tools.functionDeclarationsJson, mapped.tools.functionDeclarationsJson)
        assertEquals(request.useInteractionsApi, mapped.useInteractionsApi)
        assertEquals(request.previousInteractionId, mapped.previousInteractionId)
        val auth = AuthContext(apiKey = "api", driveAccessToken = "drive").toFfi()
        assertEquals("api", auth.apiKey)
        assertEquals("drive", auth.driveAccessToken)
    }

    @Test
    fun studioPromptRoundTripPreservesAllFieldsAndExtraJson() {
        val prompt = StudioPrompt(
            title = "Title",
            systemInstruction = "System",
            settings = settings,
            model = "models/example",
            chunks = listOf(
                StudioChunk("user", "text", true, parts),
                StudioChunk("model", null, false, emptyList()),
            ),
            extraJson = "{\"_top\":{\"future\":true}}",
        )
        assertEquals(prompt, prompt.toFfi().toContract())
        assertEquals(RunSettings(), RunSettings().toFfi().toContract())
    }
}
