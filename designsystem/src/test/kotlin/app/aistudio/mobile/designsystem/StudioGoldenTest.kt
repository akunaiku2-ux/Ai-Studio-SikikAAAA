package app.aistudio.mobile.designsystem

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h480dp-mdpi")
class StudioGoldenTest {
    @get:Rule val compose = createComposeRule()

    private fun verify(palette: StudioPalette, accentId: String = "default", suffix: String = "") {
        compose.setContent {
            AiStudioTheme(palette = palette, accentId = accentId, dynamicColor = false, reduceAnimations = true) {
                Surface(Modifier.width(240.dp).testTag("golden"), color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Studio", style = MaterialTheme.typography.titleLarge)
                        SegmentedGroup(listOf("Selected", "Other"), "Selected", { it }, {}, Modifier.fillMaxWidth())
                    }
                }
            }
        }
        val name = palette.name.lowercase() + suffix + ".png"
        val expectedFile = File("src/test/golden", name)
        assertTrue("Missing committed golden: $expectedFile", expectedFile.isFile)
        val actualFile = File("build/golden-actual", name)
        actualFile.parentFile.mkdirs()
        assertTrue("Cannot clear old capture: $actualFile", !actualFile.exists() || actualFile.delete())
        compose.onNodeWithTag("golden").captureRoboImage(actualFile.path)
        assertTrue("Capture not written: $actualFile", actualFile.isFile)
        val expected = requireNotNull(BitmapFactory.decodeFile(expectedFile.absolutePath)) { "Invalid golden: $expectedFile" }
        val actual = requireNotNull(BitmapFactory.decodeFile(actualFile.absolutePath)) { "Invalid capture: $actualFile" }
        assertEquals("width ($name)", expected.width, actual.width)
        assertEquals("height ($name)", expected.height, actual.height)
        assertEquals("$name: differing pixels; inspect $actualFile", 0, differentPixels(expected, actual))
    }

    @Test fun comparisonDetectsChangedPixels() {
        val first = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        val second = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        assertEquals(0, differentPixels(first, second))
        second.setPixel(1, 1, 0xFF112233.toInt())
        assertEquals(1, differentPixels(first, second))
    }

    private fun differentPixels(expected: Bitmap, actual: Bitmap): Int {
        require(expected.width == actual.width && expected.height == actual.height)
        var differences = 0
        for (y in 0 until expected.height) for (x in 0 until expected.width) {
            if (expected.getPixel(x, y) != actual.getPixel(x, y)) differences++
        }
        return differences
    }

    @Test fun light() = verify(StudioPalette.LIGHT)
    @Test fun dark() = verify(StudioPalette.DARK)
    @Test fun dusk() = verify(StudioPalette.DUSK)
    @Test fun oled() = verify(StudioPalette.OLED)

    // Baseline aksen ochre direkam lewat CI (commit "Rekam baseline golden
    // aksen ochre dari CI") dan ditinjau visual sebelum dikunci ketat di sini.
    @Test fun lightOchre() = verify(StudioPalette.LIGHT, accentId = "ochre", suffix = "-ochre")
    @Test fun darkOchre() = verify(StudioPalette.DARK, accentId = "ochre", suffix = "-ochre")
    @Test fun duskOchre() = verify(StudioPalette.DUSK, accentId = "ochre", suffix = "-ochre")
    @Test fun oledOchre() = verify(StudioPalette.OLED, accentId = "ochre", suffix = "-ochre")
    @Test fun systemOchre() = verify(StudioPalette.SYSTEM, accentId = "ochre", suffix = "-ochre")

    // TAHAP 1 baseline golden StudioProgress: hanya merekam capture ke
    // build/golden-actual/ (langkah CI "Commit recorded goldens" menyalinnya
    // ke src/test/golden/). PR berikutnya menggantinya dengan verify ketat.
    @Test fun recordProgressGoldens() {
        var palette by mutableStateOf(StudioPalette.LIGHT)
        compose.setContent {
            AiStudioTheme(palette = palette, dynamicColor = false, reduceAnimations = true) {
                Surface(Modifier.width(240.dp).testTag("golden"), color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.padding(16.dp)) {
                        StudioProgress(Modifier.fillMaxWidth(), fraction = 0.65f)
                    }
                }
            }
        }
        for (current in listOf(StudioPalette.LIGHT, StudioPalette.DARK, StudioPalette.DUSK, StudioPalette.OLED)) {
            compose.runOnIdle { palette = current }
            val actualFile = File("build/golden-actual", "progress-" + current.name.lowercase() + ".png")
            actualFile.parentFile.mkdirs()
            compose.onNodeWithTag("golden").captureRoboImage(actualFile.path)
            assertTrue("Capture not written: $actualFile", actualFile.isFile)
        }
    }
}
