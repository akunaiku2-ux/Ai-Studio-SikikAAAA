package app.aistudio.mobile.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.aistudio.mobile.contract.ChatRepository
import app.aistudio.mobile.contract.ChatUiEvent
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.UiDependencies
import app.aistudio.mobile.contract.ToolsConfig
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PromptsScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun emptyAccountOffersSignInAndShowsSetup() {
        val deps = FakeUiDependencies(CatalogScenario.EMPTY)
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithText(label(R.string.no_active_account)).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.settings_sign_in)).performClick()
        compose.onNodeWithText(label(R.string.setup_heading)).assertIsDisplayed()
    }

    @Test fun failedStreamShowsItsPartialResponseAlongsideTheError() {
        val deps = FakeUiDependencies(CatalogScenario.FAILURE)
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        compose.onNodeWithText(label(R.string.composer_hint)).performTextInput("Halo")
        compose.onNodeWithText(label(R.string.send_chat)).performClick()
        val error = label(R.string.chat_network_error)
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText(error).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(error).assertIsDisplayed()
        compose.onNodeWithText("Ini respons demo.").assertIsDisplayed()
    }

    @Test fun savedHistoryAcknowledgesSendEvenWithoutUserStreamEvent() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun send(sessionId: String, text: String, attachments: List<Part>, clientSubmissionId: String) =
                    base.chats.send(sessionId, text, attachments, clientSubmissionId).filter {
                        it !is ChatUiEvent.Message || it.message.role != "user"
                    }
            }
        }
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        val input = compose.onNodeWithText(label(R.string.composer_hint))
        input.performTextInput("Halo")
        compose.onNodeWithText(label(R.string.send_chat)).performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text.isEmpty()
        }
    }

    @Test fun choosingAnotherModelUpdatesTheCurrentSession() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        compose.onNodeWithText("Model Demo").performClick()
        compose.onNodeWithText("Model Alternatif").performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            runBlocking { deps.chats.sessions().first().firstOrNull()?.model == "demo-chat-alt" }
        }
        assertEquals("demo-chat-alt", runBlocking { deps.chats.sessions().first().first().model })
    }

    @Test fun switchingAccountsDoesNotShowThePreviousChat() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        compose.onNodeWithText(label(R.string.composer_hint)).performTextInput("draf pribadi")
        runBlocking { deps.accounts.switchTo("secondary") }
        compose.waitForIdle()
        compose.onNodeWithText(label(R.string.chat_start)).assertIsDisplayed()
        compose.onAllNodesWithText("draf pribadi").assertCountEquals(0)
    }

    @Test fun activeToolChipOpensRunSettings() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        runBlocking {
            val session = deps.chats.sessions().first().first()
            deps.chats.updateSession(session.copy(tools = ToolsConfig(googleSearch = true)))
        }
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText(label(R.string.run_search)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(label(R.string.run_search)).performClick()
        compose.onNodeWithText(label(R.string.run_settings)).assertIsDisplayed()
    }

    @Test fun interactionsOptInIsSavedForAnEmptySession() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        compose.onNodeWithContentDescription(label(R.string.run_settings_short)).performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText(label(R.string.run_interactions_note)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(label(R.string.run_interactions)).performClick()
        compose.onNodeWithText(label(R.string.run_save)).performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            runBlocking { deps.chats.sessions().first().firstOrNull()?.useInteractionsApi == true }
        }
        compose.onNodeWithText("Model Demo").performClick()
        compose.onNodeWithText("Model Alternatif").performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            runBlocking { deps.chats.sessions().first().firstOrNull()?.model == "demo-chat-alt" }
        }
    }

    @Test fun interactionsCanBeEnabledAfterChatHasMessages() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        compose.onNodeWithText(label(R.string.composer_hint)).performTextInput("Halo")
        compose.onNodeWithText(label(R.string.send_chat)).performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            runBlocking {
                val id = deps.chats.sessions().first().firstOrNull()?.id
                id != null && deps.chats.messages(id).first().isNotEmpty()
            }
        }
        // Settings stay disabled until the stream has finished, not merely until history appears.
        compose.waitUntil(timeoutMillis = 10_000) {
            !compose.onNodeWithContentDescription(label(R.string.run_settings_short)).fetchSemanticsNode().config.contains(SemanticsProperties.Disabled)
        }
        compose.onNodeWithContentDescription(label(R.string.run_settings_short)).performClick()
        compose.onNodeWithText(label(R.string.run_interactions)).performClick()
        compose.onNodeWithText(label(R.string.run_save)).performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            runBlocking { deps.chats.sessions().first().firstOrNull()?.useInteractionsApi == true }
        }
    }

    @Test fun runSettingsSaveUpdatesTheRepository() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        compose.onNodeWithContentDescription(label(R.string.run_settings_short)).performClick()
        compose.onNodeWithText(label(R.string.run_parameters)).performClick()
        compose.onNodeWithText(label(R.string.run_temperature)).performTextInput("0.7")
        compose.onNodeWithText(label(R.string.run_save)).performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            runBlocking { deps.chats.sessions().first().firstOrNull()?.settings?.temperature == 0.7 }
        }
        val session = runBlocking { deps.chats.sessions().first().first() }
        assertEquals(0.7, requireNotNull(session.settings.temperature), 0.001)
    }

    private fun label(id: Int): String = RuntimeEnvironment.getApplication().getString(id)
}
