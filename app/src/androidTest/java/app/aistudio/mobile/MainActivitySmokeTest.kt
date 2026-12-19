package app.aistudio.mobile

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Smoke test instrumentasi (job `emulator-smoke`, dispatch-only — D45/B-7):
 * meluncurkan [MainActivity] nyata di emulator (APK arm64 dijalankan lewat
 * native bridge image x86_64). Ini satu-satunya tes
 * yang melewati jalur produksi penuh di runtime Android sungguhan:
 * Hilt graph (AiStudioApplication) -> RustCoreFactory.create (memuat
 * libaistudio_core.so arm64-v8a) -> PlatformFactory (Room/Keystore) ->
 * AiStudioAppRoot. Kegagalan native-load atau wiring aplikasi gagal di sini,
 * bukan lolos dari tes JVM/Robolectric.
 */
@RunWith(AndroidJUnit4::class)
class MainActivitySmokeTest {

    @Test
    fun mainActivity_launchesAndResumes() {
        val startedAtNanos = System.nanoTime()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // Pompa looper utama sampai idle: resume activity terjadi sebelum
            // assertion lifecycle (tanpa mereferensikan ActivityScenario.State).
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                assertFalse(activity.isFinishing)
                assertFalse(activity.isDestroyed)
                assertTrue(activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
            }
        }
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAtNanos)
        System.err.println("MainActivitySmokeTest: launch+resume dalam $elapsedMs ms (emulator)")
    }
}
