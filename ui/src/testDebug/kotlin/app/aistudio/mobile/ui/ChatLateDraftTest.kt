package app.aistudio.mobile.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import app.aistudio.mobile.contract.ChatRepository
import app.aistudio.mobile.contract.TokenCount
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatLateDraftTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)
    private fun tokenLabel(count: Int) = RuntimeEnvironment.getApplication().getString(R.string.token_count, count)

    @Test fun lateTokenEstimateCannotOverwriteEstimateForNewDraft() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val returned = CompletableDeferred<Unit>()
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override suspend fun countTokens(sessionId: String, draft: String): TokenCount {
                    if (draft == "old") {
                        started.complete(Unit)
                        withContext(NonCancellable) { gate.await() }
                        returned.complete(Unit)
                        return TokenCount(99)
                    }
                    return TokenCount(2)
                }
            }
        }
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(text(R.string.new_chat)).performClick()
        val input = compose.onNodeWithText(text(R.string.composer_hint))
        input.performTextInput("old")
        compose.waitUntil(10_000) { started.isCompleted }
        input.performTextClearance()
        input.performTextInput("new")
        compose.waitUntil(10_000) { compose.onAllNodesWithText(tokenLabel(2)).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { gate.complete(Unit) }
        compose.waitUntil(10_000) { returned.isCompleted }
        compose.waitForIdle()
        compose.onNodeWithText(tokenLabel(2)).assertIsDisplayed()
        compose.onAllNodesWithText(tokenLabel(99)).assertCountEquals(0)
    }

    @Test fun lateDraftLoadAfterAccountSwitchDoesNotSaveUnderAnotherAccount() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val returned = CompletableDeferred<Unit>()
        val saved = mutableListOf<String>()
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override suspend fun loadDraft(sessionId: String): String {
                    started.complete(Unit)
                    withContext(NonCancellable) { gate.await() }
                    returned.complete(Unit)
                    return "Private delayed draft"
                }
                override suspend fun saveDraft(sessionId: String, draft: String) { saved.add(draft) }
            }
        }
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(text(R.string.new_chat)).performClick()
        compose.waitUntil(10_000) { started.isCompleted }
        compose.runOnIdle { runBlocking { base.accounts.switchTo("secondary") } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.composer_hint)).fetchSemanticsNodes().isEmpty() }
        compose.runOnIdle { gate.complete(Unit) }
        compose.waitUntil(10_000) { returned.isCompleted }
        compose.waitForIdle()
        assertEquals(emptyList<String>(), saved)
        compose.onAllNodesWithText("Private delayed draft", substring = true).assertCountEquals(0)
    }
}
