package app.aistudio.mobile.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performRotaryScrollInput
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import app.aistudio.mobile.contract.LiveEvent
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveTranscriptFeedTest {
    @get:Rule val compose = createComposeRule()

    @Test fun followsNewLinesButLetsUserReadOlderContentUntilJumpingBack() {
        val app = RuntimeEnvironment.getApplication()
        val jump = app.getString(R.string.chat_jump_latest)
        fun text(i: Int) = app.getString(R.string.live_model_line, "Line $i")
        fun line(i: Int) = LiveEvent.Transcript("Line $i", fromUser = false)
        var lines by mutableStateOf((0..25).map(::line))
        compose.setContent {
            Box(Modifier.size(width = 320.dp, height = 240.dp)) {
                LiveTranscriptFeed(lines)
            }
        }
        compose.onNodeWithText(text(25)).assertIsDisplayed()
        compose.onNodeWithText(jump).assertDoesNotExist()
        compose.onNodeWithTag("live_transcript").performTouchInput { swipeDown() }
        compose.onNodeWithText(jump).assertIsDisplayed()
        compose.runOnIdle { lines = lines + line(26) }
        compose.onAllNodesWithText(text(26)).assertCountEquals(0)
        compose.onNodeWithText(jump).assertIsDisplayed().performClick()
        compose.onNodeWithText(text(26)).assertIsDisplayed()
        compose.onNodeWithText(jump).assertDoesNotExist()
        compose.runOnIdle { lines = lines + line(27) }
        compose.onNodeWithText(text(27)).assertIsDisplayed()
    }
    @Test fun accessibilityScrollToOlderLinePausesFollowingUntilJump() {
        val app = RuntimeEnvironment.getApplication()
        fun text(i: Int) = app.getString(R.string.live_model_line, "Line $i")
        fun line(i: Int) = LiveEvent.Transcript("Line $i", fromUser = false)
        var lines by mutableStateOf((0..25).map(::line))
        compose.setContent { Box(Modifier.size(320.dp, 240.dp)) { LiveTranscriptFeed(lines) } }
        compose.onNodeWithText(text(25)).assertIsDisplayed()
        compose.onNodeWithTag("live_transcript").performScrollToIndex(2)
        compose.onNodeWithText(text(2)).assertIsDisplayed()
        val jump = app.getString(R.string.chat_jump_latest)
        compose.onNodeWithText(jump).assertIsDisplayed()
        compose.runOnIdle { lines = lines + line(26) }
        compose.onNodeWithText(text(2)).assertIsDisplayed()
        compose.onAllNodesWithText(text(26)).assertCountEquals(0)
        compose.onNodeWithText(jump).performClick()
        compose.onNodeWithText(text(26)).assertIsDisplayed()
    }

    @Test fun mouseWheelNavigationPausesFollowingUntilJump() {
        val app = RuntimeEnvironment.getApplication()
        fun text(i: Int) = app.getString(R.string.live_model_line, "Line $i")
        fun line(i: Int) = LiveEvent.Transcript("Line $i", fromUser = false)
        var lines by mutableStateOf((0..25).map(::line))
        compose.setContent { Box(Modifier.size(320.dp, 240.dp)) { LiveTranscriptFeed(lines) } }
        compose.onNodeWithText(text(25)).assertIsDisplayed()
        compose.onNodeWithTag("live_transcript").performMouseInput { moveTo(center); scroll(-3f) }
        val jump = app.getString(R.string.chat_jump_latest)
        compose.onNodeWithText(jump).assertIsDisplayed()
        compose.runOnIdle { lines = lines + line(26) }
        compose.onAllNodesWithText(text(26)).assertCountEquals(0)
        compose.onNodeWithText(jump).performClick()
        compose.onNodeWithText(text(26)).assertIsDisplayed()
    }

    @Test fun batchedRotaryEventsContinueToScrollHistory() {
        val app = RuntimeEnvironment.getApplication()
        fun line(i: Int) = LiveEvent.Transcript("Line $i", fromUser = false)
        val lines = (0..25).map(::line)
        compose.setContent { Box(Modifier.size(320.dp, 240.dp)) { LiveTranscriptFeed(lines) } }
        val feed = compose.onNodeWithTag("live_transcript")
        compose.onNodeWithText(app.getString(R.string.live_model_line, "Line 25")).assertIsDisplayed()
        feed.performSemanticsAction(SemanticsActions.RequestFocus)
        fun position() = feed.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        val before = position()
        feed.performRotaryScrollInput { repeat(4) { rotateToScrollVertically(-20f) } }
        val after = position()
        assertTrue("Rotary batch did not move far enough: $before -> $after", before - after >= 40f)
        compose.onNodeWithText(app.getString(R.string.chat_jump_latest)).assertIsDisplayed()
    }

    @Test fun rotaryNavigationPausesAndResumesFollowing() {
        val app = RuntimeEnvironment.getApplication()
        fun text(i: Int) = app.getString(R.string.live_model_line, "Line $i")
        fun line(i: Int) = LiveEvent.Transcript("Line $i", fromUser = false)
        var lines by mutableStateOf((0..25).map(::line))
        compose.setContent { Box(Modifier.size(320.dp, 240.dp)) { LiveTranscriptFeed(lines) } }
        val feed = compose.onNodeWithTag("live_transcript")
        compose.onNodeWithText(text(25)).assertIsDisplayed()
        feed.performSemanticsAction(SemanticsActions.RequestFocus)
        feed.performRotaryScrollInput { rotateToScrollVertically(-160f) }
        val jump = app.getString(R.string.chat_jump_latest)
        compose.onNodeWithText(jump).assertIsDisplayed()
        compose.runOnIdle { lines = lines + line(26) }
        compose.onAllNodesWithText(text(26)).assertCountEquals(0)
        repeat(3) {
            feed.performRotaryScrollInput { rotateToScrollVertically(160f) }
            compose.waitForIdle()
        }
        compose.onNodeWithText(text(26)).assertIsDisplayed()
        compose.onNodeWithText(jump).assertDoesNotExist()
        compose.runOnIdle { lines = lines + line(27) }
        compose.onNodeWithText(text(27)).assertIsDisplayed()
    }

    @Test fun keyboardPageUpPausesFollowingUntilJump() {
        val app = RuntimeEnvironment.getApplication()
        fun text(i: Int) = app.getString(R.string.live_model_line, "Line $i")
        fun line(i: Int) = LiveEvent.Transcript("Line $i", fromUser = false)
        var lines by mutableStateOf((0..25).map(::line))
        compose.setContent { Box(Modifier.size(320.dp, 240.dp)) { LiveTranscriptFeed(lines) } }
        compose.onNodeWithText(text(25)).assertIsDisplayed()
        val feed = compose.onNodeWithTag("live_transcript")
        feed.performSemanticsAction(SemanticsActions.RequestFocus)
        feed.performKeyInput { keyDown(Key.PageUp); keyUp(Key.PageUp) }
        val jump = app.getString(R.string.chat_jump_latest)
        compose.onNodeWithText(jump).assertIsDisplayed()
        compose.runOnIdle { lines = lines + line(26) }
        compose.onAllNodesWithText(text(26)).assertCountEquals(0)
        compose.onNodeWithText(jump).performClick()
        compose.onNodeWithText(text(26)).assertIsDisplayed()
    }

    @Test fun keyboardPagingToLatestResumesFollowing() {
        val app = RuntimeEnvironment.getApplication()
        fun text(i: Int) = app.getString(R.string.live_model_line, "Line $i")
        fun line(i: Int) = LiveEvent.Transcript("Line $i", fromUser = false)
        var lines by mutableStateOf((0..25).map(::line))
        compose.setContent { Box(Modifier.size(320.dp, 240.dp)) { LiveTranscriptFeed(lines) } }
        val feed = compose.onNodeWithTag("live_transcript")
        feed.assertContentDescriptionEquals(app.getString(R.string.live_transcript_accessibility))
        feed.performSemanticsAction(SemanticsActions.RequestFocus).assertIsFocused()
        feed.performKeyInput { keyDown(Key.PageUp); keyUp(Key.PageUp) }
        val jump = app.getString(R.string.chat_jump_latest)
        compose.onNodeWithText(jump).assertIsDisplayed()
        compose.runOnIdle { lines = lines + line(26) }
        repeat(3) {
            feed.performKeyInput { keyDown(Key.PageDown); keyUp(Key.PageDown) }
            compose.waitForIdle()
        }
        compose.onNodeWithText(text(26)).assertIsDisplayed()
        compose.onNodeWithText(jump).assertDoesNotExist()
        compose.runOnIdle { lines = lines + line(27) }
        compose.onNodeWithText(text(27)).assertIsDisplayed()
    }

    @Test fun accessibilityScrollByPausesFollowingAndAllowsResume() {
        val app = RuntimeEnvironment.getApplication()
        fun text(i: Int) = app.getString(R.string.live_model_line, "Line $i")
        fun line(i: Int) = LiveEvent.Transcript("Line $i", fromUser = false)
        var lines by mutableStateOf((0..25).map(::line))
        compose.setContent { Box(Modifier.size(320.dp, 240.dp)) { LiveTranscriptFeed(lines) } }
        compose.onNodeWithText(text(25)).assertIsDisplayed()
        compose.onNodeWithTag("live_transcript").performSemanticsAction(SemanticsActions.ScrollBy) {
            check(it(0f, -160f))
        }
        val jump = app.getString(R.string.chat_jump_latest)
        compose.onNodeWithText(jump).assertIsDisplayed()
        compose.runOnIdle { lines = lines + line(26) }
        compose.onAllNodesWithText(text(26)).assertCountEquals(0)
        compose.onNodeWithText(jump).performClick()
        compose.onNodeWithText(text(26)).assertIsDisplayed()
    }

}
