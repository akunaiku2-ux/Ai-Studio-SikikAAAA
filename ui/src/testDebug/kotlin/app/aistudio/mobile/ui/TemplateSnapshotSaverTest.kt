package app.aistudio.mobile.ui

import android.os.Bundle
import app.aistudio.mobile.contract.MediaResolution
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.SafetySetting
import app.aistudio.mobile.contract.ThinkingConfig
import app.aistudio.mobile.contract.ThinkingLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TemplateSnapshotSaverTest {
    private fun smallTemplate() = PromptTemplate(
        id = "tpl-1",
        title = "Ringkas",
        category = "Produktivitas",
        systemInstruction = "Kamu asisten ringkas.",
        userPrompt = "Ringkas teks berikut.",
        settings = RunSettings(
            temperature = 0.7,
            topP = 0.9,
            topK = 40,
            maxOutputTokens = 2048,
            stopSequences = listOf("STOP", "END"),
            thinking = ThinkingConfig(level = ThinkingLevel.HIGH, budgetTokens = 1024, includeThoughts = true),
            mediaResolution = MediaResolution.HIGH,
            responseMimeType = "application/json",
            responseSchemaJson = """{"type":"object"}""",
            safety = listOf(SafetySetting("HARASSMENT", "BLOCK_MEDIUM_AND_ABOVE")),
        ),
        revision = 7,
    )

    @Test fun smallTemplateRoundTripsExactly() {
        val template = smallTemplate()
        val restored = bundleToTemplate(templateToBundle(template)!!)
        assertEquals(template, restored)
        assertTrue(restored != null && !restored.isLightBaseline())
    }

    @Test fun largeContentSavesLightBaselineWithOnlyIdAndRevision() {
        val large = smallTemplate().copy(
            userPrompt = "x".repeat(TEMPLATE_SNAPSHOT_MAX_CHARS + 1),
            revision = 9,
        )
        val bundle = templateToBundle(large)!!
        // Konten besar tidak boleh ikut masuk Bundle sama sekali.
        assertNull(bundle.getString("prompt"))
        assertNull(bundle.getString("system"))
        assertNull(bundle.getString("schema"))
        assertTrue(bundle.getBoolean("light"))
        val restored = bundleToTemplate(bundle)!!
        assertEquals(large.id, restored.id)
        assertEquals(9L, restored.revision)
        assertTrue(restored.isLightBaseline())
    }

    @Test fun largeStopSequencesAloneTriggerLightBaseline() {
        val large = smallTemplate().copy(
            settings = smallTemplate().settings.copy(
                stopSequences = listOf("s".repeat(TEMPLATE_SNAPSHOT_MAX_CHARS + 1)),
            ),
        )
        val bundle = templateToBundle(large)!!
        assertTrue(bundle.getBoolean("light"))
        assertNull(bundle.getStringArrayList("stops"))
    }

    @Test fun lightBundleWithoutRevisionOrIdFailsClosed() {
        val noRevision = Bundle().apply {
            putString("id", "tpl-1")
            putBoolean("light", true)
        }
        assertNull(bundleToTemplate(noRevision))
        val noId = Bundle().apply {
            putLong("revision", 3)
            putBoolean("light", true)
        }
        assertNull(bundleToTemplate(noId))
    }

    @Test fun snapshotCharsSumsAllFieldsWithPerEntryOverhead() {
        // id 5 + title 7 + category 13 + system 21 + prompt 21 + mime 16 + schema 17
        // + stops ("STOP" 4+16, "END" 3+16) + safety ("HARASSMENT" 10 + threshold 22 + 16).
        val expected = 5L + 7 + 13 + 21 + 21 + 16 + 17 + (4 + 16) + (3 + 16) + (10 + 22 + 16)
        assertEquals(expected, smallTemplate().snapshotChars())
        val minimal = PromptTemplate(
            id = "a", title = "", category = "", systemInstruction = null,
            userPrompt = "", settings = RunSettings(),
        )
        assertEquals(1L, minimal.snapshotChars())
    }

    @Test fun snapshotCharsAtExactLimitStaysFullAndAboveLimitGoesLight() {
        val atLimit = PromptTemplate(
            id = "a", title = "", category = "", systemInstruction = null,
            userPrompt = "x".repeat(TEMPLATE_SNAPSHOT_MAX_CHARS - 1), settings = RunSettings(),
        )
        assertEquals(TEMPLATE_SNAPSHOT_MAX_CHARS.toLong(), atLimit.snapshotChars())
        val fullBundle = templateToBundle(atLimit)!!
        assertTrue(!fullBundle.getBoolean("light"))
        assertEquals(TEMPLATE_SNAPSHOT_MAX_CHARS - 1, fullBundle.getString("prompt")!!.length)

        val aboveLimit = atLimit.copy(userPrompt = "x".repeat(TEMPLATE_SNAPSHOT_MAX_CHARS))
        assertEquals(TEMPLATE_SNAPSHOT_MAX_CHARS + 1L, aboveLimit.snapshotChars())
        val lightBundle = templateToBundle(aboveLimit)!!
        assertTrue(lightBundle.getBoolean("light"))
        assertNull(lightBundle.getString("prompt"))
    }

    @Test fun nullTemplateRoundTripsToNull() {
        val bundle = templateToBundle(null)!!
        assertNull(bundleToTemplate(bundle))
    }
}
