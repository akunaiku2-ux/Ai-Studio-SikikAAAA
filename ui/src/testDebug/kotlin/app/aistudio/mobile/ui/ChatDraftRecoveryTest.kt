package app.aistudio.mobile.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aistudio.mobile.contract.ChatRepository
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.UiDependencies
import java.util.concurrent.CopyOnWriteArrayList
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
class ChatDraftRecoveryTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun failedDraftLoadNeverWritesEmptyAndRetryRestoresOriginal() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val writes = CopyOnWriteArrayList<String>()
        val loads = AtomicInteger()
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override suspend fun loadDraft(sessionId: String): String {
                    if (loads.incrementAndGet() == 1) throw CoreError.Network("offline")
                    return "Existing draft"
                }
                override suspend fun saveDraft(sessionId: String, draft: String) { writes.add(draft) }
            }
        }
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(text(R.string.new_chat)).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.chat_retry_draft)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.composer_hint)).assertIsNotEnabled()
        assertEquals(LiveRegionMode.Polite, compose.onNodeWithText(text(R.string.chat_network_error))
            .fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
        assertTrue(writes.isEmpty())
        compose.onNodeWithText(text(R.string.chat_retry_draft)).performClick()
        try { compose.waitUntil(10_000) { loads.get() >= 2 } }
        catch (e: Throwable) { throw AssertionError("Retry did not reload; loads=${loads.get()}, writes=$writes", e) }
        compose.waitUntil(10_000) { writes.isNotEmpty() }
        compose.onNodeWithText(text(R.string.composer_hint)).assertTextContains("Existing draft")
        assertEquals(listOf("Existing draft"), writes)
        assertTrue(loads.get() >= 2)
    }
}
