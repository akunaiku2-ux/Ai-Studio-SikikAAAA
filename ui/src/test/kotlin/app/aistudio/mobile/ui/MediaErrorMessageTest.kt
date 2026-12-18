package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.CoreError
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaErrorMessageTest {
    @Test fun generationErrorsGiveSafeActionableMessages() {
        assertEquals(R.string.chat_auth_error, mediaGenerationErrorMessage(CoreError.Unauthorized("secret")))
        assertEquals(R.string.chat_auth_error, mediaGenerationErrorMessage(CoreError.Forbidden("secret")))
        assertEquals(R.string.chat_network_error, mediaGenerationErrorMessage(CoreError.Network("secret")))
        assertEquals(R.string.chat_network_error, mediaGenerationErrorMessage(CoreError.Timeout()))
        assertEquals(R.string.chat_quota_error, mediaGenerationErrorMessage(CoreError.RateLimited(30)))
        assertEquals(R.string.media_cancelled, mediaGenerationErrorMessage(CoreError.Cancelled("private partial")))
        assertEquals(R.string.media_failure, mediaGenerationErrorMessage(CoreError.BadRequest("secret")))
        assertEquals(R.string.media_failure, mediaGenerationErrorMessage(CoreError.Parse("secret")))
        assertEquals(R.string.media_failure, mediaGenerationErrorMessage(CoreError.Internal("secret")))
        assertEquals(R.string.media_failure, mediaGenerationErrorMessage(IllegalStateException("secret")))
    }
}
