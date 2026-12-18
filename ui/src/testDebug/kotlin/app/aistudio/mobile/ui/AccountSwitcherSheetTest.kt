package app.aistudio.mobile.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.aistudio.mobile.contract.Account
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.designsystem.AiStudioTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccountSwitcherSheetTest {
    @get:Rule val compose = createComposeRule()
    private val primary = Account("first", "First", "first@example.invalid", null, true, false, true)
    private val secondary = Account("second", "Second", "second@example.invalid", null, true, false, false)
    private val third = Account("third", "Third", "third@example.invalid", null, true, false, false)
    private fun text(id: Int, vararg args: Any) = RuntimeEnvironment.getApplication().getString(id, *args)
    private fun active() = text(R.string.account_picker_active, primary.displayName, primary.email)
    private fun item(account: Account) = text(R.string.account_picker_item, account.displayName, account.email)

    @Test fun pendingSwitchLocksAllChoicesAndUsesSelectedSemantics() {
        val gate = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                AccountSwitcherSheet(listOf(primary, secondary, third), primary.id, {
                    calls.add(it); gate.await()
                }, onDismiss = {})
            }
        }
        compose.onNodeWithText(active()).assertIsSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        compose.onNodeWithText(item(secondary)).assertIsNotSelected().performClick().assertIsNotEnabled()
        compose.onNodeWithText(active()).assertIsNotEnabled()
        compose.onNodeWithText(item(third)).assertIsNotEnabled()
        assertEquals(listOf("second"), calls)
        compose.runOnIdle { gate.complete(Unit) }
    }

    @Test fun failedSwitchStaysOpenAndCanBeRetriedWithoutExposingDetails() {
        var calls = 0
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                AccountSwitcherSheet(listOf(primary, secondary), primary.id, {
                    calls++
                    if (calls == 1) throw CoreError.Network("private detail")
                }, onDismiss = {})
            }
        }
        compose.onNodeWithText(item(secondary)).performClick()
        compose.onNodeWithText(text(R.string.account_switch_failed)).assertExists()
        compose.onAllNodesWithText("private detail").assertCountEquals(0)
        compose.onNodeWithText(item(secondary)).performClick()
        assertEquals(2, calls)
    }

    @Test fun dismissedScopeDoesNotCloseAgainForLateNonCooperativeResult() {
        val show = mutableStateOf(true)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var dismissed = false
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                if (show.value) AccountSwitcherSheet(listOf(primary, secondary), primary.id, {
                    entered.complete(Unit)
                    withContext(NonCancellable) { release.await() }
                }, onDismiss = { dismissed = true })
            }
        }
        compose.onNodeWithText(item(secondary)).performClick()
        compose.waitUntil(10_000) { entered.isCompleted }
        compose.runOnIdle { show.value = false }
        compose.waitForIdle()
        compose.runOnIdle { release.complete(Unit) }
        compose.waitForIdle()
        assertFalse(dismissed)
    }

    @Test fun tappingCurrentAccountDoesNotStartSwitch() {
        var calls = 0
        var dismissed = false
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                AccountSwitcherSheet(listOf(primary, secondary), primary.id, { calls++ }, onDismiss = { dismissed = true })
            }
        }
        compose.onNodeWithText(active()).performClick()
        compose.waitUntil(10_000) { dismissed }
        assertEquals(0, calls)
    }
}
