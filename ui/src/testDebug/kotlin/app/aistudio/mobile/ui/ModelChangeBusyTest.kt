package app.aistudio.mobile.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.aistudio.mobile.contract.ChatRepository
import app.aistudio.mobile.contract.ChatSession
import app.aistudio.mobile.contract.ChatUiEvent
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.ToolsConfig
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelChangeBusyTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun settingsEntrancesAreDisabledWhileModelUpdateIsPending() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val session = runBlocking {
            val created = base.chats.createSession("demo-chat")
            base.chats.updateSession(created.copy(tools = ToolsConfig(googleSearch = true)))
            created
        }
        val gate = CompletableDeferred<Unit>()
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override suspend fun updateSession(session: ChatSession) {
                    gate.await()
                    base.chats.updateSession(session)
                }
            }
        }
        compose.setContent { PromptsScreen(deps, session.id, onAppliedSession = {}, navigate = {}, openArtifacts = {}, openSettings = {}) }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription(text(R.string.run_settings_short)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.composer_hint)).performTextInput("Draft")
        compose.onNodeWithText("Model Demo").performClick()
        compose.onNodeWithText("Model Alternatif").performClick()
        compose.onNodeWithContentDescription(text(R.string.run_settings_short)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.run_search)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.send_chat)).assertIsNotEnabled()
        compose.runOnIdle { gate.complete(Unit) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Model Alternatif").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription(text(R.string.run_settings_short)).assertIsEnabled()
        compose.onNodeWithText(text(R.string.run_search)).assertIsEnabled()
        compose.onNodeWithText(text(R.string.send_chat)).assertIsEnabled()
    }

    @Test fun streamingDisablesModelAndSettingsUntilStopped() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val session = runBlocking {
            val created = base.chats.createSession("demo-chat")
            base.chats.updateSession(created.copy(tools = ToolsConfig(googleSearch = true)))
            created
        }
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun send(sessionId: String, text: String, attachments: List<Part>, clientSubmissionId: String) = flow<ChatUiEvent> {
                    awaitCancellation()
                }
            }
        }
        compose.setContent { PromptsScreen(deps, session.id, onAppliedSession = {}, navigate = {}, openArtifacts = {}, openSettings = {}) }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription(text(R.string.run_settings_short)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.composer_hint)).performTextInput("Draft")
        compose.onNodeWithText(text(R.string.send_chat)).performClick()
        compose.onNodeWithText("Model Demo").assertIsNotEnabled()
        compose.onNodeWithContentDescription(text(R.string.run_settings_short)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.run_search)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.stop_chat)).performClick()
        compose.onNodeWithText("Model Demo").assertIsEnabled()
        compose.onNodeWithContentDescription(text(R.string.run_settings_short)).assertIsEnabled()
        compose.onNodeWithText(text(R.string.run_search)).assertIsEnabled()
    }
    @Test fun busyStateDoesNotLeakAcrossSessionChanges() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val first = runBlocking { base.chats.createSession("demo-chat") }
        val second = runBlocking {
            base.chats.createSession("demo-chat").also { base.chats.saveDraft(it.id, "Second draft") }
        }
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun send(sessionId: String, text: String, attachments: List<Part>, clientSubmissionId: String) = flow<ChatUiEvent> {
                    awaitCancellation()
                }
            }
        }
        var applied by mutableStateOf<String?>(first.id)
        compose.setContent {
            PromptsScreen(deps, applied, onAppliedSession = { applied = null }, navigate = {}, openArtifacts = {}, openSettings = {})
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.composer_hint)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.composer_hint)).performTextInput("First draft")
        compose.onNodeWithText(text(R.string.send_chat)).performClick()
        compose.onNodeWithText("Model Demo").assertIsNotEnabled()
        compose.runOnIdle { applied = second.id }
        compose.waitUntil(10_000) {
            compose.onNodeWithText(text(R.string.composer_hint)).fetchSemanticsNode().config[SemanticsProperties.EditableText].text == "Second draft"
        }
        compose.onNodeWithText("Model Demo").assertIsEnabled()
        compose.onNodeWithContentDescription(text(R.string.run_settings_short)).assertIsEnabled()
        compose.runOnIdle { applied = first.id }
        compose.waitUntil(10_000) {
            compose.onNodeWithText(text(R.string.composer_hint)).fetchSemanticsNode().config[SemanticsProperties.EditableText].text == "First draft"
        }
        compose.onNodeWithText("Model Demo").assertIsEnabled()
    }

}
