package app.aistudio.mobile.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.aistudio.mobile.contract.ChatMessage
import app.aistudio.mobile.contract.ChatRepository
import app.aistudio.mobile.contract.ChatUiEvent
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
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
class ChatLateEventTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun stopKeepsPartialAndRejectsLateUncooperativeResponse() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val gate = CompletableDeferred<Unit>()
        var stopCalls = 0
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                @OptIn(InternalCoroutinesApi::class)
                override fun send(sessionId: String, text: String, attachments: List<Part>, clientSubmissionId: String): Flow<ChatUiEvent> =
                    object : Flow<ChatUiEvent> {
                        override suspend fun collect(collector: FlowCollector<ChatUiEvent>) {
                            fun message(content: String) = ChatUiEvent.Message(ChatMessage(
                                "model", sessionId, "model", listOf(Part.Text(content)), null, emptyList(), 1, isStreaming = true,
                            ))
                            collector.emit(message("Partial before stop"))
                            withContext(NonCancellable) {
                                gate.await()
                                collector.emit(message("Late after stop"))
                            }
                        }
                    }
                override suspend fun stop(sessionId: String) { stopCalls++ }
            }
        }
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(text(R.string.new_chat)).performClick()
        compose.onNodeWithText(text(R.string.composer_hint)).performTextInput("Prompt")
        compose.onNodeWithText(text(R.string.send_chat)).performClick()
        compose.onNodeWithText("Partial before stop").assertIsDisplayed()
        compose.onNodeWithText(text(R.string.stop_chat)).performClick()
        // The stop request must not wait for a source that ignores cancellation.
        compose.waitUntil(10_000) { stopCalls == 1 }
        compose.runOnIdle { gate.complete(Unit) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.send_chat)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Partial before stop").assertIsDisplayed()
        compose.onAllNodesWithText("Late after stop").assertCountEquals(0)
        assertEquals(1, stopCalls)
    }
}
