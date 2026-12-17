package app.aistudio.mobile.platform

import android.content.Context
import app.aistudio.mobile.contract.CoreGateway
import app.aistudio.mobile.contract.UiDependencies

// STUB-OWNER: platform
object PlatformFactory {
    fun createUiDependencies(context: Context, core: CoreGateway): UiDependencies =
        error("Platform dependencies are not installed")
}
