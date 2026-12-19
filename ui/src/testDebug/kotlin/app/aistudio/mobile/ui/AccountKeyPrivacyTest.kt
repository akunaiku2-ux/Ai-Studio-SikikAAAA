package app.aistudio.mobile.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import app.aistudio.mobile.designsystem.AiStudioTheme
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
class AccountKeyPrivacyTest {
    @get:Rule val compose = createComposeRule()
    private fun keyField() = compose.onNodeWithText(RuntimeEnvironment.getApplication().getString(R.string.settings_key_label))
    private fun visibleValue() = keyField().fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    @Test fun keyIsMaskedAndNotRestoredAfterRecreation() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        val account = runBlocking { deps.accounts.active.first() }
        val restoration = StateRestorationTester(compose)
        restoration.setContent { AiStudioTheme { AccountSettings(deps, account) } }
        keyField().assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
            .performTextInput("demo-secret")
        org.junit.Assert.assertNotEquals("demo-secret", visibleValue())
        restoration.emulateSavedInstanceStateRestore()
        assertEquals("", visibleValue())
    }

    @Test fun switchingAccountClearsUnsubmittedKey() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        val accounts = runBlocking { deps.accounts.accounts.first() }
        val account = mutableStateOf(accounts.first())
        compose.setContent { AiStudioTheme { AccountSettings(deps, account.value) } }
        keyField().performTextInput("demo-secret")
        compose.runOnIdle { account.value = accounts.last() }
        assertEquals("", visibleValue())
        compose.runOnIdle { account.value = accounts.first() }
        assertEquals("", visibleValue())
    }
}
