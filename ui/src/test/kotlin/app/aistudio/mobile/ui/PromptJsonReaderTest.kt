package app.aistudio.mobile.ui

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.charset.CharacterCodingException
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PromptJsonReaderTest {
    @Test fun decodesUtf8AndRemovesOptionalBom() {
        val text = "{\"judul\":\"Café 🌿\"}"
        val bytes = ("\uFEFF" + text).toByteArray(Charsets.UTF_8)
        assertEquals(text, readPromptJson(ByteArrayInputStream(bytes), bytes.size))
    }

    @Test fun byteLimitIncludesMultibyteCharactersAndAcceptsExactBoundary() {
        val bytes = "éé".toByteArray(Charsets.UTF_8)
        assertEquals("éé", readPromptJson(ByteArrayInputStream(bytes), 4))
        assertThrows(JsonSizeLimit::class.java) { readPromptJson(ByteArrayInputStream(bytes), 3) }
        assertThrows(IllegalArgumentException::class.java) { readPromptJson(ByteArrayInputStream(bytes), 0) }
    }

    @Test fun rejectsMalformedUtf8RatherThanSilentlyReplacingBytes() {
        assertThrows(CharacterCodingException::class.java) {
            readPromptJson(ByteArrayInputStream(byteArrayOf(0xC3.toByte(), 0x28)))
        }
    }

    @Test fun zeroLengthProviderReadStillMakesProgressAndHonorsLimit() {
        fun provider(): InputStream = object : InputStream() {
            private val data = ByteArrayInputStream("abcd".toByteArray())
            override fun read(b: ByteArray, off: Int, len: Int) = 0
            override fun read() = data.read()
        }
        assertEquals("abcd", readPromptJson(provider(), 4))
        assertThrows(JsonSizeLimit::class.java) { readPromptJson(provider(), 3) }
    }
    @Test fun zeroLengthProviderAtImmediateEndReturnsEmpty() {
        // Provider yang read(buffer) selalu 0 dan read() langsung -1:
        // jalur fallback berakhir tanpa satu byte pun dibaca.
        val provider = object : InputStream() {
            override fun read(b: ByteArray, off: Int, len: Int) = 0
            override fun read() = -1
        }
        assertEquals("", readPromptJson(provider, 4))
    }

    @Test fun cancellationAfterProviderReadStopsBeforeDecoding() {
        var cancelled = false
        val provider = object : InputStream() {
            override fun read(): Int = error("Unexpected single-byte read")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                b[off] = '{'.code.toByte()
                cancelled = true
                return 1
            }
        }
        assertThrows(CancellationException::class.java) {
            readPromptJson(provider, 100) { if (cancelled) throw CancellationException("cancelled") }
        }
    }

    @Test fun cancellationAfterFallbackReadStopsBeforeDecoding() {
        var cancelled = false
        val provider = object : InputStream() {
            override fun read(b: ByteArray, off: Int, len: Int) = 0
            override fun read(): Int { cancelled = true; return '{'.code }
        }
        assertThrows(CancellationException::class.java) {
            readPromptJson(provider, 100) { if (cancelled) throw CancellationException("cancelled") }
        }
    }

}
