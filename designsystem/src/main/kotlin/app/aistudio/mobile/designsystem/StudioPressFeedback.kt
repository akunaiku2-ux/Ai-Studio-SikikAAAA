package app.aistudio.mobile.designsystem

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

/** Apply to button content, not its clickable container, to preserve the touch target. */
@Composable
public fun Modifier.studioPressFeedback(interactionSource: InteractionSource): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val reduceMotion = LocalReduceAnimations.current
    val scale by animateFloatAsState(
        targetValue = pressScaleTarget(pressed, reduceMotion),
        animationSpec = if (reduceMotion) snap() else spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "studio press scale",
    )
    return graphicsLayer { scaleX = scale; scaleY = scale }
}

internal fun pressScaleTarget(pressed: Boolean, reduceMotion: Boolean): Float =
    if (pressed && !reduceMotion) 0.96f else 1f
