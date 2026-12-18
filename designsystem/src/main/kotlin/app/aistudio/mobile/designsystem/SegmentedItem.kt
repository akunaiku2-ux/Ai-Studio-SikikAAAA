package app.aistudio.mobile.designsystem

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** An individually lazy-loadable item. Place items in a selectable group with 2 dp spacing. */
@Composable
public fun SegmentedItem(
    selected: Boolean,
    first: Boolean,
    last: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val outerTop = if (first) 24.dp else 4.dp
    val outerBottom = if (last) 24.dp else 4.dp
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(topStart = outerTop, topEnd = outerTop, bottomStart = outerBottom, bottomEnd = outerBottom),
        color = if (selected) colors.primaryContainer else colors.surfaceContainer,
        contentColor = (if (selected) colors.onPrimaryContainer else colors.onSurface)
            .let { if (enabled) it else it.copy(alpha = 0.38f) },
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), content = content)
            if (selected) Icon(Sym.Check, contentDescription = null, modifier = Modifier.size(20.dp))
        }
    }
}
