package app.aistudio.mobile.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaImageLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun imageSizeChangesDoNotMoveFollowingSaveControl() {
        var decoded by mutableStateOf(false)
        var clicks = 0
        compose.setContent {
            Column {
                ImageResultFrame {
                    Box(Modifier.width(40.dp).height(if (decoded) 180.dp else 8.dp))
                }
                Button(onClick = { clicks++ }) { Text("Save preview") }
            }
        }
        val button = compose.onNodeWithText("Save preview")
        val before = button.fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { decoded = true }
        val after = button.fetchSemanticsNode().boundsInRoot
        assertEquals(before, after)
        button.performClick()
        compose.runOnIdle { assertEquals(1, clicks) }
    }
}
