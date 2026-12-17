package app.aistudio.mobile.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tes kompilasi ringan Treaty B.5: semua tipe inti dapat dipakai persis seperti tertulis. */
class ContractCompileTest {

    @Test
    fun coreTypes_constructWithDefaults() {
        val req = GenerateRequest(
            model = "gemini-fake",
            contents = listOf(
                Content("user", listOf(Part.Text("halo", isThought = false, thoughtSignature = "sig"))),
            ),
            settings = RunSettings(thinking = ThinkingConfig(ThinkingLevel.HIGH)),
            tools = ToolsConfig(googleSearch = true),
        )
        assertEquals("gemini-fake", req.model)
        assertEquals(ThinkingLevel.HIGH, req.settings.thinking?.level)
        assertTrue(req.tools.googleSearch)
        assertEquals(4, ThinkingLevel.entries.size)
        assertEquals(5, MediaResolution.entries.size)
        assertEquals(5, ThemeMode.entries.size)
        assertEquals(2, DriveScopeMode.entries.size)
    }

    @Test
    fun errorHierarchy_sealedBranches() {
        val errors: List<CoreError> = listOf(
            CoreError.BadRequest("x"),
            CoreError.Unauthorized("x"),
            CoreError.Forbidden("x"),
            CoreError.RateLimited(30),
            CoreError.Network("x"),
            CoreError.Timeout(),
            CoreError.Cancelled("sebagian"),
            CoreError.Parse("x"),
            CoreError.Internal("x"),
        )
        assertEquals(9, errors.size)
        assertEquals("429", CoreError.RateLimited(null).message)
    }

    @Test
    fun authAndPreferences_defaults() {
        assertEquals(null, AuthContext().apiKey)
        val prefs = UiPreferences()
        assertEquals(ThemeMode.SYSTEM, prefs.themeMode)
        assertTrue(prefs.dynamicColor)
    }
}
