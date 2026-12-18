package app.aistudio.mobile.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aistudio.mobile.contract.ChatRepository
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.CompletableDeferred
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
@Config(sdk = [34], qualifiers = "w480dp-h1000dp")
class ChatNavigationRaceTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun slowNewChatDoesNotOverrideLaterHistorySelection() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val existing = runBlocking {
            base.chats.createSession("demo-chat").also { base.chats.saveDraft(it.id, "History draft") }
        }
        val gate = CompletableDeferred<Unit>()
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override suspend fun createSession(model: String): app.aistudio.mobile.contract.ChatSession {
                    gate.await()
                    return base.chats.createSession(model)
                }
            }
        }
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(text(R.string.new_chat)).performClick()
        compose.onNodeWithContentDescription(text(R.string.history)).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(existing.title).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(existing.title).performClick()
        val input = compose.onNodeWithText(text(R.string.composer_hint))
        compose.waitUntil(10_000) { input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text == "History draft" }
        compose.runOnIdle { gate.complete(Unit) }
        compose.waitUntil(10_000) { runBlocking { base.chats.sessions().first().size == 2 } }
        compose.waitForIdle()
        assertEquals("History draft", input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }
}
