package app.aistudio.mobile.rustbridge

import android.content.Context
import app.aistudio.mobile.contract.CoreGateway

object RustCoreFactory {
    @Volatile
    private var cached: CoreGateway? = null

    fun create(context: Context): CoreGateway {
        context.applicationContext
        return cached ?: synchronized(this) {
            cached ?: JvmCoreGateway().also { cached = it }
        }
    }
}
