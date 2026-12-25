package app.aistudio.mobile.ui

import androidx.compose.runtime.saveable.SaverScope
import app.aistudio.mobile.contract.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RunSettingsFormTest {
    private val session = ChatSession("s", "Chat", "model", null,
        RunSettings(mediaResolution = MediaResolution.HIGH), ToolsConfig(), 0, null)

    @Test fun preservesUneditedFieldsAndAcceptsIndonesianDecimal() {
        val form = RunSettingsForm(session).apply { temperature = "0,7"; search = true }
        val next = requireNotNull(form.applyTo(session))
        assertEquals(0.7, requireNotNull(next.settings.temperature), 0.001)
        assertEquals(MediaResolution.HIGH, next.settings.mediaResolution)
        assertTrue(next.tools.googleSearch)
    }

    @Test fun refusesInvalidValuesInsteadOfClearingSettings() {
        val form = RunSettingsForm(session)
        form.topP = "1.2"
        assertNull(form.applyTo(session))
        form.topP = ""
        form.maxTokens = "-1"
        assertNull(form.applyTo(session))
    }

    @Test fun thinkingModesAreExclusiveAndBudgetIsValidated() {
        val form = RunSettingsForm(session)
        form.chooseThinkingMode(ThinkingMode.BUDGET)
        form.budget = "-2"
        assertNull(form.applyTo(session))
        form.budget = "-1"
        form.includeThoughts = false
        assertEquals(ThinkingConfig(budgetTokens = -1, includeThoughts = false), form.applyTo(session)?.settings?.thinking)
        form.chooseThinkingMode(ThinkingMode.LEVEL)
        form.level = ThinkingLevel.HIGH
        assertEquals(ThinkingConfig(level = ThinkingLevel.HIGH, includeThoughts = false), form.applyTo(session)?.settings?.thinking)
        form.chooseThinkingMode(ThinkingMode.DEFAULT)
        assertNull(form.applyTo(session)?.settings?.thinking)
    }

    @Test fun untouchedUnknownSettingsAndSafetyArePreserved() {
        val existing = session.copy(settings = session.settings.copy(
            thinking = ThinkingConfig(includeThoughts = false), responseMimeType = "application/custom",
            responseSchemaJson = "original", safety = listOf(SafetySetting("FUTURE_CATEGORY", "FUTURE_THRESHOLD"))))
        val form = RunSettingsForm(existing)
        form.setSafety("HARM_CATEGORY_HARASSMENT", "BLOCK_NONE")
        val result = requireNotNull(form.applyTo(existing)).settings
        assertEquals(existing.settings.thinking, result.thinking)
        assertEquals("application/custom", result.responseMimeType)
        assertEquals("original", result.responseSchemaJson)
        assertTrue(result.safety.contains(SafetySetting("FUTURE_CATEGORY", "FUTURE_THRESHOLD")))
        assertTrue(result.safety.contains(SafetySetting("HARM_CATEGORY_HARASSMENT", "BLOCK_NONE")))
    }

    @Test fun interactionsToggleIsStoredWithoutChangingOtherFields() {
        val form = RunSettingsForm(session).apply { useInteractions = true }
        assertTrue(requireNotNull(form.applyTo(session)).useInteractionsApi)
        form.useInteractions = false
        assertFalse(requireNotNull(form.applyTo(session.copy(useInteractionsApi = true))).useInteractionsApi)
    }

    @Test fun unsupportedControlsKeepOriginalValuesAndCannotBlockUnrelatedSave() {
        val old = session.copy(settings = session.settings.copy(thinking = ThinkingConfig(budgetTokens = 2048),
            safety = listOf(SafetySetting("HARM_CATEGORY_HARASSMENT", "BLOCK_NONE"))),
            tools = ToolsConfig(googleSearch = true, functionDeclarationsJson = "legacy malformed"))
        val form = RunSettingsForm(old).apply {
            functions = "not valid"; search = false; resolution = MediaResolution.LOW
            chooseThinkingMode(ThinkingMode.BUDGET); budget = "invalid"
            safety = emptyList(); temperature = "0.5"
        }
        val saved = requireNotNull(form.applyTo(old, toolsEditable = false, mediaEditable = false,
            safetyEditable = false, thinkingEditable = false))
        assertEquals(old.tools, saved.tools)
        assertEquals(old.settings.thinking, saved.settings.thinking)
        assertEquals(old.settings.safety, saved.settings.safety)
        assertEquals(old.settings.mediaResolution, saved.settings.mediaResolution)
        assertEquals(0.5, requireNotNull(saved.settings.temperature), 0.0)
    }

    @Test fun uneditedImportedSchemaIsNotSilentlyClearedOrValidated() {
        val legacy = session.copy(settings = session.settings.copy(responseMimeType = null, responseSchemaJson = "legacy schema"))
        val form = RunSettingsForm(legacy).apply { temperature = "0.3" }
        val saved = requireNotNull(form.applyTo(legacy))
        assertEquals("legacy schema", saved.settings.responseSchemaJson)
        assertNull(saved.settings.responseMimeType)
        val malformedJson = legacy.copy(settings = legacy.settings.copy(responseMimeType = "application/json"))
        assertEquals("legacy schema", requireNotNull(RunSettingsForm(malformedJson).applyTo(malformedJson)).settings.responseSchemaJson)
    }

    @Test fun structuredOutputAndFunctionDeclarationsMustHaveExpectedJsonShape() {
        val form = RunSettingsForm(session)
        form.chooseResponseFormat(ResponseFormat.JSON)
        form.schema = "[]"
        assertFalse(form.valid())
        form.schema = """{"type":"object"}"""
        form.functions = "true"
        assertFalse(form.valid())
        form.functions = """{"name":"lookup"}"""
        assertTrue(form.valid())
        form.functions = """[{"name":"lookup"}]"""
        val result = requireNotNull(form.applyTo(session))
        assertEquals("application/json", result.settings.responseMimeType)
        assertEquals(form.schema, result.settings.responseSchemaJson)
        assertEquals(form.functions, result.tools.functionDeclarationsJson)
    }

    @Test fun samplingBoundariesAndNonNumericValuesAreRejected() {
        val form = RunSettingsForm(session)
        form.temperature = "2.0"; form.topP = "1.0"
        assertTrue(form.valid())
        form.temperature = "2.1"; assertFalse(form.valid())
        form.temperature = "-0.5"; assertFalse(form.valid())
        form.temperature = "abc"; assertFalse(form.valid())
        form.temperature = "NaN"; assertFalse(form.valid())
        form.temperature = "1.0"
        form.topP = "1.01"; assertFalse(form.valid())
        form.topP = ""
        form.topK = "0"; assertFalse(form.valid())
        form.topK = "-1"; assertFalse(form.valid())
        form.topK = "2.5"; assertFalse(form.valid())
        form.topK = "40"; form.maxTokens = "0"
        assertFalse(form.valid())
        form.maxTokens = "512"; assertTrue(form.valid())
    }

    @Test fun setSafetyReplacesExistingCategoryAndBlankClearsIt() {
        val form = RunSettingsForm(session)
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

    @Test fun uneditedRichSessionRoundTripsIdentically() {
        val rich = session.copy(
            systemInstruction = "Kamu asisten.",
            settings = session.settings.copy(
                temperature = 0.7, stopSequences = listOf("STOP", "END"),
                thinking = ThinkingConfig(level = ThinkingLevel.HIGH, includeThoughts = false),
                responseMimeType = "application/json", responseSchemaJson = "{}",
                safety = listOf(SafetySetting("HARM_CATEGORY_HARASSMENT", "BLOCK_NONE")),
            ),
            tools = ToolsConfig(googleSearch = true, functionDeclarationsJson = "[]"),
        )
        assertEquals(rich, RunSettingsForm(rich).applyTo(rich))
    }

    @Test fun constructorMapsThinkingAndResponseFormatFromSession() {
        val fromLevel = RunSettingsForm(
            session.copy(
                settings = session.settings.copy(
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
            session.copy(
                settings = session.settings.copy(
                    thinking = ThinkingConfig(budgetTokens = 1024),
                    responseMimeType = "text/html",
                ),
            ),
        )
        assertEquals(ThinkingMode.BUDGET, fromBudget.thinkingMode)
        assertEquals("1024", fromBudget.budget)
        assertEquals(ResponseFormat.OTHER, fromBudget.responseFormat)
    }

    @Test fun saverRoundTripsFormAndAcceptsLegacyShorterState() {
        val form = RunSettingsForm(session).apply {
            system = "Sistem"; temperature = "1,25"; topP = "0.5"; topK = "40"; maxTokens = "512"
            stops = "A\nB"; search = true; url = true; functions = "[]"
            chooseThinkingMode(ThinkingMode.BUDGET); budget = "1024"; includeThoughts = false
            resolution = MediaResolution.ULTRA_HIGH
            chooseResponseFormat(ResponseFormat.JSON); schema = "{}"
            setSafety("HARM_CATEGORY_HARASSMENT", "OFF")
            useInteractions = true
        }
        val saver = RunSettingsForm.saver(session)
        val scope = object : SaverScope {
            override fun canBeSaved(value: Any): Boolean = true
        }
        val saved = saver.run { scope.save(form) }!!
        val restored = saver.restore(saved)!!
        assertEquals(form.system, restored.system)
        assertEquals(form.temperature, restored.temperature)
        assertEquals(form.topP, restored.topP)
        assertEquals(form.topK, restored.topK)
        assertEquals(form.maxTokens, restored.maxTokens)
        assertEquals(form.stops, restored.stops)
        assertEquals(form.search, restored.search)
        assertEquals(form.maps, restored.maps)
        assertEquals(form.url, restored.url)
        assertEquals(form.code, restored.code)
        assertEquals(form.functions, restored.functions)
        assertEquals(form.thinkingMode, restored.thinkingMode)
        assertEquals(form.thinkingEdited, restored.thinkingEdited)
        assertEquals(form.level, restored.level)
        assertEquals(form.budget, restored.budget)
        assertEquals(form.includeThoughts, restored.includeThoughts)
        assertEquals(form.resolution, restored.resolution)
        assertEquals(form.responseFormat, restored.responseFormat)
        assertEquals(form.schema, restored.schema)
        assertEquals(form.safety, restored.safety)
        assertTrue(restored.useInteractions)
        assertTrue(restored.responseEdited)

        // State tersimpan versi lama berhenti sebelum useInteractions dan
        // responseEdited: restore jatuh kembali ke sesi untuk keduanya.
        @Suppress("UNCHECKED_CAST")
        val fromLegacy = saver.restore((saved as List<Any>).dropLast(2))!!
        assertEquals(session.useInteractionsApi, fromLegacy.useInteractions)
        assertFalse(fromLegacy.responseEdited)
    }
}
