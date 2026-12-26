package app.aistudio.mobile.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performRotaryScrollInput
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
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
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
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

    @Test fun rotaryNavigationPausesChatFollowingUntilJump() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val session = runBlocking { base.chats.createSession("demo-chat") }
        fun line(i: Int) = ChatMessage("rotary-$i", session.id, "model", listOf(Part.Text("Reply $i")),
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
        val feed = compose.onNodeWithTag("chat_timeline")
        feed.performSemanticsAction(SemanticsActions.RequestFocus)
        feed.performRotaryScrollInput { rotateToScrollVertically(-160f) }
        compose.onNodeWithText(jump).assertIsDisplayed()
        compose.runOnIdle { messages.value = messages.value + line(26) }
        compose.onAllNodesWithText("Reply 26").assertCountEquals(0)
        compose.onNodeWithText(jump).performClick()
        compose.onNodeWithText("Reply 26").assertIsDisplayed()
    }

    @Test fun keyboardPagingPausesAndResumesChatFollowing() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val session = runBlocking { base.chats.createSession("demo-chat") }
        fun line(i: Int) = ChatMessage("key-$i", session.id, "model", listOf(Part.Text("Reply $i")),
            null, emptyList(), i.toLong(), isStreaming = true)
        val messages = MutableStateFlow((0..25).map(::line))
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun messages(sessionId: String) = messages
            }
        }
        val app = RuntimeEnvironment.getApplication()
        val jump = app.getString(R.string.chat_jump_latest)
        compose.setContent {
            Box(Modifier.size(360.dp, 640.dp)) {
                PromptsScreen(deps, session.id, onAppliedSession = {}, navigate = {}, openArtifacts = {}, openSettings = {})
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Reply 25").fetchSemanticsNodes().isNotEmpty() }
        val feed = compose.onNodeWithTag("chat_timeline")
        feed.assertContentDescriptionEquals(app.getString(R.string.chat_timeline_accessibility))
        feed.performSemanticsAction(SemanticsActions.RequestFocus).assertIsFocused()
        feed.performKeyInput { keyDown(Key.PageUp); keyUp(Key.PageUp) }
        compose.onNodeWithText(jump).assertIsDisplayed()
        compose.runOnIdle { messages.value = messages.value + line(26) }
        compose.onAllNodesWithText("Reply 26").assertCountEquals(0)
        repeat(3) {
            feed.performKeyInput { keyDown(Key.PageDown); keyUp(Key.PageDown) }
            compose.waitForIdle()
        }
        compose.onNodeWithText("Reply 26").assertIsDisplayed()
        compose.onNodeWithText(jump).assertDoesNotExist()
        compose.runOnIdle { messages.value = messages.value + line(27) }
        compose.onNodeWithText("Reply 27").assertIsDisplayed()
    }

    @Test fun focusedDescendantReceivesItsOwnRotaryEvent() {
        var received = false
        var followChanged = false
        compose.setContent {
            val state = rememberLazyListState()
            LazyColumn(Modifier.size(320.dp, 240.dp)
                .timelineKeyboardNavigation(state, "Timeline") { followChanged = true }, state = state) {
                item {
                    Button(onClick = {}, modifier = Modifier.onRotaryScrollEvent {
                        received = true
                        true
                    }) { Text("Rotary child") }
                }
            }
        }
        val child = compose.onNodeWithText("Rotary child")
        child.performSemanticsAction(SemanticsActions.RequestFocus)
        child.performRotaryScrollInput { rotateToScrollVertically(-100f) }
        compose.runOnIdle { assertTrue(received); assertEquals(false, followChanged) }
    }

    @Test fun rotaryAtTimelineBoundaryCanPropagateToParent() {
        var received = false
        var followChanged = false
        compose.setContent {
            val state = rememberLazyListState()
            Box(Modifier.size(320.dp, 240.dp).onRotaryScrollEvent { received = true; true }) {
                LazyColumn(Modifier.size(320.dp, 240.dp).testTag("boundary_timeline")
                    .timelineKeyboardNavigation(state, "Timeline") { followChanged = true }, state = state) {
                    items(30) { Text("Boundary $it") }
                }
            }
        }
        val feed = compose.onNodeWithTag("boundary_timeline")
        feed.performSemanticsAction(SemanticsActions.RequestFocus)
        feed.performRotaryScrollInput { rotateToScrollVertically(-100f) }
        compose.runOnIdle { assertTrue(received); assertEquals(false, followChanged) }
    }

    @Test fun focusedDescendantReceivesItsOwnPageKey() {
        var received = false
        var followChanged = false
        compose.setContent {
            val state = rememberLazyListState()
            LazyColumn(Modifier.size(320.dp, 240.dp)
                .timelineKeyboardNavigation(state, "Timeline") { followChanged = true }, state = state) {
                item {
                    Button(onClick = {}, modifier = Modifier.onKeyEvent { event ->
                        if (event.key == Key.PageUp && event.type == KeyEventType.KeyDown) {
                            received = true
                            true
                        } else false
                    }) { Text("Child control") }
                }
            }
        }
        val child = compose.onNodeWithText("Child control")
        child.performSemanticsAction(SemanticsActions.RequestFocus)
        child.performKeyInput { keyDown(Key.PageUp); keyUp(Key.PageUp) }
        compose.runOnIdle { assertTrue(received); assertEquals(false, followChanged) }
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

    @Test fun pageKeysWithoutFocusDoNotScrollTimeline() {
        var followChanged = false
        compose.setContent {
            val state = rememberLazyListState()
            LazyColumn(Modifier.size(320.dp, 240.dp).testTag("unfocused_timeline")
                .timelineKeyboardNavigation(state, "Timeline") { followChanged = true }, state = state) {
                items(30) { Text("Unfocused $it") }
            }
        }
        val feed = compose.onNodeWithTag("unfocused_timeline")
        feed.performKeyInput { keyDown(Key.PageDown); keyUp(Key.PageDown) }
        compose.runOnIdle { assertEquals(false, followChanged) }
        compose.onNodeWithText("Unfocused 0").assertIsDisplayed()
    }

    @Test fun rotaryWithNonFiniteDeltaIsIgnored() {
        var followChanged = false
        compose.setContent {
            val state = rememberLazyListState()
            LazyColumn(Modifier.size(320.dp, 240.dp).testTag("nan_timeline")
                .timelineKeyboardNavigation(state, "Timeline") { followChanged = true }, state = state) {
                items(30) { Text("Nan $it") }
            }
        }
        val feed = compose.onNodeWithTag("nan_timeline")
        feed.performSemanticsAction(SemanticsActions.RequestFocus)
        feed.performRotaryScrollInput { rotateToScrollVertically(Float.NaN) }
        compose.runOnIdle { assertEquals(false, followChanged) }
        compose.onNodeWithText("Nan 0").assertIsDisplayed()
    }

    @Test fun scrollToIndexBeyondBoundsIsRejected() {
        compose.setContent {
            val state = rememberLazyListState()
            LazyColumn(Modifier.size(320.dp, 240.dp).testTag("bounded_timeline")
                .timelineUserScroll(state) {}, state = state) {
                items(5) { Text("Bounded $it") }
            }
        }
        // TalkBack memanggil closure ScrollToIndex dari semantics config yang
        // sama; guard bounds pada modifier harus menolak index tak valid.
        val scrollToIndex = compose.onNodeWithTag("bounded_timeline").fetchSemanticsNode()
            .config[SemanticsActions.ScrollToIndex]
        assertThrows(IllegalArgumentException::class.java) { scrollToIndex(999) }
        assertThrows(IllegalArgumentException::class.java) { scrollToIndex(-1) }
        assertEquals(true, scrollToIndex(0))
    }

}
