package app.aistudio.mobile.ui

import android.app.Activity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatAccountRestorationTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)
    private fun inputText() = compose.onNodeWithText(text(R.string.composer_hint))
        .fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    @Test fun switchingBackToAnExistingAccountRestoresItsOwnComposer() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(text(R.string.new_chat)).performClick()
        compose.onNodeWithText(text(R.string.composer_hint)).performTextInput("Private draft")
        compose.runOnIdle { runBlocking { deps.accounts.switchTo("secondary") } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.composer_hint)).fetchSemanticsNodes().isEmpty() }
        compose.runOnIdle { runBlocking { deps.accounts.switchTo("primary") } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.composer_hint)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("Private draft", inputText())
    }

    @Test fun signingOutAndBackInDoesNotReopenDeletedSessionOrItsSavedDraft() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(text(R.string.new_chat)).performClick()
        compose.onNodeWithText(text(R.string.composer_hint)).performTextInput("Old private draft")
        compose.runOnIdle { runBlocking { deps.accounts.signOut("primary") } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.composer_hint)).fetchSemanticsNodes().isEmpty() }
        compose.runOnIdle { runBlocking { deps.accounts.signOut("secondary") } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.no_active_account)).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { runBlocking { deps.accounts.signIn(Robolectric.buildActivity(Activity::class.java).setup().get()).getOrThrow() } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.new_chat)).fetchSemanticsNodes().isNotEmpty() ||
            compose.onAllNodesWithText(text(R.string.chat_start)).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText(text(R.string.composer_hint)).assertCountEquals(0)
        compose.onAllNodesWithText("Old private draft", substring = true).assertCountEquals(0)
    }
}
