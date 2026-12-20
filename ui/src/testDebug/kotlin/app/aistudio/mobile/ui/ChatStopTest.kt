package app.aistudio.mobile.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.aistudio.mobile.contract.ChatMessage
import app.aistudio.mobile.contract.ChatRepository
import app.aistudio.mobile.contract.ChatUiEvent
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatStopTest {
    @get:Rule val compose = createComposeRule()
    private fun label(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun stopKeepsPartialResponseAndDoesNotEraseANewDraft() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val cancelled = AtomicBoolean(false)
        val stopCalls = AtomicInteger(0)
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun send(sessionId: String, text: String, attachments: List<Part>, clientSubmissionId: String) = flow {
                    emit(ChatUiEvent.Message(ChatMessage("user", sessionId, "user", listOf(Part.Text(text)), null, emptyList(), 1, clientSubmissionId = clientSubmissionId)))
                    emit(ChatUiEvent.Message(ChatMessage("model", sessionId, "model", listOf(Part.Text("Partial answer")), null, emptyList(), 2, isStreaming = true)))
                    try { awaitCancellation() } finally { cancelled.set(true) }
                }
                override suspend fun stop(sessionId: String) { stopCalls.incrementAndGet() }
            }
        }
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        val input = compose.onNodeWithText(label(R.string.composer_hint))
        input.performTextInput("First draft")
        compose.onNodeWithText(label(R.string.send_chat)).performClick()
        compose.onNodeWithText("Partial answer").assertIsDisplayed()
        compose.waitUntil(timeoutMillis = 10_000) {
            input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text.isEmpty()
        }
        input.performTextInput("Next draft")
        compose.onNodeWithText(label(R.string.stop_chat)).performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            cancelled.get() && stopCalls.get() == 1 &&
                compose.onAllNodesWithText(label(R.string.send_chat)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Partial answer").assertIsDisplayed()
        input.assertTextContains("Next draft")
        assertTrue(cancelled.get())
    }

    @Test fun failureBeforeAcknowledgementLeavesDraftAvailableToRetry() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun send(sessionId: String, text: String, attachments: List<Part>, clientSubmissionId: String) = flow<ChatUiEvent> {
                    throw CoreError.Network("offline")
                }
            }
        }
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        val input = compose.onNodeWithText(label(R.string.composer_hint))
        input.performTextInput("Keep this draft")
        compose.onNodeWithText(label(R.string.send_chat)).performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText(label(R.string.chat_network_error)).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(LiveRegionMode.Polite, compose.onNodeWithText(label(R.string.chat_network_error)).fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
        input.assertTextContains("Keep this draft")
        compose.onNodeWithText(label(R.string.send_chat)).assertIsDisplayed()
    }
}
