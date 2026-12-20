package app.aistudio.mobile.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextClearance
import app.aistudio.mobile.contract.ChatMessage
import app.aistudio.mobile.contract.ChatRepository
import app.aistudio.mobile.contract.ChatUiEvent
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.UiDependencies
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatSubmissionTokenTest {
    @get:Rule val compose = createComposeRule()
    private fun label(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun lateAckFromIdenticalPreviousAttemptDoesNotClearNewDraft() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val tokens = CopyOnWriteArrayList<String>()
        val events = CopyOnWriteArrayList<Channel<ChatUiEvent>>()
        var session = ""
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun send(sessionId: String, text: String, attachments: List<Part>, clientSubmissionId: String): kotlinx.coroutines.flow.Flow<ChatUiEvent> {
                    session = sessionId
                    tokens.add(clientSubmissionId)
                    return Channel<ChatUiEvent>(Channel.UNLIMITED).also { events.add(it) }.receiveAsFlow()
                }
            }
        }
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        val input = compose.onNodeWithText(label(R.string.composer_hint))
        input.performTextInput("identical")
        compose.onNodeWithText(label(R.string.send_chat)).performClick()
        compose.waitUntil(10_000) { events.size == 1 }
        compose.runOnIdle { events[0].close() }
        compose.waitUntil(10_000) { !compose.onNodeWithText(label(R.string.send_chat)).fetchSemanticsNode().config.contains(SemanticsProperties.Disabled) }
        compose.onNodeWithText(label(R.string.send_chat)).performClick()
        compose.waitUntil(10_000) { tokens.size == 2 }
        assertNotEquals(tokens[0], tokens[1])
        fun ack(id: String, token: String) = ChatUiEvent.Message(ChatMessage(id, session, "user", listOf(Part.Text("identical")), null, emptyList(), 1, clientSubmissionId = token))
        runBlocking { events[1].send(ack("old", tokens[0])) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("identical").fetchSemanticsNodes().size >= 2 }
        input.assertTextContains("identical")
        runBlocking { events[1].send(ack("new", tokens[1])) }
        compose.waitUntil(10_000) { input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text.isEmpty() }
        events[1].close()
    }
    @Test fun persistedAckAfterStopStillClearsMatchingUnchangedDraft() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val history = MutableStateFlow<List<ChatMessage>>(emptyList())
        var session = ""
        var token = ""
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun messages(sessionId: String) = history
                override fun send(sessionId: String, text: String, attachments: List<Part>, clientSubmissionId: String) = flow<ChatUiEvent> {
                    session = sessionId
                    token = clientSubmissionId
                    awaitCancellation()
                }
                override suspend fun stop(sessionId: String) = Unit
            }
        }
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        val input = compose.onNodeWithText(label(R.string.composer_hint))
        input.performTextInput("Pending confirmation")
        compose.onNodeWithText(label(R.string.send_chat)).performClick()
        compose.waitUntil(10_000) { token.isNotEmpty() }
        compose.onNodeWithText(label(R.string.stop_chat)).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(label(R.string.send_chat)).fetchSemanticsNodes().isNotEmpty() }
        input.assertTextContains("Pending confirmation")
        compose.runOnIdle { history.value = listOf(ChatMessage("user", session, "user", listOf(Part.Text("Pending confirmation")), null, emptyList(), 1, clientSubmissionId = token)) }
        compose.waitUntil(10_000) { input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text.isEmpty() }
    }
    @Test fun ackDoesNotEraseAReeditedDraftThatReturnsToTheSameText() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val events = Channel<ChatUiEvent>(Channel.UNLIMITED)
        var session = ""
        var token = ""
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun send(sessionId: String, text: String, attachments: List<Part>, clientSubmissionId: String): kotlinx.coroutines.flow.Flow<ChatUiEvent> {
                    session = sessionId
                    token = clientSubmissionId
                    return events.receiveAsFlow()
                }
            }
        }
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        val input = compose.onNodeWithText(label(R.string.composer_hint))
        input.performTextInput("Same text")
        compose.onNodeWithText(label(R.string.send_chat)).performClick()
        compose.waitUntil(10_000) { token.isNotEmpty() }
        input.performTextClearance()
        input.performTextInput("Same text")
        runBlocking { events.send(ChatUiEvent.Message(ChatMessage("user", session, "user", listOf(Part.Text("Same text")), null, emptyList(), 1, clientSubmissionId = token))) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Same text").fetchSemanticsNodes().size >= 2 }
        input.assertTextContains("Same text")
        events.close()
    }
    @Test fun pendingTokenRestoresAndAcknowledgesUnchangedDraftFromHistory() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val history = MutableStateFlow<List<ChatMessage>>(emptyList())
        var session = ""
        var token = ""
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun messages(sessionId: String) = history
                override fun send(sessionId: String, text: String, attachments: List<Part>, clientSubmissionId: String) = flow<ChatUiEvent> {
                    session = sessionId
                    token = clientSubmissionId
                    awaitCancellation()
                }
            }
        }
        val restoration = StateRestorationTester(compose)
        restoration.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        val input = compose.onNodeWithText(label(R.string.composer_hint))
        input.performTextInput("Restorable draft")
        compose.onNodeWithText(label(R.string.send_chat)).performClick()
        compose.waitUntil(10_000) { token.isNotEmpty() }
        restoration.emulateSavedInstanceStateRestore()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(label(R.string.composer_hint)).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { history.value = listOf(ChatMessage("user", session, "user", listOf(Part.Text("Restorable draft")), null, emptyList(), 1, clientSubmissionId = token)) }
        compose.waitUntil(10_000) { input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text.isEmpty() }
    }

    @Test fun pendingTokenRestorationDoesNotEraseDraftEditedAfterSend() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val history = MutableStateFlow<List<ChatMessage>>(emptyList())
        var session = ""
        var token = ""
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun messages(sessionId: String) = history
                override fun send(sessionId: String, text: String, attachments: List<Part>, clientSubmissionId: String) = flow<ChatUiEvent> {
                    session = sessionId
                    token = clientSubmissionId
                    awaitCancellation()
                }
            }
        }
        val restoration = StateRestorationTester(compose)
        restoration.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        val input = compose.onNodeWithText(label(R.string.composer_hint))
        input.performTextInput("Original")
        compose.onNodeWithText(label(R.string.send_chat)).performClick()
        compose.waitUntil(10_000) { token.isNotEmpty() }
        input.performTextClearance()
        input.performTextInput("Original")
        restoration.emulateSavedInstanceStateRestore()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(label(R.string.composer_hint)).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { history.value = listOf(ChatMessage("user", session, "user", listOf(Part.Text("Original")), null, emptyList(), 1, clientSubmissionId = token)) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Original").fetchSemanticsNodes().size >= 2 }
        input.assertTextContains("Original")
    }
    @Test fun alreadyPersistedAckIsAppliedOnFirstHistoryEmissionAfterRestoration() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val subscriptions = AtomicInteger()
        var persisted: ChatMessage? = null
        var session = ""
        var token = ""
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun messages(sessionId: String) = flow {
                    val attempt = subscriptions.incrementAndGet()
                    if (attempt == 1) emit(emptyList()) else emit(listOfNotNull(persisted))
                    awaitCancellation()
                }
                override fun send(sessionId: String, text: String, attachments: List<Part>, clientSubmissionId: String) = flow<ChatUiEvent> {
                    session = sessionId
                    token = clientSubmissionId
                    awaitCancellation()
                }
            }
        }
        val restoration = StateRestorationTester(compose)
        restoration.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        val input = compose.onNodeWithText(label(R.string.composer_hint))
        input.performTextInput("Before restoration")
        compose.onNodeWithText(label(R.string.send_chat)).performClick()
        compose.waitUntil(10_000) { token.isNotEmpty() }
        compose.runOnIdle {
            persisted = ChatMessage("user", session, "user", listOf(Part.Text("Before restoration")), null, emptyList(), 1, clientSubmissionId = token)
        }
        restoration.emulateSavedInstanceStateRestore()
        compose.waitUntil(10_000) { subscriptions.get() >= 2 }
        compose.waitUntil(10_000) { input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text.isEmpty() }
    }
}
