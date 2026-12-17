package app.aistudio.mobile.rustbridge

import android.content.Context
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.CoreGateway

// STUB-OWNER: rust
// Scaffold awal (Treaty B.3a): gateway stub yang melempar Internal("stub").
// Agen RUST mengganti SELURUH isi file ini dengan binding UniFFI sungguhan
// tanpa menunggu siapa pun. Titik masuknya dibekukan oleh Treaty B.5:
object RustCoreFactory {
    fun create(context: Context): CoreGateway = StubCoreGateway()
}
