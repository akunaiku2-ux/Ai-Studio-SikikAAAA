package app.aistudio.mobile.rustbridge

import android.content.Context
import app.aistudio.mobile.contract.CoreGateway
import uniffi.aistudio_core.FfiCoreBridge

object RustCoreFactory {
    @Volatile
    private var cached: CoreGateway? = null

    fun create(context: Context): CoreGateway {
        // Keep context reference unused beyond contract compatibility; TLS uses bundled webpki-roots.
        context.applicationContext
        return cached ?: synchronized(this) {
            cached ?: RustCoreGateway(mapErrors { UniffiNativeBridge(FfiCoreBridge()) }).also {
                cached = it
            }
        }
    }
}
