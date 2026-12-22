package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.CoreError
import java.nio.charset.CharacterCodingException
import org.junit.Assert.assertEquals
import org.junit.Test

// Pemetaan galat ke pesan pengguna yang aman: setiap jenis CoreError
// (dan galat tak terduga) harus jatuh ke pesan umum yang dapat
// ditindaklanjuti tanpa pernah membocorkan detail dari repository.
class SafeErrorMessagesTest {

    @Test fun mediaGenerationMessagesMapEveryErrorKindSafely() {
        assertEquals(R.string.chat_auth_error, mediaGenerationErrorMessage(CoreError.Unauthorized("secret")))
        assertEquals(R.string.chat_auth_error, mediaGenerationErrorMessage(CoreError.Forbidden("secret")))
        assertEquals(R.string.chat_network_error, mediaGenerationErrorMessage(CoreError.Network("secret")))
        assertEquals(R.string.chat_network_error, mediaGenerationErrorMessage(CoreError.Timeout()))
        assertEquals(R.string.chat_quota_error, mediaGenerationErrorMessage(CoreError.RateLimited(null)))
        assertEquals(R.string.media_cancelled, mediaGenerationErrorMessage(CoreError.Cancelled("partial")))
        assertEquals(R.string.media_failure, mediaGenerationErrorMessage(CoreError.BadRequest("secret")))
        assertEquals(R.string.media_failure, mediaGenerationErrorMessage(CoreError.Parse("secret")))
        assertEquals(R.string.media_failure, mediaGenerationErrorMessage(IllegalStateException("secret")))
    }

    @Test fun jsonTransferMessagesMapEveryErrorKindSafely() {
        assertEquals(R.string.settings_auth_error, jsonTransferErrorMessage(CoreError.Unauthorized("secret")))
        assertEquals(R.string.settings_auth_error, jsonTransferErrorMessage(CoreError.Forbidden("secret")))
        assertEquals(R.string.chat_network_error, jsonTransferErrorMessage(CoreError.Network("secret")))
        assertEquals(R.string.chat_network_error, jsonTransferErrorMessage(CoreError.Timeout()))
        assertEquals(R.string.chat_quota_error, jsonTransferErrorMessage(CoreError.RateLimited(5)))
        assertEquals(R.string.settings_json_invalid, jsonTransferErrorMessage(CoreError.Parse("secret")))
        assertEquals(R.string.settings_json_invalid, jsonTransferErrorMessage(CharacterCodingException()))
        assertEquals(R.string.settings_json_permission, jsonTransferErrorMessage(SecurityException("secret")))
        assertEquals(R.string.settings_json_failure, jsonTransferErrorMessage(CoreError.BadRequest("secret")))
        assertEquals(R.string.settings_json_failure, jsonTransferErrorMessage(IllegalStateException("secret")))
    }
}
