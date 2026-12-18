package app.aistudio.mobile.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.aistudio.mobile.contract.ModelInfo
import app.aistudio.mobile.designsystem.AiModalSheet
import app.aistudio.mobile.designsystem.LocalSheetClose
import app.aistudio.mobile.designsystem.SegmentedItem

internal enum class ModelFilter(val label: Int) {
    ALL(R.string.model_filter_all), THINKING(R.string.model_filter_thinking), FAST(R.string.model_filter_fast),
    MULTIMODAL(R.string.model_filter_multimodal), MEDIA(R.string.model_filter_media);

    fun matches(model: ModelInfo) = when (this) {
        ALL -> true
        THINKING -> model.supportsThinking
        FAST -> model.isFast
        MULTIMODAL -> model.supportsMultimodal
        MEDIA -> model.isMedia
    }
}

@Composable
internal fun ModelPicker(models: List<ModelInfo>, onDismiss: () -> Unit, onSelectChatModel: (String) -> Unit, title: Int = R.string.pick_model_new, liveMode: Boolean = false, selectedId: String? = null) {
    var filter by rememberSaveable { mutableStateOf(ModelFilter.ALL) }
    AiModalSheet(onDismiss) {
        val close = LocalSheetClose.current
        Text(stringResource(title), Modifier.padding(horizontal = 16.dp),
            style = MaterialTheme.typography.titleLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ModelFilter.entries.forEach { value ->
                FilterChip(filter == value, onClick = { filter = value }, label = { Text(stringResource(value.label)) })
            }
        }
        val candidates = models.filter(filter::matches)
        LazyColumn(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).selectableGroup()
                .background(MaterialTheme.colorScheme.surfaceContainer),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (candidates.isEmpty()) item { Text(stringResource(R.string.no_matching_models), Modifier.padding(16.dp)) }
            itemsIndexed(candidates, key = { _, model -> model.id }) { index, candidate ->
                SegmentedItem(
                    selected = candidate.id == selectedId,
                    first = index == 0,
                    last = index == candidates.lastIndex,
                    enabled = if (liveMode) candidate.supportsLive else !candidate.isMedia,
                    onClick = { onSelectChatModel(candidate.id); close() },
                ) {
                    Text(candidate.displayName, style = MaterialTheme.typography.labelLarge)
                    if (!liveMode && candidate.isMedia) Text(stringResource(R.string.media_model_note),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
