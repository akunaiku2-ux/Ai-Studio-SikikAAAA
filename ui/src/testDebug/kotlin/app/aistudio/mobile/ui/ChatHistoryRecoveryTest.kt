package app.aistudio.mobile.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.aistudio.mobile.contract.ChatRepository
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatHistoryRecoveryTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun failedHistoryBlocksSendUntilRetryWithoutErasingDraft() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val session = runBlocking { base.chats.createSession("demo-chat") }
        val attempts = AtomicInteger()
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun messages(sessionId: String) = flow {
                    if (attempts.incrementAndGet() == 1) throw CoreError.Network("synthetic")
                    emitAll(base.chats.messages(sessionId))
                }
            }
        }
        compose.setContent {
            PromptsScreen(deps, session.id, onAppliedSession = {}, navigate = {}, openArtifacts = {}, openSettings = {})
        }
        compose.waitUntil(10_000) { attempts.get() == 1 }
        val notice = compose.onNodeWithText(text(R.string.chat_history_failure)).assertIsDisplayed()
        assertEquals(LiveRegionMode.Polite, notice.fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
        val input = compose.onNodeWithText(text(R.string.composer_hint))
        input.performTextInput("keep my draft")
        compose.onNodeWithText(text(R.string.send_chat)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.chat_retry_history)).performClick()
        compose.waitUntil(10_000) { attempts.get() == 2 }
        compose.onNodeWithText(text(R.string.chat_history_failure)).assertDoesNotExist()
        input.assertTextContains("keep my draft")
        compose.onNodeWithText(text(R.string.send_chat)).assertIsEnabled()
    }
    @Test fun laterHistoryFailureDisablesSendUntilObservationRecovers() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val session = runBlocking { base.chats.createSession("demo-chat") }
        val failNow = CompletableDeferred<Unit>()
        val attempts = AtomicInteger()
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun messages(sessionId: String) = flow {
                    if (attempts.incrementAndGet() == 1) {
                        emit(base.chats.messages(sessionId).first())
                        failNow.await()
                        throw CoreError.Network("synthetic")
                    }
                    emitAll(base.chats.messages(sessionId))
                }
            }
        }
        compose.setContent {
            PromptsScreen(deps, session.id, onAppliedSession = {}, navigate = {}, openArtifacts = {}, openSettings = {})
        }
        val input = compose.onNodeWithText(text(R.string.composer_hint))
        input.performTextInput("keep working")
        compose.onNodeWithText(text(R.string.send_chat)).assertIsEnabled()
        compose.runOnIdle { failNow.complete(Unit) }
        compose.onNodeWithText(text(R.string.chat_history_failure)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.send_chat)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.chat_retry_history)).performClick()
        compose.waitUntil(10_000) { attempts.get() == 2 }
        input.assertTextContains("keep working")
        compose.onNodeWithText(text(R.string.send_chat)).assertIsEnabled()
    }

}
