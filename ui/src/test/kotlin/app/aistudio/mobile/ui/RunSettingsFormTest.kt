package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.ChatSession
import app.aistudio.mobile.contract.MediaResolution
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.ToolsConfig
import org.junit.Assert.*
import org.junit.Test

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
}
