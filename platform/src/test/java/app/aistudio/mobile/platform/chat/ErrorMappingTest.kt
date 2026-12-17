package app.aistudio.mobile.platform.chat

import app.aistudio.mobile.contract.CoreError
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorMappingTest {

    @Test
    fun allCoreErrors_mapToIndonesianMessages() {
        val cases = listOf(
            CoreError.BadRequest("isi salah") to "400",
            CoreError.Unauthorized("token") to "401",
            CoreError.Forbidden("tolak") to "403",
            CoreError.RateLimited(45) to "45",
            CoreError.Network("putus") to "internet",
            CoreError.Timeout() to "waktu",
            CoreError.Cancelled("sebagian") to "Dibatalkan",
            CoreError.Parse("rusak") to "dibaca",
            CoreError.Internal("boom") to "internal",
        )
        for ((error, needle) in cases) {
            val message = ErrorMapping.indonesian(error)
            assertTrue("pesan untuk $error harus mengandung '$needle': $message", message.contains(needle, ignoreCase = true))
        }
    }

    @Test
    fun unknownThrowable_fallsBackToMessage() {
        assertTrue(ErrorMapping.indonesian(IllegalStateException("ada masalah")).contains("ada masalah"))
        assertTrue(ErrorMapping.indonesian(Throwable()).isNotBlank())
    }
}
