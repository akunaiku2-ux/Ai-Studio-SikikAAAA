package app.aistudio.mobile.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import app.aistudio.mobile.contract.ChatMessage
import app.aistudio.mobile.contract.ChatRepository
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.flow.MutableStateFlow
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
class ChatScrollTest {
    @get:Rule val compose = createComposeRule()

    @Test fun streamingFollowsUntilReaderScrollsBackAndJumpResumesIt() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val session = runBlocking { base.chats.createSession("demo-chat") }
        fun line(i: Int) = ChatMessage("line-$i", session.id, "model", listOf(Part.Text("Response $i")),
            null, emptyList(), i.toLong(), isStreaming = true)
        val messages = MutableStateFlow((0..25).map(::line))
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun messages(sessionId: String) = messages
            }
        }
        val jump = RuntimeEnvironment.getApplication().getString(R.string.chat_jump_latest)
        compose.setContent {
            Box(Modifier.size(width = 360.dp, height = 640.dp)) {
                PromptsScreen(deps, session.id, onAppliedSession = {}, navigate = {}, openArtifacts = {}, openSettings = {})
            }
        }
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText("Response 25").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Response 25").assertIsDisplayed()
        compose.onNodeWithText(jump).assertDoesNotExist()
        compose.onNodeWithTag("chat_timeline").performTouchInput { swipeDown() }
        compose.onNodeWithText(jump).assertIsDisplayed()
        fun offset() = compose.onNodeWithTag("chat_timeline").fetchSemanticsNode().config[
            SemanticsProperties.VerticalScrollAxisRange
        ].value()
        val readingOffset = offset()
        compose.runOnIdle { messages.value = messages.value + line(26) }
        compose.waitForIdle()
        assertEquals(readingOffset, offset(), 0.01f)
        compose.onNodeWithText(jump).performClick()
        compose.onNodeWithText("Response 26").assertIsDisplayed()
        compose.onNodeWithText(jump).assertDoesNotExist()
        compose.runOnIdle { messages.value = messages.value + line(27) }
        compose.onNodeWithText("Response 27").assertIsDisplayed()
    }
    @Test fun mouseWheelNavigationPausesFollowingUntilJump() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val session = runBlocking { base.chats.createSession("demo-chat") }
        fun line(i: Int) = ChatMessage("mouse-$i", session.id, "model", listOf(Part.Text("Reply $i")),
            null, emptyList(), i.toLong(), isStreaming = true)
        val messages = MutableStateFlow((0..25).map(::line))
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun messages(sessionId: String) = messages
            }
        }
        val jump = RuntimeEnvironment.getApplication().getString(R.string.chat_jump_latest)
        compose.setContent {
            Box(Modifier.size(360.dp, 640.dp)) {
                PromptsScreen(deps, session.id, onAppliedSession = {}, navigate = {}, openArtifacts = {}, openSettings = {})
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Reply 25").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("chat_timeline").performMouseInput { moveTo(center); scroll(-3f) }
        compose.onNodeWithText(jump).assertIsDisplayed()
        compose.runOnIdle { messages.value = messages.value + line(26) }
        compose.onAllNodesWithText("Reply 26").assertCountEquals(0)
        compose.onNodeWithText(jump).performClick()
        compose.onNodeWithText("Reply 26").assertIsDisplayed()
    }

    @Test fun accessibilityScrollToOlderMessagePausesFollowingUntilJump() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val session = runBlocking { base.chats.createSession("demo-chat") }
        fun line(i: Int) = ChatMessage("a11y-$i", session.id, "model", listOf(Part.Text("Reply $i")),
            null, emptyList(), i.toLong(), isStreaming = true)
        val messages = MutableStateFlow((0..25).map(::line))
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun messages(sessionId: String) = messages
            }
        }
        val jump = RuntimeEnvironment.getApplication().getString(R.string.chat_jump_latest)
        compose.setContent {
            Box(Modifier.size(360.dp, 640.dp)) {
                PromptsScreen(deps, session.id, onAppliedSession = {}, navigate = {}, openArtifacts = {}, openSettings = {})
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Reply 25").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("chat_timeline").performScrollToIndex(2)
        compose.onNodeWithText("Reply 2").assertIsDisplayed()
        compose.onNodeWithText(jump).assertIsDisplayed()
        compose.runOnIdle { messages.value = messages.value + line(26) }
        compose.onNodeWithText("Reply 2").assertIsDisplayed()
        compose.onAllNodesWithText("Reply 26").assertCountEquals(0)
        compose.onNodeWithText(jump).performClick()
        compose.onNodeWithText("Reply 26").assertIsDisplayed()
    }

}
