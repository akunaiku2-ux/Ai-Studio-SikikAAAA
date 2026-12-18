package app.aistudio.mobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal data class ParameterHelp(val title: Int, val explanation: Int)

internal val PARAMETER_HELP = listOf(
    ParameterHelp(R.string.guide_system, R.string.guide_system_description),
    ParameterHelp(R.string.guide_sampling, R.string.guide_sampling_description),
    ParameterHelp(R.string.guide_output, R.string.guide_output_description),
    ParameterHelp(R.string.guide_thinking, R.string.guide_thinking_description),
    ParameterHelp(R.string.guide_media, R.string.guide_media_description),
    ParameterHelp(R.string.guide_json, R.string.guide_json_description),
    ParameterHelp(R.string.guide_tools, R.string.guide_tools_description),
    ParameterHelp(R.string.guide_safety, R.string.guide_safety_description),
    ParameterHelp(R.string.guide_interactions, R.string.guide_interactions_description),
)

@Composable
internal fun ParameterGuide() {
    var expanded by rememberSaveable { mutableStateOf<Int?>(null) }
    Text(stringResource(R.string.guide_title), style = MaterialTheme.typography.titleLarge)
    Text(stringResource(R.string.guide_caveat), style = MaterialTheme.typography.bodyMedium)
    PARAMETER_HELP.forEachIndexed { index, help ->
        val open = expanded == index
        val state = stringResource(if (open) R.string.guide_expanded else R.string.guide_collapsed)
        Column {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .semantics { stateDescription = state }
                .clickable(role = Role.Button) { expanded = if (open) null else index }
                .padding(vertical = 12.dp)) {
                Text(stringResource(help.title), style = MaterialTheme.typography.titleSmall)
            }
            if (open) Text(stringResource(help.explanation), Modifier.padding(bottom = 16.dp),
                style = MaterialTheme.typography.bodyMedium)
            HorizontalDivider()
        }
    }
}
