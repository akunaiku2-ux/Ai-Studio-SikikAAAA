package app.aistudio.mobile

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.StudioChunk
import app.aistudio.mobile.rustbridge.RustCoreFactory
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the actual UniFFI boundary on Android, without accounts or network. */
@RunWith(AndroidJUnit4::class)
class NativePromptCodecTest {
    @Test
    fun reconstructedTextChunksKeepTheirMetadataWhenAppending() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val core = RustCoreFactory.create(context)
        val input = """
            {"chunkedPrompt":{"chunks":[
              {"role":"user","text":"hello","future":"one"},
              {"role":"model","text":"thinking","isThought":true,"future":"two"},
              {"role":"user","text":"","future":"three"}
            ]}}
        """.trimIndent()
        val parsed = core.parsePromptJson(input)
        assertEquals(3, parsed.chunks.size)
        val reconstructed = parsed.chunks.mapIndexed { index, chunk ->
            val text = requireNotNull(chunk.text)
            chunk.copy(
                text = if (index == 0) text else null,
                parts = listOf(Part.Text(text, isThought = chunk.isThought)),
            )
        }
        val appended = parsed.copy(
            chunks = reconstructed + StudioChunk("model", "reply", false, emptyList()),
        )
        val chunks = JSONObject(core.serializePromptJson(appended))
            .getJSONObject("chunkedPrompt").getJSONArray("chunks")
        assertEquals(4, chunks.length())
        assertEquals("one", chunks.getJSONObject(0).getString("future"))
        assertEquals("two", chunks.getJSONObject(1).getString("future"))
        assertEquals("three", chunks.getJSONObject(2).getString("future"))
        assertEquals("reply", chunks.getJSONObject(3).getString("text"))

        val moved = appended.copy(chunks = appended.chunks.toMutableList().apply {
            val first = this[0]
            this[0] = this[1]
            this[1] = first
        })
        try {
            core.serializePromptJson(moved)
            fail("expected misaligned metadata to be rejected")
        } catch (_: CoreError.BadRequest) {
            // Correct: do not silently attach the indexed metadata to another chunk.
        }
    }
}
