package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.MediaEvent
import app.aistudio.mobile.contract.MediaRequest
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class CatalogMediaTest {
    @Test fun speechAndMusicReturnDeterministicPlayablePcmTone() = runBlocking {
        val media = FakeUiDependencies(CatalogScenario.NORMAL).media
        val speech = media.generate(MediaRequest.Speech("demo-audio", "Hello", listOf("" to "Kore"))).toList()
        val music = media.generate(MediaRequest.Music("demo-audio", "Music")).toList()
        assertEquals(MediaEvent.Progress(null), speech.first())
        val audio = speech.last() as MediaEvent.Result
        assertEquals("audio/wav", audio.mimeType)
        assertArrayEquals(audio.bytes, (music.last() as MediaEvent.Result).bytes)
        val bytes = audio.bytes
        assertEquals("RIFF", bytes.copyOfRange(0, 4).toString(Charsets.US_ASCII))
        assertEquals("WAVEfmt ", bytes.copyOfRange(8, 16).toString(Charsets.US_ASCII))
        assertEquals("data", bytes.copyOfRange(36, 40).toString(Charsets.US_ASCII))
        val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(bytes.size - 8, header.getInt(4))
        assertEquals(1, header.getShort(20).toInt()) // PCM
        assertEquals(1, header.getShort(22).toInt()) // mono
        assertEquals(8_000, header.getInt(24))
        assertEquals(16, header.getShort(34).toInt())
        assertEquals(bytes.size - 44, header.getInt(40))
        assertTrue(bytes.drop(44).any { it != 0.toByte() })
    }

    @Test fun failureScenarioEmitsProgressThenFailsWithoutAudio() = runBlocking {
        val events = mutableListOf<MediaEvent>()
        try {
            FakeUiDependencies(CatalogScenario.FAILURE).media
                .generate(MediaRequest.Music("demo-audio", "test")).collect { events += it }
            fail("Expected demo network failure")
        } catch (error: CoreError.Network) {
            assertEquals(listOf(MediaEvent.Progress(null)), events)
        }
    }

    @Test fun videoRemainsExplicitlyUnsupported() = runBlocking {
        try {
            FakeUiDependencies(CatalogScenario.NORMAL).media
                .generate(MediaRequest.Video("demo", "test")).toList()
            fail("Expected unsupported video")
        } catch (error: CoreError.BadRequest) {
            assertTrue(error.message.orEmpty().contains("katalog"))
        }
    }
}
