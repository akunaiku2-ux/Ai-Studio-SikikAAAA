package app.aistudio.mobile.ui

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.charset.CharacterCodingException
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
}
