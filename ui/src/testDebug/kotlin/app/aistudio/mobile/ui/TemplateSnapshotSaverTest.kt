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
        val restored = TemplateSnapshotSaver.restore(TemplateSnapshotSaver.save(template)!!)
        assertEquals(template, restored)
        assertTrue(restored != null && !restored.isLightBaseline())
    }

    @Test fun largeContentSavesLightBaselineWithOnlyIdAndRevision() {
        val large = smallTemplate().copy(
            userPrompt = "x".repeat(TEMPLATE_SNAPSHOT_MAX_CHARS + 1),
            revision = 9,
        )
        val bundle = TemplateSnapshotSaver.save(large)!!
        // Konten besar tidak boleh ikut masuk Bundle sama sekali.
        assertNull(bundle.getString("prompt"))
        assertNull(bundle.getString("system"))
        assertNull(bundle.getString("schema"))
        assertTrue(bundle.getBoolean("light"))
        val restored = TemplateSnapshotSaver.restore(bundle)!!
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
        val bundle = TemplateSnapshotSaver.save(large)!!
        assertTrue(bundle.getBoolean("light"))
        assertNull(bundle.getStringArrayList("stops"))
    }

    @Test fun lightBundleWithoutRevisionOrIdFailsClosed() {
        val noRevision = Bundle().apply {
            putString("id", "tpl-1")
            putBoolean("light", true)
        }
        assertNull(TemplateSnapshotSaver.restore(noRevision))
        val noId = Bundle().apply {
            putLong("revision", 3)
            putBoolean("light", true)
        }
        assertNull(TemplateSnapshotSaver.restore(noId))
    }

    @Test fun nullTemplateRoundTripsToNull() {
        val bundle = TemplateSnapshotSaver.save(null)!!
        assertNull(TemplateSnapshotSaver.restore(bundle))
    }
}
