package app.aistudio.mobile.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

/** A null fraction denotes work whose total is unknown. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
public fun StudioProgress(modifier: Modifier = Modifier, fraction: Float? = null) {
    val progress = fraction?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
    if (LocalReduceAnimations.current) {
        val semantics = if (progress == null) Modifier.progressSemantics() else Modifier.progressSemantics(progress)
        Box(modifier.then(semantics).height(4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(progress ?: 0.25f).background(MaterialTheme.colorScheme.primary))
        }
    } else if (progress == null) {
        LinearWavyProgressIndicator(modifier = modifier)
    } else {
        LinearWavyProgressIndicator(progress = { progress }, modifier = modifier)
    }
}
