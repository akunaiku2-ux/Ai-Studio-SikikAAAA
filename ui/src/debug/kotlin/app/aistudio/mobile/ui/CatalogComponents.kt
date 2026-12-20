package app.aistudio.mobile.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.aistudio.mobile.designsystem.AiModalSheet
import app.aistudio.mobile.designsystem.AiStudioTheme
import app.aistudio.mobile.designsystem.LocalSheetClose
import app.aistudio.mobile.designsystem.SegmentedGroup
import app.aistudio.mobile.designsystem.StudioPalette
import app.aistudio.mobile.designsystem.StudioProgress
import app.aistudio.mobile.designsystem.Sym
import app.aistudio.mobile.designsystem.TabularText
import app.aistudio.mobile.designsystem.TonalCircleIcon
import app.aistudio.mobile.designsystem.studioPressFeedback

/** Debug-only component examples, not a replacement for device or screenshot audits. */
@Composable
internal fun CatalogComponents(palette: StudioPalette, onBack: () -> Unit) {
    var enabled by rememberSaveable { mutableStateOf(true) }
    var reducedMotion by rememberSaveable { mutableStateOf(false) }
    var selection by rememberSaveable { mutableStateOf(0) }
    var showSheet by remember { mutableStateOf(false) }
    var clicked by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    AiStudioTheme(palette = palette, dynamicColor = false, reduceAnimations = reducedMotion) {
        Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TextButton(onClick = onBack) { Text(stringResource(R.string.catalog_components_back)) }
                Text(stringResource(R.string.catalog_components_title), Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineMedium)
                val enabledLabel = stringResource(R.string.catalog_components_enabled)
                val motionLabel = stringResource(R.string.catalog_components_reduce_motion)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(enabledLabel)
                    Switch(checked = enabled, onCheckedChange = { enabled = it },
                        modifier = Modifier.semantics { contentDescription = enabledLabel })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(motionLabel)
                    Switch(checked = reducedMotion, onCheckedChange = { reducedMotion = it },
                        modifier = Modifier.semantics { contentDescription = motionLabel })
                }
                Text(stringResource(R.string.catalog_components_segments), Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium)
                SegmentedGroup(listOf(0, 1, 2), selection, { value ->
                    stringResource(when (value) {
                        0 -> R.string.catalog_components_option_one
                        1 -> R.string.catalog_components_option_two
                        else -> R.string.catalog_components_option_three
                    })
                }, { selection = it }, enabled = enabled)
                Text(stringResource(R.string.catalog_components_actions), Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium)
                TonalCircleIcon(Sym.Add, stringResource(R.string.catalog_components_icon), { clicked = !clicked }, enabled = enabled)
                if (clicked) Text(stringResource(R.string.catalog_components_clicked), Modifier.politeStatus())
                Button(onClick = { showSheet = true }, enabled = enabled, interactionSource = interaction) {
                    Text(stringResource(R.string.catalog_components_sheet_open), Modifier.studioPressFeedback(interaction))
                }
                Text(stringResource(R.string.catalog_components_progress), Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.catalog_components_progress_known))
                StudioProgress(Modifier.fillMaxWidth(), fraction = 0.6f)
                Text(stringResource(R.string.catalog_components_progress_unknown))
                StudioProgress(Modifier.fillMaxWidth())
                TabularText(stringResource(R.string.token_count, 1280))
                Text(stringResource(R.string.catalog_components_code), Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium)
                CodeBlockCard("fun hello() = \"AI Studio\"", "kotlin", defaultWrap = true)
            }
        }
        if (showSheet) AiModalSheet(onDismiss = { showSheet = false }) {
            val close = LocalSheetClose.current
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.catalog_components_sheet_body))
                TextButton(onClick = close) { Text(stringResource(R.string.close_view)) }
            }
        }
    }
}
