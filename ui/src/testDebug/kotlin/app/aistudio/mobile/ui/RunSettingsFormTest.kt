package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.ChatSession
import app.aistudio.mobile.contract.MediaResolution
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.SafetySetting
import app.aistudio.mobile.contract.ThinkingConfig
import app.aistudio.mobile.contract.ThinkingLevel
import app.aistudio.mobile.contract.ToolsConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Formulir run settings: seluruh cabang valid() dan pemetaan applyTo()
// (termasuk gerbang editable per bagian) yang sebelumnya hanya teruji
// tidak langsung lewat layar.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RunSettingsFormTest {

    private fun session(
        settings: RunSettings = RunSettings(),
        tools: ToolsConfig = ToolsConfig(),
        system: String? = null,
    ) = ChatSession("s", "Chat", "model", system, settings, tools, 0, null)

    @Test fun validAcceptsBlankFieldsAndCommaDecimals() {
        val form = RunSettingsForm(session())
        assertTrue(form.valid())
        form.temperature = "1,5"
        form.topP = "0.25"
        form.topK = "40"
        form.maxTokens = "1024"
        assertTrue(form.valid())
        form.temperature = "2.0"
        form.topP = "1.0"
        assertTrue(form.valid())
    }

    @Test fun validRejectsOutOfRangeSamplingValues() {
        val form = RunSettingsForm(session())
        form.temperature = "2.1"; assertTrue(!form.valid())
        form.temperature = "-0.5"; assertTrue(!form.valid())
        form.temperature = "abc"; assertTrue(!form.valid())
        form.temperature = "NaN"; assertTrue(!form.valid())
        form.temperature = "1.0"
        form.topP = "1.01"; assertTrue(!form.valid())
        form.topP = "-1"; assertTrue(!form.valid())
    }

    @Test fun validRejectsNonPositiveIntegers() {
        val form = RunSettingsForm(session())
        form.topK = "0"; assertTrue(!form.valid())
        form.topK = "-3"; assertTrue(!form.valid())
        form.topK = "2.5"; assertTrue(!form.valid())
        form.topK = "10"
        form.maxTokens = "0"; assertTrue(!form.valid())
        form.maxTokens = "7"; assertTrue(form.valid())
    }

    @Test fun budgetIsValidatedOnlyWhenEditedAndEditable() {
        val form = RunSettingsForm(session())
        form.budget = "-99"
        assertTrue(form.valid()) // belum diedit: tidak divalidasi

        form.chooseThinkingMode(ThinkingMode.BUDGET)
        form.budget = "-1"; assertTrue(form.valid())
        form.budget = "2048"; assertTrue(form.valid())
        form.budget = "-2"; assertTrue(!form.valid())
        form.budget = "abc"; assertTrue(!form.valid())
        form.budget = ""; assertTrue(!form.valid())
        assertTrue(form.valid(thinkingEditable = false))
    }

    @Test fun jsonSchemaIsValidatedOnlyWhenResponseEditedAsJson() {
        val form = RunSettingsForm(session())
        form.schema = "{bad"
        assertTrue(form.valid()) // belum diedit

        form.chooseResponseFormat(ResponseFormat.JSON)
        assertTrue(!form.valid())
        form.schema = "{}"; assertTrue(form.valid())
        form.schema = "  "; assertTrue(form.valid())

        form.chooseResponseFormat(ResponseFormat.TEXT)
        form.schema = "{bad"
        assertTrue(form.valid())
    }

    @Test fun functionsJsonIsValidatedOnlyWhenToolsEditable() {
        val form = RunSettingsForm(session())
        form.functions = "{bad"
        assertTrue(!form.valid())
        form.functions = "[{\"name\":\"f\"}]"; assertTrue(form.valid())
        form.functions = "{}"; assertTrue(form.valid())
        form.functions = "{bad"
        assertTrue(form.valid(toolsEditable = false))
    }

    @Test fun applyToReturnsNullWhenInvalidAndRoundTripsUneditedSession() {
        val original = session(
            settings = RunSettings(
                temperature = 0.7, stopSequences = listOf("STOP", "END"),
                thinking = ThinkingConfig(level = ThinkingLevel.HIGH, includeThoughts = false),
                responseMimeType = "application/json", responseSchemaJson = "{}",
                safety = listOf(SafetySetting("HARM_CATEGORY_HARASSMENT", "BLOCK_NONE")),
            ),
            tools = ToolsConfig(googleSearch = true, functionDeclarationsJson = "[]"),
            system = "Kamu asisten.",
        )
        assertEquals(original, RunSettingsForm(original).applyTo(original))

        val invalid = RunSettingsForm(original).apply { temperature = "9" }
        assertNull(invalid.applyTo(original))
    }

    @Test fun applyToMapsEditedSamplingStopsAndSystem() {
        val form = RunSettingsForm(session()).apply {
            temperature = "1,5"; topP = "0.5"; topK = "40"; maxTokens = "512"
            stops = "a\n\nb\n"; system = "  "; search = true
        }
        val applied = form.applyTo(session())!!
        assertEquals(1.5, applied.settings.temperature!!, 0.0)
        assertEquals(0.5, applied.settings.topP!!, 0.0)
        assertEquals(40, applied.settings.topK)
        assertEquals(512, applied.settings.maxOutputTokens)
        assertEquals(listOf("a", "b"), applied.settings.stopSequences)
        assertNull(applied.systemInstruction)
        assertTrue(applied.tools.googleSearch)
    }

    @Test fun applyToThinkingModesRespectEditsAndGates() {
        val withLevel = session(settings = RunSettings(thinking = ThinkingConfig(level = ThinkingLevel.LOW)))

        val levelForm = RunSettingsForm(withLevel).apply {
            chooseThinkingMode(ThinkingMode.LEVEL); level = ThinkingLevel.HIGH; includeThoughts = false
        }
        assertEquals(
            ThinkingConfig(level = ThinkingLevel.HIGH, includeThoughts = false),
            levelForm.applyTo(withLevel)!!.settings.thinking,
        )

        val budgetForm = RunSettingsForm(withLevel).apply {
            chooseThinkingMode(ThinkingMode.BUDGET); budget = "2048"
        }
        assertEquals(
            ThinkingConfig(budgetTokens = 2048, includeThoughts = true),
            budgetForm.applyTo(withLevel)!!.settings.thinking,
        )

        val defaultForm = RunSettingsForm(withLevel).apply { chooseThinkingMode(ThinkingMode.DEFAULT) }
        assertNull(defaultForm.applyTo(withLevel)!!.settings.thinking)
        assertEquals(
            ThinkingConfig(level = ThinkingLevel.LOW),
            defaultForm.applyTo(withLevel, thinkingEditable = false)!!.settings.thinking,
        )
    }

    @Test fun applyToResponseFormatSchemaAndEditableGates() {
        val original = session(
            settings = RunSettings(
                responseMimeType = "application/json", responseSchemaJson = "{\"type\":\"object\"}",
                mediaResolution = MediaResolution.LOW,
                safety = listOf(SafetySetting("HARM_CATEGORY_HARASSMENT", "BLOCK_NONE")),
            ),
            tools = ToolsConfig(googleSearch = true),
        )
        val form = RunSettingsForm(original).apply {
            chooseResponseFormat(ResponseFormat.JSON); updateSchema("")
            resolution = MediaResolution.ULTRA_HIGH
            search = false
            setSafety("HARM_CATEGORY_HARASSMENT", "OFF")
        }
        val applied = form.applyTo(original, toolsEditable = false, mediaEditable = false, safetyEditable = false)!!
        assertEquals("application/json", applied.settings.responseMimeType)
        assertNull(applied.settings.responseSchemaJson)
        assertEquals(MediaResolution.LOW, applied.settings.mediaResolution)
        assertEquals(original.settings.safety, applied.settings.safety)
        assertEquals(original.tools, applied.tools)

        val edited = form.applyTo(original)!!
        assertEquals(MediaResolution.ULTRA_HIGH, edited.settings.mediaResolution)
        assertEquals(listOf(SafetySetting("HARM_CATEGORY_HARASSMENT", "OFF")), edited.settings.safety)
        assertTrue(!edited.tools.googleSearch)

        val textForm = RunSettingsForm(original).apply { chooseResponseFormat(ResponseFormat.TEXT) }
        val textApplied = textForm.applyTo(original)!!
        assertEquals("text/plain", textApplied.settings.responseMimeType)
        assertNull(textApplied.settings.responseSchemaJson)

        val otherForm = RunSettingsForm(original).apply { chooseResponseFormat(ResponseFormat.OTHER) }
        val otherApplied = otherForm.applyTo(original)!!
        assertEquals("application/json", otherApplied.settings.responseMimeType)
        assertEquals("{\"type\":\"object\"}", otherApplied.settings.responseSchemaJson)
    }

    @Test fun setSafetyReplacesCategoryAndBlankClears() {
        val form = RunSettingsForm(session())
        form.setSafety("HARM_CATEGORY_HARASSMENT", "BLOCK_NONE")
        form.setSafety("HARM_CATEGORY_HATE_SPEECH", "OFF")
        form.setSafety("HARM_CATEGORY_HARASSMENT", "BLOCK_ONLY_HIGH")
        assertEquals(
            listOf(
                SafetySetting("HARM_CATEGORY_HATE_SPEECH", "OFF"),
                SafetySetting("HARM_CATEGORY_HARASSMENT", "BLOCK_ONLY_HIGH"),
            ),
            form.safety,
        )
        form.setSafety("HARM_CATEGORY_HARASSMENT", " ")
        assertEquals(listOf(SafetySetting("HARM_CATEGORY_HATE_SPEECH", "OFF")), form.safety)
    }

    @Test fun constructorMapsSessionIntoFormState() {
        val fromLevel = RunSettingsForm(
            session(
                settings = RunSettings(
                    thinking = ThinkingConfig(level = ThinkingLevel.MEDIUM),
                    responseMimeType = "application/json",
                    stopSequences = listOf("a", "b"),
                    temperature = 0.7,
                ),
            ),
        )
        assertEquals(ThinkingMode.LEVEL, fromLevel.thinkingMode)
        assertEquals(ThinkingLevel.MEDIUM, fromLevel.level)
        assertEquals(ResponseFormat.JSON, fromLevel.responseFormat)
        assertEquals("a\nb", fromLevel.stops)
        assertEquals("0.7", fromLevel.temperature)

        val fromBudget = RunSettingsForm(
            session(settings = RunSettings(thinking = ThinkingConfig(budgetTokens = 1024), responseMimeType = "text/html")),
        )
        assertEquals(ThinkingMode.BUDGET, fromBudget.thinkingMode)
        assertEquals("1024", fromBudget.budget)
        assertEquals(ResponseFormat.OTHER, fromBudget.responseFormat)
    }
}
