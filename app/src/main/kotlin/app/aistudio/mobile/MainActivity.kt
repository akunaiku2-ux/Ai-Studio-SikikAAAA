// STUB-OWNER: platform
package app.aistudio.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import app.aistudio.mobile.platform.PlatformFactory
import app.aistudio.mobile.rustbridge.RustCoreFactory
import app.aistudio.mobile.ui.AiStudioAppRoot

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val core = RustCoreFactory.create(applicationContext)
        val deps = PlatformFactory.createUiDependencies(applicationContext, core)
        setContent {
            AiStudioAppRoot(deps)
        }
    }
}
