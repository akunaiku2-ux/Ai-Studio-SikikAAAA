package app.aistudio.mobile

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.aistudio.mobile.di.AppModule
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * C.7 — graf :app: AppModule.provideUiDependencies nyata (dengan
 * CoreGateway palsu) harus merakit UiDependencies lengkap lewat
 * PlatformFactory tanpa Rust sungguhan dan tanpa API key. Resolusi
 * binding Hilt antar-modul terbukti oleh assembleDebug (KSP main) di CI;
 * tes ini memverifikasi rantai runtime modul -> factory -> repository.
 * Pendekatan @HiltAndroidTest gagal KSP PROCESSING_ERROR (lihat DECISIONS D19).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34]) // runtime dipin offline via Gradle (Issue #47); Robolectric 4.15.1 maks SDK 35 < targetSdk 36
class AppModuleGraphTest {

    @Test
    fun appModuleGraph_allRepositoriesAssembled() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fake = FakeCoreGatewayForApp()

        val deps = AppModule.provideUiDependencies(context, fake)

        assertNotNull(deps.accounts)
        assertNotNull(deps.preferences)
        assertNotNull(deps.chats)
        assertNotNull(deps.models)
        assertNotNull(deps.library)
        assertNotNull(deps.templates)
        assertNotNull(deps.live)
        assertNotNull(deps.media)
        assertNotNull(deps.artifacts)
        assertNotNull(deps.diagnostics)
        assertNotNull(deps.markdown)
    }
}
