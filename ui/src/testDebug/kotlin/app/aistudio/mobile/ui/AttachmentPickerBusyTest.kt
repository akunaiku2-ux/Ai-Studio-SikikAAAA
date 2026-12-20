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
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aistudio.mobile.designsystem.AiStudioTheme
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

    private class RecordingRegistry(private val failLaunch: Boolean = false) : ActivityResultRegistry() {
        private var code: Int? = null
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            if (failLaunch) throw ActivityNotFoundException()
            code = requestCode
        }
        fun cancel() {
            check(dispatchResult(checkNotNull(code), Activity.RESULT_CANCELED, null as Intent?))
        }
    }
}
