package app.aistudio.mobile.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.media3.common.PlaybackException
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.MediaEvent
import app.aistudio.mobile.contract.MediaRepository
import app.aistudio.mobile.contract.MediaRequest
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.flow.flow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaFeedbackTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun asynchronousPlayerErrorNotifiesPreview() {
        var failures = 0
        val listener = playbackFailureListener { failures++ }
        listener.onPlayerError(PlaybackException("decoder error", null, PlaybackException.ERROR_CODE_UNSPECIFIED))
        assertEquals(1, failures)
    }

    @Test fun generationFailureIsAnnouncedAsPoliteLiveRegion() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val deps = object : UiDependencies by base {
            override val media = object : MediaRepository by base.media {
                override fun generate(req: MediaRequest) = flow<MediaEvent> { throw CoreError.Network("offline") }
            }
        }
        compose.setContent { GenerateMediaScreen(deps, onBack = {}) }
        compose.onNodeWithText("Gambar Demo").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.composer_hint)).performScrollTo().performTextInput("Contoh")
        compose.onNode(hasText(text(R.string.media_generate)) and hasClickAction()).performScrollTo().performClick()
        val notice = compose.onNodeWithText(text(R.string.chat_network_error)).performScrollTo().assertIsDisplayed()
        assertEquals(LiveRegionMode.Polite, notice.fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
    }
}
