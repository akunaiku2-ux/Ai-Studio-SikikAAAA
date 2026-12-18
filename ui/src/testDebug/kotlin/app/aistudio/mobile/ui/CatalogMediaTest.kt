package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.MediaEvent
import app.aistudio.mobile.contract.MediaRequest
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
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

    @Test fun imageFixturesHonorEverySupportedAspectRatioAndCount() = runBlocking {
        val media = FakeUiDependencies(CatalogScenario.NORMAL, RuntimeEnvironment.getApplication()).media
        val sizes = mapOf("1:1" to (320 to 320), "3:4" to (240 to 320), "4:3" to (320 to 240),
            "9:16" to (180 to 320), "16:9" to (320 to 180))
        for ((ratio, expected) in sizes) {
            val events = media.generate(MediaRequest.Image("demo-image", "test", ratio, count = 2)).toList()
            assertEquals(MediaEvent.Progress(null), events.first())
            val results = events.drop(1).map { it as MediaEvent.Result }
            assertEquals(2, results.size)
            assertEquals("image/png", results.first().mimeType)
            val bytes = results.first().bytes
            assertArrayEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a), bytes.copyOfRange(0, 8))
            val header = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            assertEquals(expected, header.getInt(16) to header.getInt(20))
            assertArrayEquals(bytes, results.last().bytes)
            assertNotSame(bytes, results.last().bytes)
        }
    }

    @Test fun invalidImageRatioOrCountFailsExplicitly() = runBlocking {
        val media = FakeUiDependencies(CatalogScenario.NORMAL, RuntimeEnvironment.getApplication()).media
        for (request in listOf(MediaRequest.Image("demo", "test", "2:1"), MediaRequest.Image("demo", "test", count = 0),
            MediaRequest.Image("demo", "test", count = 5))) {
            try {
                media.generate(request).toList()
                fail("Expected invalid demo image request")
            } catch (error: CoreError.BadRequest) {
                assertTrue(error.message.orEmpty().contains("gambar"))
            }
        }
    }

    @Test fun videoFixturesMatchTheRequestedRatioAndRemainOffline() = runBlocking {
        val media = FakeUiDependencies(CatalogScenario.NORMAL, RuntimeEnvironment.getApplication()).media
        val landscape = media.generate(MediaRequest.Video("demo-video", "test", "16:9")).toList()
        val portrait = media.generate(MediaRequest.Video("demo-video", "test", "9:16")).toList()
        assertEquals(MediaEvent.Progress(null), landscape.first())
        val horizontal = landscape.last() as MediaEvent.Result
        val vertical = portrait.last() as MediaEvent.Result
        assertEquals("video/mp4", horizontal.mimeType)
        assertEquals("video/mp4", vertical.mimeType)
        assertEquals("ftyp", horizontal.bytes.copyOfRange(4, 8).toString(Charsets.US_ASCII))
        assertEquals("ftyp", vertical.bytes.copyOfRange(4, 8).toString(Charsets.US_ASCII))
        assertEquals(256 to 144, dimensions(horizontal.bytes))
        assertEquals(144 to 256, dimensions(vertical.bytes))
        assertFalse(horizontal.bytes.contentEquals(vertical.bytes))
        assertArrayEquals(horizontal.bytes, (media.generate(MediaRequest.Video("demo-video", "again", "16:9")).toList().last() as MediaEvent.Result).bytes)
    }

    @Test fun invalidVideoRatioFailsExplicitly() = runBlocking {
        try {
            FakeUiDependencies(CatalogScenario.NORMAL, RuntimeEnvironment.getApplication()).media
                .generate(MediaRequest.Video("demo", "test", "1:1")).toList()
            fail("Expected unsupported aspect ratio")
        } catch (error: CoreError.BadRequest) {
            assertTrue(error.message.orEmpty().contains("Rasio"))
        }
    }
    // These generated fixtures use version-zero tkhd atoms with 16.16 fixed-point dimensions.
    private fun dimensions(bytes: ByteArray): Pair<Int, Int> {
        val marker = "tkhd".toByteArray(Charsets.US_ASCII)
        val offset = (0..bytes.size - 88).first { index ->
            marker.indices.all { bytes[index + it] == marker[it] }
        }
        assertEquals(0, bytes[offset + 4].toInt())
        val header = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        return (header.getInt(offset + 80) ushr 16) to (header.getInt(offset + 84) ushr 16)
    }

}
