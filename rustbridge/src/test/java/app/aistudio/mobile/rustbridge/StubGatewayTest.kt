package app.aistudio.mobile.rustbridge

import app.aistudio.mobile.contract.AuthContext
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.GenerateRequest
import app.aistudio.mobile.contract.Content
import app.aistudio.mobile.contract.Part
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class StubGatewayTest {

    private val gateway = StubCoreGateway()

    @Test
    fun generate_throwsInternalStub() = runBlocking {
        try {
            gateway.generate(AuthContext(), GenerateRequest("m", contents = listOf(Content("user", listOf(Part.Text("x"))))))
            fail("harus melempar CoreError.Internal")
        } catch (e: CoreError.Internal) {
            assertTrue(e.detail.contains("stub"))
        }
    }

    @Test
    fun stream_throwsInternalStubOnCollect() = runBlocking {
        var caught: CoreError.Internal? = null
        try {
            gateway.streamGenerate(AuthContext(), GenerateRequest("m", contents = emptyList())).toList()
        } catch (e: CoreError.Internal) {
            caught = e
        }
        assertTrue(caught != null)
    }

    @Test
    fun sha256Hex_emptyVector() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            gateway.sha256Hex(ByteArray(0)),
        )
    }

    @Test
    fun estimateTokensLocal_growsWithText() {
        assertEquals(0, gateway.estimateTokensLocal(""))
        assertTrue(gateway.estimateTokensLocal("12345678") >= 2)
    }
}
