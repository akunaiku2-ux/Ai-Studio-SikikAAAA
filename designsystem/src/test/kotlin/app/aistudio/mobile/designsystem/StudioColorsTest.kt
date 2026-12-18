package app.aistudio.mobile.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioColorsTest {
    @Test fun oledSurfaceIsPureBlack() {
        val scheme = studioColors(StudioPalette.OLED, "default")
        assertEquals(Color.Black, scheme.surface)
        assertEquals(Color.Black, scheme.background)
    }

    @Test fun coreTextPairsMeetAaForEveryPaletteAndAccent() {
        for (palette in StudioPalette.entries) for (accent in listOf("default", "ochre")) {
            val s = studioColors(palette, accent)
            for ((foreground, background) in listOf(
                s.onSurface to s.surface,
                s.onSurface to s.surfaceContainer,
                s.onBackground to s.background,
                s.onPrimary to s.primary,
                s.onPrimaryContainer to s.primaryContainer,
            )) {
                val a = foreground.luminance()
                val b = background.luminance()
                val ratio = (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
                assertTrue("$palette / $accent: $ratio", ratio >= 4.5)
            }
        }
    }
}
