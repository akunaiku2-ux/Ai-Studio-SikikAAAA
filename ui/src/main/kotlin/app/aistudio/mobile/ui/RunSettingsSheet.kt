@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.aistudio.mobile.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.aistudio.mobile.contract.*
import app.aistudio.mobile.designsystem.AiModalSheet
import app.aistudio.mobile.designsystem.LocalSheetClose

@Composable
internal fun RunSettingsSheet(
    session: ChatSession,
    models: List<ModelInfo>,
    saving: Boolean,
    failed: Boolean,
    onDismiss: () -> Unit,
    onSave: (ChatSession, () -> Unit) -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val form = rememberSaveable(session.id, saver = RunSettingsForm.saver(session)) { RunSettingsForm(session) }
    val model = models.firstOrNull { it.id == session.model }
    AiModalSheet(onDismiss) {
        val close = LocalSheetClose.current
        Text(stringResource(R.string.run_settings), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleLarge)
        PrimaryTabRow(selectedTabIndex = tab) {
            listOf(R.string.run_model_system, R.string.run_parameters, R.string.run_tools).forEachIndexed { i, label ->
                Tab(tab == i, onClick = { tab = i }, text = { Text(stringResource(label)) })
            }
        }
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (tab) {
                0 -> {
                    Text(model?.displayName ?: session.model)
                    SettingsField(form.system, { form.system = it }, R.string.run_system_instruction)
                    Text(stringResource(R.string.run_interactions_unavailable), style = MaterialTheme.typography.bodySmall)
                }
                1 -> {
                    SettingsField(form.temperature, { form.temperature = it }, R.string.run_temperature)
                    SettingsField(form.topP, { form.topP = it }, R.string.run_top_p)
                    SettingsField(form.topK, { form.topK = it }, R.string.run_top_k)
                    SettingsField(form.maxTokens, { form.maxTokens = it }, R.string.run_max_tokens)
                    SettingsField(form.stops, { form.stops = it }, R.string.run_stop_sequences)
                    Text(stringResource(R.string.run_thinking), style = MaterialTheme.typography.titleMedium)
                    val thinkingSupported = model?.supportsThinking == true
                    if (!thinkingSupported) Text(stringResource(R.string.run_thinking_unavailable), style = MaterialTheme.typography.bodySmall)
                    else Text(stringResource(R.string.run_thinking_compatibility), style = MaterialTheme.typography.bodySmall)
                    val modes = ThinkingMode.entries
                    ChoiceField(stringResource(R.string.run_thinking_mode), form.thinkingMode, modes,
                        { stringResource(it.label) }, thinkingSupported) { form.chooseThinkingMode(it) }
                    if (form.thinkingMode == ThinkingMode.LEVEL) {
                        ChoiceField(stringResource(R.string.run_thinking_level), form.level, ThinkingLevel.entries,
                            { it.name }, thinkingSupported) { form.level = it; form.thinkingEdited = true }
                    }
                    if (form.thinkingMode == ThinkingMode.BUDGET) {
                        SettingsField(form.budget, { form.budget = it; form.thinkingEdited = true }, R.string.run_thinking_budget, thinkingSupported)
                    }
                    if (form.thinkingMode != ThinkingMode.DEFAULT) {
                        ToolSwitch(R.string.run_include_thoughts, form.includeThoughts, thinkingSupported) {
                            form.includeThoughts = it; form.thinkingEdited = true
                        }
                    }
                    ChoiceField(stringResource(R.string.run_media_resolution), form.resolution, MediaResolution.entries,
                        { if (it == MediaResolution.UNSPECIFIED) stringResource(R.string.run_default) else it.name }, true) { form.resolution = it }
                    ChoiceField(stringResource(R.string.run_response_format), form.responseFormat, ResponseFormat.entries,
                        { stringResource(it.label) }, true) { form.responseFormat = it }
                    if (form.responseFormat == ResponseFormat.JSON) {
                        SettingsField(form.schema, { form.schema = it }, R.string.run_schema)
                    }
                }
                2 -> {
                    ToolSwitch(R.string.run_search, form.search) { form.search = it }
                    ToolSwitch(R.string.run_maps, form.maps) { form.maps = it }
                    ToolSwitch(R.string.run_url, form.url) { form.url = it }
                    ToolSwitch(R.string.run_code, form.code) { form.code = it }
                    SettingsField(form.functions, { form.functions = it }, R.string.run_functions)
                    Text(stringResource(R.string.run_safety), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.run_safety_help), style = MaterialTheme.typography.bodySmall)
                    SafetyCategory.entries.forEach { category ->
                        val existing = form.safety.firstOrNull { it.category == category.apiName }?.threshold
                        val choices = listOf("") + SAFETY_THRESHOLDS + listOfNotNull(existing?.takeUnless { it in SAFETY_THRESHOLDS })
                        ChoiceField(stringResource(category.label), existing.orEmpty(), choices,
                            { if (it.isEmpty()) stringResource(R.string.run_default) else it }, true) {
                            form.setSafety(category.apiName, it)
                        }
                    }
                }
            }
        }
        Column(Modifier.padding(16.dp)) {
            if (!form.valid()) Text(stringResource(R.string.run_invalid), color = MaterialTheme.colorScheme.error)
            if (failed) Text(stringResource(R.string.preference_error), color = MaterialTheme.colorScheme.error)
            Button(enabled = form.valid() && !saving, onClick = { form.applyTo(session)?.let { onSave(it, close) } }) {
                Text(stringResource(R.string.run_save))
            }
        }
    }
}

@Composable
private fun SettingsField(value: String, change: (String) -> Unit, label: Int, enabled: Boolean = true) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), enabled = enabled, label = { Text(stringResource(label)) })
}

@Composable
private fun ToolSwitch(label: Int, value: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f))
        Switch(value, change, enabled = enabled)
    }
}

@Composable
private fun <T> ChoiceField(label: String, selected: T, values: List<T>, display: @Composable (T) -> String,
    enabled: Boolean, onSelect: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { if (enabled) expanded = !expanded }) {
        OutlinedTextField(value = display(selected), onValueChange = {}, readOnly = true, enabled = enabled,
            label = { Text(label) }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled))
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            values.forEach { value -> DropdownMenuItem(text = { Text(display(value)) }, onClick = {
                onSelect(value); expanded = false
            }) }
        }
    }
}
