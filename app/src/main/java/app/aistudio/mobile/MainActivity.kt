package app.aistudio.mobile

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import app.aistudio.mobile.contract.UiDependencies
import app.aistudio.mobile.platform.auth.DriveAuthBridge
import app.aistudio.mobile.ui.AiStudioAppRoot
import app.aistudio.mobile.work.ModelRefreshScheduler
import app.aistudio.mobile.work.SyncScheduler
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Titik rakit akhir (C.6): deps dibangun AppModule dari RustCoreFactory.create
 * + PlatformFactory.createUiDependencies. Cold start ringan: tidak ada pekerjaan
 * berat di main thread sebelum setContent.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var deps: UiDependencies

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        SyncScheduler.enqueuePeriodicSync(this)
        ModelRefreshScheduler.enqueuePeriodicModelRefresh(this)
        setContent {
            AiStudioAppRoot(deps)
        }
    }

    @Deprecated("Dialihkan ke DriveAuthBridge untuk hasil AuthorizationClient Drive")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        DriveAuthBridge.handleResult(requestCode, resultCode, data)
    }
}
