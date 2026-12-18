package app.aistudio.mobile.ui

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AttachmentCopyTest {
    @Test fun copiesAtLimitAndRejectsOverLimitWithoutWritingOverflow() {
        val bytes = byteArrayOf(1, 2, 3, 4)
        val output = ByteArrayOutputStream()
        copyAttachmentBounded(ByteArrayInputStream(bytes), output, 4)
        assertArrayEquals(bytes, output.toByteArray())
        val oversized = ByteArrayOutputStream()
        assertThrows(AttachmentLimitExceeded::class.java) {
            copyAttachmentBounded(ByteArrayInputStream(bytes), oversized, 3)
        }
        assertArrayEquals(byteArrayOf(), oversized.toByteArray())
    }

    @Test fun zeroLengthBulkReadsMakeProgressAndStillEnforceLimit() {
        fun source(): InputStream = object : InputStream() {
            private val data = ByteArrayInputStream(byteArrayOf(10, 20, 30))
            override fun read(b: ByteArray, off: Int, len: Int) = 0
            override fun read() = data.read()
        }
        val output = ByteArrayOutputStream()
        copyAttachmentBounded(source(), output, 3)
        assertArrayEquals(byteArrayOf(10, 20, 30), output.toByteArray())
        val short = ByteArrayOutputStream()
        assertThrows(AttachmentLimitExceeded::class.java) { copyAttachmentBounded(source(), short, 2) }
        assertArrayEquals(byteArrayOf(10, 20), short.toByteArray())
    }

    @Test fun invalidLimitAndProviderFailureAreNotSwallowed() {
        assertThrows(IllegalArgumentException::class.java) {
            copyAttachmentBounded(ByteArrayInputStream(byteArrayOf()), ByteArrayOutputStream(), 0)
        }
        val broken = object : InputStream() { override fun read(): Int = throw IOException("provider failure") }
        assertThrows(IOException::class.java) { copyAttachmentBounded(broken, ByteArrayOutputStream(), 3) }
    }
}
