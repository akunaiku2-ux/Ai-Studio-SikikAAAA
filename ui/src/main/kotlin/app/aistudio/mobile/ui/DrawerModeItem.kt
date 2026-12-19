package app.aistudio.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** One lazy drawer destination; gap takes the container tone rather than the drawer background. */
@Composable
internal fun DrawerModeItem(
    label: String, icon: ImageVector, selected: Boolean, enabled: Boolean = true,
    first: Boolean = false, last: Boolean = false, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val top = if (first) 24.dp else 4.dp
    val bottom = if (last) 24.dp else 4.dp
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).background(colors.surfaceContainer)
        .padding(bottom = if (last) 0.dp else 2.dp)) {
        Surface(
            shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom),
            color = if (selected) colors.primaryContainer else colors.surfaceContainerHigh,
            contentColor = (if (selected) colors.onPrimaryContainer else colors.onSurface)
                .let { if (enabled) it else it.copy(alpha = 0.38f) },
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .selectable(selected = selected, enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
                Text(label, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
