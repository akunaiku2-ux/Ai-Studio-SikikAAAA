package app.aistudio.mobile.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.run_settings_short)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.composer_hint)).performTextInput("Draft")
        compose.onNodeWithText("Model Demo").performClick()
        compose.onNodeWithText("Model Alternatif").performClick()
        compose.onNodeWithText(text(R.string.run_settings_short)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.run_search)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.send_chat)).assertIsNotEnabled()
        compose.runOnIdle { gate.complete(Unit) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Model Alternatif").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.run_settings_short)).assertIsEnabled()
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
                override fun send(sessionId: String, text: String, attachments: List<Part>) = flow<ChatUiEvent> {
                    awaitCancellation()
                }
            }
        }
        compose.setContent { PromptsScreen(deps, session.id, onAppliedSession = {}, navigate = {}, openArtifacts = {}, openSettings = {}) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.run_settings_short)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.composer_hint)).performTextInput("Draft")
        compose.onNodeWithText(text(R.string.send_chat)).performClick()
        compose.onNodeWithText("Model Demo").assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.run_settings_short)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.run_search)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.stop_chat)).performClick()
        compose.onNodeWithText("Model Demo").assertIsEnabled()
        compose.onNodeWithText(text(R.string.run_settings_short)).assertIsEnabled()
        compose.onNodeWithText(text(R.string.run_search)).assertIsEnabled()
    }
}
