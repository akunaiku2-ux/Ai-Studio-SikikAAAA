package app.aistudio.mobile.ui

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
}
