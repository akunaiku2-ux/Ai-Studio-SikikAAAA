package app.aistudio.mobile.designsystem

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
public fun <T> SegmentedGroup(
    values: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Column(modifier.selectableGroup()) {
        values.forEachIndexed { index, value ->
            if (index > 0) Spacer(Modifier.fillMaxWidth().height(2.dp).background(MaterialTheme.colorScheme.surfaceContainer))
            val top = if (index == 0) 24.dp else 4.dp
            val bottom = if (index == values.lastIndex) 24.dp else 4.dp
            val colors = MaterialTheme.colorScheme
            val active = value == selected
            Surface(
                shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom),
                color = if (active) colors.primaryContainer else colors.surfaceContainer,
                contentColor = (if (active) colors.onPrimaryContainer else colors.onSurface)
                    .let { if (enabled) it else it.copy(alpha = 0.38f) },
            ) {
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .selectable(active, enabled = enabled, role = Role.RadioButton, onClick = { onSelect(value) })
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) { Text(label(value), style = MaterialTheme.typography.labelLarge) }
            }
        }
    }
}

@Composable
public fun TabularText(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"))
}
