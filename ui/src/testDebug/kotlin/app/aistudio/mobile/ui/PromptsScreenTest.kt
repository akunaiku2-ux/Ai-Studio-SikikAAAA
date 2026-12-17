package app.aistudio.mobile.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PromptsScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun emptyAccountOffersSignInAndShowsSetup() {
        val deps = FakeUiDependencies(CatalogScenario.EMPTY)
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithText(label(R.string.no_active_account)).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.settings_sign_in)).performClick()
        compose.onNodeWithText(label(R.string.setup_heading)).assertIsDisplayed()
    }

    @Test fun failedStreamShowsItsPartialResponseAlongsideTheError() {
        val deps = FakeUiDependencies(CatalogScenario.FAILURE)
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithText(label(R.string.new_chat)).performClick()
        compose.onNodeWithText(label(R.string.composer_hint)).performTextInput("Halo")
        compose.onNodeWithText(label(R.string.send_chat)).performClick()
        val error = label(R.string.chat_network_error)
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText(error).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(error).assertIsDisplayed()
        compose.onNodeWithText("Ini respons demo.").assertIsDisplayed()
    }

    private fun label(id: Int): String = RuntimeEnvironment.getApplication().getString(id)
}
