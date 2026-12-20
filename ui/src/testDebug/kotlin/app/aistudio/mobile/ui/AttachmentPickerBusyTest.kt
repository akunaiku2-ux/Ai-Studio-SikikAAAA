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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aistudio.mobile.designsystem.AiStudioTheme
import androidx.activity.result.ActivityResultCallback
import androidx.activity.result.ActivityResultLauncher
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
        // Callback basi yang terlambat tiba kini tidak cocok dengan
        // pending mana pun dan harus diabaikan.
        registry.dispatchCanceledToCurrent()
        compose.onNodeWithText("picker idle").assertIsDisplayed()
        assertEquals(0, uploaded)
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
        private var currentCallback: ActivityResultCallback<*>? = null
        override fun <I : Any, O : Any> register(
            key: String,
            contract: ActivityResultContract<I, O>,
            callback: ActivityResultCallback<O>,
        ): ActivityResultLauncher<I> {
            currentCallback = callback
            return super.register(key, contract, callback)
        }
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            if (failLaunch) throw ActivityNotFoundException()
            code = requestCode
        }
        fun cancel() {
            check(dispatchResult(checkNotNull(code), Activity.RESULT_CANCELED, null as Intent?))
        }
        // Simulasi pengiriman hasil ke callback yang sedang terdaftar
        // (pasca-restore requestCode lama tidak lagi relevan).
        @Suppress("UNCHECKED_CAST")
        fun dispatchCanceledToCurrent() {
            (currentCallback as? ActivityResultCallback<Any?>)?.onActivityResult(null)
        }
    }
}
