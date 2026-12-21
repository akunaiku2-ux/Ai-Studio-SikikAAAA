package app.aistudio.mobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import app.aistudio.mobile.contract.AccountRepository
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.LibraryRepository
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccountSettingsErrorTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun mapsErrorsWithoutShowingExceptionDetails() {
        assertEquals(R.string.settings_auth_error, settingsActionErrorMessage(CoreError.Unauthorized("secret")))
        assertEquals(R.string.settings_auth_error, settingsActionErrorMessage(CoreError.Forbidden("secret")))
        assertEquals(R.string.chat_network_error, settingsActionErrorMessage(CoreError.Network("secret")))
        assertEquals(R.string.chat_network_error, settingsActionErrorMessage(CoreError.Timeout()))
        assertEquals(R.string.chat_quota_error, settingsActionErrorMessage(CoreError.RateLimited(30)))
        assertEquals(R.string.settings_action_error, settingsActionErrorMessage(CoreError.BadRequest("secret")))
        assertEquals(R.string.settings_action_error, settingsActionErrorMessage(IllegalStateException("secret")))
    }

    @Test fun failedKeyValidationReportsSafeErrorAndAllowsRetry() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val account = runBlocking { requireNotNull(base.accounts.active.first()) }
        var calls = 0
        val deps = object : UiDependencies by base {
            override val accounts = object : AccountRepository by base.accounts {
                override suspend fun setApiKey(accountId: String, apiKey: String): Result<Unit> {
                    calls++
                    return if (calls == 1) Result.failure(CoreError.Unauthorized("private provider detail"))
                    else Result.success(Unit)
                }
            }
        }
        compose.setContent { Column(Modifier.verticalScroll(rememberScrollState())) { AccountSettings(deps, account) } }
        compose.onNodeWithText(text(R.string.settings_key_label)).performTextInput("demo-key")
        compose.onNodeWithText(text(R.string.settings_save_key)).performScrollTo().performClick()
        val error = compose.onNodeWithText(text(R.string.settings_auth_error)).performScrollTo().assertIsDisplayed()
        assertEquals(LiveRegionMode.Polite, error.fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
        compose.onNodeWithText("private provider detail").assertDoesNotExist()
        compose.onNodeWithText(text(R.string.settings_save_key)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.settings_key_saved)).performScrollTo().assertIsDisplayed()
        assertEquals(2, calls)
    }

    @Test fun syncFailureIsAnnouncedAsPoliteLiveRegion() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val account = runBlocking { requireNotNull(base.accounts.active.first()) }
        val deps = object : UiDependencies by base {
            override val library = object : LibraryRepository by base.library {
                override val syncState = MutableStateFlow("error:unavailable")
            }
        }
        compose.setContent { Column(Modifier.verticalScroll(rememberScrollState())) { AccountSettings(deps, account) } }
        val error = compose.onNodeWithText(text(R.string.settings_sync_error)).performScrollTo().assertIsDisplayed()
        assertEquals(LiveRegionMode.Polite, error.fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
    }
}
