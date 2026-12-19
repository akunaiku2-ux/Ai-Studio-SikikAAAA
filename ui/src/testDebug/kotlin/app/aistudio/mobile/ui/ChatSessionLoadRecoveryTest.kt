package app.aistudio.mobile.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import app.aistudio.mobile.contract.ChatRepository
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.UiDependencies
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
class ChatSessionLoadRecoveryTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun unavailableSessionListIsNotMistakenForAnEmptyAccountAndCanRecover() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val session = runBlocking {
            base.chats.createSession("demo-chat").also { base.chats.saveDraft(it.id, "Saved draft") }
        }
        val attempts = AtomicInteger()
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun sessions(query: String?) = flow {
                    if (attempts.incrementAndGet() <= 2) throw CoreError.Network("synthetic")
                    emitAll(base.chats.sessions(query))
                }
            }
        }
        compose.setContent {
            PromptsScreen(deps, session.id, onAppliedSession = {}, navigate = {}, openArtifacts = {}, openSettings = {})
        }
        compose.waitUntil(10_000) { attempts.get() >= 2 }
        val error = compose.onNodeWithText(text(R.string.chat_sessions_failure)).assertIsDisplayed()
        assertEquals(LiveRegionMode.Polite, error.fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
        compose.onNodeWithText(text(R.string.chat_start)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.composer_hint)).assertDoesNotExist()
        compose.onNodeWithContentDescription(text(R.string.new_chat)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.chat_retry_sessions)).performClick()
        compose.waitUntil(10_000) { attempts.get() >= 4 }
        compose.onNodeWithText(text(R.string.chat_sessions_failure)).assertDoesNotExist()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.composer_hint)).fetchSemanticsNodes().any {
                it.config[SemanticsProperties.EditableText].text == "Saved draft"
            }
        }
        compose.onNodeWithText(text(R.string.composer_hint)).assertTextContains("Saved draft")
    }
}
