package app.aistudio.mobile.designsystem

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h480dp-mdpi")
class GoldenBootstrapTest {
    @get:Rule val compose = createComposeRule()

    private fun record(palette: StudioPalette) {
        compose.setContent {
            AiStudioTheme(palette = palette, dynamicColor = false, reduceAnimations = true) {
                Surface(Modifier.width(240.dp).testTag("golden"), color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Studio", style = MaterialTheme.typography.titleLarge)
                        SegmentedGroup(listOf("Selected", "Other"), "Selected", { it }, {}, Modifier.fillMaxWidth())
                    }
                }
            }
        }
        val image = compose.onNodeWithTag("golden").captureToImage().asAndroidBitmap()
        val dir = File("build/golden-bootstrap").apply { mkdirs() }
        File(dir, "${palette.name.lowercase()}.png").outputStream().use {
            check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    @Test fun light() = record(StudioPalette.LIGHT)
    @Test fun dark() = record(StudioPalette.DARK)
    @Test fun dusk() = record(StudioPalette.DUSK)
    @Test fun oled() = record(StudioPalette.OLED)
}
