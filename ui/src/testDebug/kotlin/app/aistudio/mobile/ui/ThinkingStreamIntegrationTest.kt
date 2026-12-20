package app.aistudio.mobile.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.aistudio.mobile.contract.ChatMessage
import app.aistudio.mobile.contract.ChatRepository
import app.aistudio.mobile.contract.ChatUiEvent
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThinkingStreamIntegrationTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)
    private fun prefix() = RuntimeEnvironment.getApplication().getString(R.string.thinking_observed_duration, 0L).substringBefore('0')

    @Test fun eventStreamShowsObservedDurationAndRetainsItAfterAnswer() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val session = runBlocking { base.chats.createSession("demo-chat") }
        val events = Channel<ChatUiEvent>(Channel.UNLIMITED)
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun send(sessionId: String, text: String, attachments: List<Part>, clientSubmissionId: String) = events.receiveAsFlow()
            }
        }
        val thought = ChatMessage("m", session.id, "model", listOf(Part.Text("thought", isThought = true)),
            null, emptyList(), 0, isStreaming = true)
        compose.setContent { PromptsScreen(deps, session.id, onAppliedSession = {}, navigate = {}, openArtifacts = {}, openSettings = {}) }
        compose.onNodeWithText(text(R.string.composer_hint)).performTextInput("Question")
        compose.onNodeWithText(text(R.string.send_chat)).performClick()
        runBlocking { events.send(ChatUiEvent.Message(thought)) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(prefix(), substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(prefix(), substring = true).assertIsDisplayed()
        runBlocking {
            events.send(ChatUiEvent.Message(thought.copy(parts = thought.parts + Part.Text("Answer"), isStreaming = false)))
            events.close()
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Answer").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(prefix(), substring = true).assertIsDisplayed()
    }

    @Test fun durableHistorySnapshotsAlsoStartAndFinishTheTimer() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val session = runBlocking { base.chats.createSession("demo-chat") }
        val history = MutableStateFlow<List<ChatMessage>>(emptyList())
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun messages(sessionId: String) = history
            }
        }
        val thought = ChatMessage("history-m", session.id, "model", listOf(Part.Text("thought", isThought = true)),
            null, emptyList(), 0, isStreaming = true)
        compose.setContent { PromptsScreen(deps, session.id, onAppliedSession = {}, navigate = {}, openArtifacts = {}, openSettings = {}) }
        compose.runOnIdle { history.value = listOf(thought) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(prefix(), substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { history.value = listOf(thought.copy(isStreaming = false)) }
        compose.onNodeWithText(prefix(), substring = true).assertIsDisplayed()
    }
}
