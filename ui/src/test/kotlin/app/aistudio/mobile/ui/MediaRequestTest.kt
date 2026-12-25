package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.MediaRequest
import org.junit.Assert.*
import org.junit.Test

class MediaRequestTest {
    private val first = "A" to "Kore"
    private val second = "B" to "Puck"

    @Test fun videoUsesLandscapeOrPortraitConfiguration() {
        assertEquals(MediaRequest.Video("model", "prompt", "16:9"),
            buildMediaRequest(MediaMode.VIDEO, "model", " prompt ", "16:9", false, first, second))
        assertEquals(MediaRequest.Video("model", "prompt", "9:16"),
            buildMediaRequest(MediaMode.VIDEO, "model", "prompt", "9:16", false, first, second))
    }

    @Test fun imageSupportsCommonAspectRatiosAndRejectsInvalidValues() {
        assertEquals(MediaRequest.Image("model", "prompt", "4:3"),
            buildMediaRequest(MediaMode.IMAGE, "model", "prompt", "4:3", false, first, second))
        assertNull(buildMediaRequest(MediaMode.IMAGE, "model", "prompt", "invalid", false, first, second))
        assertNull(buildMediaRequest(MediaMode.VIDEO, "model", "prompt", "4:3", false, first, second))
    }

    @Test fun blankModelOrBlankPromptIsRejectedInEveryMode() {
        assertNull(buildMediaRequest(MediaMode.IMAGE, null, "prompt", "4:3", false, first, second))
        assertNull(buildMediaRequest(MediaMode.IMAGE, "  ", "prompt", "4:3", false, first, second))
        assertNull(buildMediaRequest(MediaMode.VIDEO, "model", "   ", "16:9", false, first, second))
        assertNull(buildMediaRequest(MediaMode.MUSIC, "model", "", "1:1", false, first, second))
    }

    @Test fun musicModeBuildsTrimmedMusicRequest() {
        assertEquals(MediaRequest.Music("model", "prompt"),
            buildMediaRequest(MediaMode.MUSIC, "model", " prompt ", "16:9", false, first, second))
    }

    @Test fun speechSingleSpeakerUsesEmptyFirstSpeakerName() {
        assertEquals(MediaRequest.Speech("m", "text", listOf("" to "Kore")),
            buildMediaRequest(MediaMode.SPEECH, "m", "text", "1:1", false, first, second))
    }

    @Test fun speechMultiSpeakerRejectsBlankOrIdenticalVoices() {
        assertNull(buildMediaRequest(MediaMode.SPEECH, "m", "text", "1:1", true, "  " to "Kore", second))
        assertNull(buildMediaRequest(MediaMode.SPEECH, "m", "text", "1:1", true, first, "A" to "Puck"))
    }

    @Test fun speechRequiresDistinctSpeakerNamesOnlyInMultiSpeakerMode() {
        assertNull(buildMediaRequest(MediaMode.SPEECH, "m", "text", "1:1", true, first, " a " to "Puck"))
        assertEquals(MediaRequest.Speech("m", "text", listOf(first, second)),
            buildMediaRequest(MediaMode.SPEECH, "m", "text", "1:1", true, first, second))
    }
}
