package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.MediaRequest
import org.junit.Assert.*
import org.junit.Test

class MediaRequestTest {
    private val first = "A" to "Kore"
    private val second = "B" to "Puck"

    @Test fun videoUsesLandscapeOrPortraitConfiguration() {
        assertEquals(MediaRequest.Video("model", "prompt", "16:9"),
            buildMediaRequest(MediaMode.VIDEO, "model", " prompt ", false, false, first, second))
        assertEquals(MediaRequest.Video("model", "prompt", "9:16"),
            buildMediaRequest(MediaMode.VIDEO, "model", "prompt", true, false, first, second))
    }

    @Test fun speechRequiresDistinctSpeakerNamesOnlyInMultiSpeakerMode() {
        assertNull(buildMediaRequest(MediaMode.SPEECH, "m", "text", false, true, first, " a " to "Puck"))
        assertEquals(MediaRequest.Speech("m", "text", listOf(first, second)),
            buildMediaRequest(MediaMode.SPEECH, "m", "text", false, true, first, second))
    }
}
