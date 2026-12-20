package app.aistudio.mobile.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioColorsTest {
    @Test fun dynamicColorRequiresSupportedSdkEnabledPreferenceAndSupportedPalette() {
        for (palette in StudioPalette.entries) {
            assertFalse(usesDynamicColor(palette, false, 34))
            assertFalse(usesDynamicColor(palette, true, 30))
            assertEquals(palette in setOf(StudioPalette.SYSTEM, StudioPalette.LIGHT, StudioPalette.DARK),
                usesDynamicColor(palette, true, 31))
        }
    }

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
                s.onSecondaryContainer to s.secondaryContainer,
            )) {
                val a = foreground.luminance()
                val b = background.luminance()
                val ratio = (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
                assertTrue("$palette / $accent: $ratio", ratio >= 4.5)
            }
        }
    }

    @Test fun linkAndErrorTextMeetAaOnSupportedTonalSurfaces() {
        for (palette in StudioPalette.entries) for (accent in listOf("default", "ochre")) {
            val colors = studioColors(palette, accent)
            val surfaces = mapOf(
                "surface" to colors.surface,
                "surfaceContainerLowest" to colors.surfaceContainerLowest,
                "surfaceContainerLow" to colors.surfaceContainerLow,
                "surfaceContainer" to colors.surfaceContainer,
                "surfaceContainerHigh" to colors.surfaceContainerHigh,
                "surfaceContainerHighest" to colors.surfaceContainerHighest,
            )
            for ((surfaceName, background) in surfaces) {
                for ((role, foreground) in mapOf("primary" to colors.primary, "error" to colors.error,
                    "onSurface" to colors.onSurface, "onSurfaceVariant" to colors.onSurfaceVariant)) {
                    val a = foreground.luminance()
                    val b = background.luminance()
                    val ratio = (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
                    assertTrue("$palette / $accent: $role on $surfaceName is $ratio (needs 4.5)", ratio >= 4.5)
                }
            }
            for ((foreground, background) in listOf(colors.onError to colors.error, colors.onErrorContainer to colors.errorContainer)) {
                val a = foreground.luminance()
                val b = background.luminance()
                val ratio = (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
                assertTrue("$palette / $accent: error pair is $ratio (needs 4.5)", ratio >= 4.5)
            }
        }
    }

    @Test fun remainingStandardPairsMeetAaForEveryPaletteAndAccent() {
        for (palette in StudioPalette.entries) for (accent in listOf("default", "ochre")) {
            val s = studioColors(palette, accent)
            for ((name, foreground, background) in listOf(
                Triple("onSecondary/secondary", s.onSecondary, s.secondary),
                Triple("onTertiary/tertiary", s.onTertiary, s.tertiary),
                Triple("onTertiaryContainer/tertiaryContainer", s.onTertiaryContainer, s.tertiaryContainer),
                Triple("onSurfaceVariant/surfaceVariant", s.onSurfaceVariant, s.surfaceVariant),
                Triple("inverseOnSurface/inverseSurface", s.inverseOnSurface, s.inverseSurface),
            )) {
                val a = foreground.luminance()
                val b = background.luminance()
                val ratio = (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
                assertTrue("$palette / $accent: $name is $ratio (needs 4.5)", ratio >= 4.5)
            }
        }
    }

}
