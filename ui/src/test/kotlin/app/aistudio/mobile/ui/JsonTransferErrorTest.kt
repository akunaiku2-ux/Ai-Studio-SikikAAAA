package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.CoreError
import org.junit.Assert.assertEquals
import org.junit.Test

class JsonTransferErrorTest {
    @Test fun messagesDistinguishRecoverableFailuresWithoutExposingDetails() {
        assertEquals(R.string.settings_auth_error, jsonTransferErrorMessage(CoreError.Unauthorized("private")))
        assertEquals(R.string.settings_auth_error, jsonTransferErrorMessage(CoreError.Forbidden("private")))
        assertEquals(R.string.chat_network_error, jsonTransferErrorMessage(CoreError.Network("private")))
        assertEquals(R.string.chat_network_error, jsonTransferErrorMessage(CoreError.Timeout()))
        assertEquals(R.string.chat_quota_error, jsonTransferErrorMessage(CoreError.RateLimited(10)))
        assertEquals(R.string.settings_json_invalid, jsonTransferErrorMessage(CoreError.Parse("private")))
        assertEquals(R.string.settings_json_invalid, jsonTransferErrorMessage(java.nio.charset.MalformedInputException(1)))
        assertEquals(R.string.settings_json_permission, jsonTransferErrorMessage(SecurityException("private")))
        assertEquals(R.string.settings_json_failure, jsonTransferErrorMessage(IllegalArgumentException("private")))
    }
}
