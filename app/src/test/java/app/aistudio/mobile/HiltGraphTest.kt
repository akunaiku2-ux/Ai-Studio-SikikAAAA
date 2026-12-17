package app.aistudio.mobile

import app.aistudio.mobile.contract.CoreGateway
import app.aistudio.mobile.contract.UiDependencies
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.inject.Inject

/**
 * C.7 — graf Hilt :app nyata: @BindValue memasok CoreGateway palsu, lalu
 * AppModule.provideUiDependencies merakit UiDependencies lengkap lewat
 * PlatformFactory. Menangkap binding hilang/duplikat yang hanya terlihat
 * saat graf dibangun.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class HiltGraphTest {

    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @BindValue
    val fakeCore: CoreGateway = FakeCoreGatewayForApp()

    @Inject
    lateinit var coreGateway: CoreGateway

    @Inject
    lateinit var uiDependencies: UiDependencies

    @Test
    fun hiltGraph_resolvesFakeCoreAndUiDependencies() {
        hiltRule.inject()

        assertSame(fakeCore, coreGateway)
        assertNotNull(uiDependencies.accounts)
        assertNotNull(uiDependencies.preferences)
        assertNotNull(uiDependencies.chats)
        assertNotNull(uiDependencies.models)
        assertNotNull(uiDependencies.library)
        assertNotNull(uiDependencies.templates)
        assertNotNull(uiDependencies.live)
        assertNotNull(uiDependencies.media)
        assertNotNull(uiDependencies.artifacts)
        assertNotNull(uiDependencies.diagnostics)
    }

    @Test
    fun hiltGraph_repositoriesUsableWithoutRust() {
        hiltRule.inject()

        // Repository tidak menyentuh Rust pada jalur ini; graf harus hidup
        // tanpa .so maupun API key (C.7).
        assertTrue(uiDependencies.accounts != null)
        assertTrue(uiDependencies.preferences != null)
    }
}
