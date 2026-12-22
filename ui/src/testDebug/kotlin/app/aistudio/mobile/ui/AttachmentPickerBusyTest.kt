package app.aistudio.mobile.ui

import android.app.Activity
import android.content.Intent
import android.content.ActivityNotFoundException
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.app.ActivityOptionsCompat
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aistudio.mobile.designsystem.AiStudioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AttachmentPickerBusyTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun cancelledDocumentPickerReleasesBusyState() {
        val registry = RecordingRegistry()
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        var busy by mutableStateOf(false)
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                    AttachmentPicker(deps.chats, enabled = true, onUploaded = {}, onBusy = { busy = it })
                    Text(if (busy) "picker busy" else "picker idle")
                }
            }
        }
        compose.onNodeWithText(text(R.string.attachment_add)).performClick()
        compose.onNodeWithText(text(R.string.attachment_gallery)).performClick()
        compose.onNodeWithText("picker busy").assertIsDisplayed()
        compose.runOnIdle { registry.cancel() }
        compose.onNodeWithText("picker idle").assertIsDisplayed()
    }

    @Test fun unavailablePickerReleasesBusyAndShowsError() {
        val registry = RecordingRegistry(failLaunch = true)
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        var busy by mutableStateOf(false)
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                    AttachmentPicker(deps.chats, enabled = true, onUploaded = {}, onBusy = { busy = it })
                    Text(if (busy) "picker busy" else "picker idle")
                }
            }
        }
        compose.onNodeWithText(text(R.string.attachment_add)).performClick()
        compose.onNodeWithText(text(R.string.attachment_gallery)).performClick()
        compose.onNodeWithText("picker idle").assertIsDisplayed()
        compose.onNodeWithText(text(R.string.attachment_error)).assertIsDisplayed()
    }

    // Issue #335: pending picker yang pulih dari saved-state tanpa
    // peluncuran di komposisi ini menawarkan recovery eksplisit; callback
    // basi setelahnya tidak boleh diterima sebagai permintaan baru.
    @Test fun restoredPendingPickerRecoveryUnlocksAndIgnoresStaleCallback() {
        val registry = RecordingRegistry()
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        var busy by mutableStateOf(false)
        var uploaded = 0
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                    AttachmentPicker(deps.chats, enabled = true, onUploaded = { uploaded++ }, onBusy = { busy = it })
                    Text(if (busy) "picker busy" else "picker idle")
                }
            }
        }
        compose.onNodeWithText(text(R.string.attachment_add)).performClick()
        compose.onNodeWithText(text(R.string.attachment_gallery)).performClick()
        compose.onNodeWithText("picker busy").assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        // Pending pulih (seperti process-death): tetap terkunci, tetapi
        // jalan keluar eksplisit ditawarkan.
        compose.onNodeWithText("picker busy").assertIsDisplayed()
        compose.onNodeWithText(text(R.string.attachment_picker_recover)).performClick()
        compose.onNodeWithText("picker idle").assertIsDisplayed()
        // The old document launcher cannot be reused while its result is
        // outstanding. The independent camera picker remains available.
        compose.onNodeWithText(text(R.string.attachment_add)).performClick()
        compose.onNodeWithText(text(R.string.attachment_gallery)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.attachment_document)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.attachment_camera)).assertIsEnabled()
        registry.dispatchCanceledToCurrent()
        compose.onNodeWithText("picker idle").assertIsDisplayed()
        compose.onNodeWithText(text(R.string.attachment_gallery)).assertIsEnabled()
        assertEquals(0, uploaded)
    }

    // Setelah recovery eksplisit, peringatan "picker lama masih menunggu"
    // diumumkan sebagai polite live region agar pengguna TalkBack tahu
    // jenis pemilih itu nonaktif sementara.
    @Test fun abandonedPickerWarningIsAnnouncedAsPoliteLiveRegion() {
        val registry = RecordingRegistry()
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        var busy by mutableStateOf(false)
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                    AttachmentPicker(deps.chats, enabled = true, onUploaded = {}, onBusy = { busy = it })
                    Text(if (busy) "picker busy" else "picker idle")
                }
            }
        }
        compose.onNodeWithText(text(R.string.attachment_add)).performClick()
        compose.onNodeWithText(text(R.string.attachment_gallery)).performClick()
        compose.onNodeWithText("picker busy").assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(text(R.string.attachment_picker_recover)).performClick()
        compose.onNodeWithText("picker idle").assertIsDisplayed()
        val warning = compose.onNodeWithText(text(R.string.attachment_picker_waiting_old))
        warning.assertIsDisplayed()
        assertEquals(
            LiveRegionMode.Polite,
            warning.fetchSemanticsNode().config[SemanticsProperties.LiveRegion],
        )
    }

    @Test fun restoredPendingPickerStillCompletesOnMatchingCallback() {
        val registry = RecordingRegistry()
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        var busy by mutableStateOf(false)
        var uploaded = 0
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                    AttachmentPicker(deps.chats, enabled = true, onUploaded = { uploaded++ }, onBusy = { busy = it })
                    Text(if (busy) "picker busy" else "picker idle")
                }
            }
        }
        compose.onNodeWithText(text(R.string.attachment_add)).performClick()
        compose.onNodeWithText(text(R.string.attachment_gallery)).performClick()
        compose.onNodeWithText("picker busy").assertIsDisplayed()
        // Rotasi/recreation normal: callback yang cocok tetap menyelesaikan
        // pending walau tombol recovery sempat muncul.
        restoration.emulateSavedInstanceStateRestore()
        registry.dispatchCanceledToCurrent()
        compose.onNodeWithText("picker idle").assertIsDisplayed()
        assertEquals(0, uploaded)
    }

    private class RecordingRegistry(private val failLaunch: Boolean = false) : ActivityResultRegistry() {
        private var code: Int? = null
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            if (failLaunch) throw ActivityNotFoundException()
            code = requestCode
        }
        fun cancel() {
            check(dispatchResult(checkNotNull(code), Activity.RESULT_CANCELED, null as Intent?))
        }
        // Simulasi pengiriman hasil ke callback yang sedang terdaftar:
        // register() bersifat final sehingga requestCode terkini dibaca
        // dari peta internal registry (nama field internal bervariasi
        // antar versi androidx, jadi dicari dari tipe Map<String, Int>).
        // Kedua launcher (dokumen+kamera) terdaftar; dispatch ke semua
        // kode aman karena callback produksi menyaring berdasarkan
        // pending==kind.
        fun dispatchCanceledToCurrent() {
            for (requestCode in currentRequestCodes()) {
                dispatchResult(requestCode, Activity.RESULT_CANCELED, null as Intent?)
            }
        }

        private fun currentRequestCodes(): List<Int> {
            var cls: Class<*>? = ActivityResultRegistry::class.java
            while (cls != null) {
                for (field in cls.declaredFields) {
                    if (!Map::class.java.isAssignableFrom(field.type)) continue
                    runCatching { field.isAccessible = true }.onFailure { continue }
                    val map = runCatching { field.get(this) as? Map<*, *> }.getOrNull() ?: continue
                    val ints = map.values.filterIsInstance<Int>()
                    if (ints.isNotEmpty() && ints.size == map.size) return ints
                }
                cls = cls.superclass
            }
            throw IllegalStateException("ActivityResultRegistry request-code map not found")
        }
    }
}
