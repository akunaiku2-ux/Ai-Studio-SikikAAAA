@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package app.aistudio.mobile.designsystem

import android.os.Build
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

public enum class StudioPalette { LIGHT, DARK, DUSK, OLED, SYSTEM }

public val LocalReduceAnimations = staticCompositionLocalOf { false }

private object InstantMotion : MotionScheme {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> = snap()
}

@Composable
public fun AiStudioTheme(
    palette: StudioPalette = StudioPalette.SYSTEM,
    dynamicColor: Boolean = true,
    accentId: String = "default",
    reduceAnimations: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val actual = if (palette != StudioPalette.SYSTEM) palette else
        if (isSystemInDarkTheme()) StudioPalette.DARK else StudioPalette.LIGHT
    val dark = actual != StudioPalette.LIGHT
    val useDynamic = usesDynamicColor(actual, dynamicColor, Build.VERSION.SDK_INT)
    val colors = if (Build.VERSION.SDK_INT >= 31 && useDynamic) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else studioColors(actual, accentId)
    CompositionLocalProvider(LocalReduceAnimations provides reduceAnimations) {
        MaterialExpressiveTheme(
            colorScheme = colors,
            motionScheme = if (reduceAnimations) InstantMotion else MotionScheme.expressive(),
            content = content,
        )
    }
}

internal fun studioColors(palette: StudioPalette, accentId: String): ColorScheme {
    val ochre = accentId == "ochre"
    if (palette == StudioPalette.LIGHT || palette == StudioPalette.SYSTEM) {
        val surface = Color(0xFFFAF9F5)
        return lightColorScheme(
            primary = if (ochre) Color(0xFF775516) else Color(0xFF315C49),
            onPrimary = Color.White,
            primaryContainer = if (ochre) Color(0xFFFFDEA6) else Color(0xFFCEE9D9),
            onPrimaryContainer = Color(0xFF17241D),
            background = surface, surface = surface,
            onBackground = Color(0xFF181C19), onSurface = Color(0xFF181C19),
            surfaceContainer = Color(0xFFEDEEE8),
        )
    }
    val surface = when (palette) {
        StudioPalette.DUSK -> Color(0xFF23242D)
        StudioPalette.OLED -> Color.Black
        else -> Color(0xFF121513)
    }
    return darkColorScheme(
        primary = if (ochre) Color(0xFFF0C77D) else Color(0xFFA9D2BA),
        onPrimary = Color(0xFF17241D),
        primaryContainer = if (ochre) Color(0xFF604517) else Color(0xFF254638),
        onPrimaryContainer = Color(0xFFF5F7F3),
        background = surface, surface = surface,
        onBackground = Color(0xFFF0F1EC), onSurface = Color(0xFFF0F1EC),
        surfaceContainer = when (palette) {
            StudioPalette.DUSK -> Color(0xFF30313C)
            StudioPalette.OLED -> Color(0xFF141414)
            else -> Color(0xFF232823)
        },
    )
}

/** System resolves to Light or Dark; Dusk and OLED always use the controlled palette. */
public fun usesDynamicColor(palette: StudioPalette, enabled: Boolean, sdkInt: Int): Boolean =
    enabled && sdkInt >= 31 &&
        (palette == StudioPalette.SYSTEM || palette == StudioPalette.LIGHT || palette == StudioPalette.DARK)
