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
import app.aistudio.mobile.contract.ChatSession
import app.aistudio.mobile.contract.ModelInfo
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
    val form = remember(session.id) { RunSettingsForm(session) }
    val valid = form.valid()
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
                    Text(models.firstOrNull { it.id == session.model }?.displayName ?: session.model)
                    SettingsField(form.system, { form.system = it }, R.string.run_system_instruction)
                }
                1 -> {
                    SettingsField(form.temperature, { form.temperature = it }, R.string.run_temperature)
                    SettingsField(form.topP, { form.topP = it }, R.string.run_top_p)
                    SettingsField(form.topK, { form.topK = it }, R.string.run_top_k)
                    SettingsField(form.maxTokens, { form.maxTokens = it }, R.string.run_max_tokens)
                    SettingsField(form.stops, { form.stops = it }, R.string.run_stop_sequences)
                }
                2 -> {
                    ToolSwitch(R.string.run_search, form.search) { form.search = it }
                    ToolSwitch(R.string.run_maps, form.maps) { form.maps = it }
                    ToolSwitch(R.string.run_url, form.url) { form.url = it }
                    ToolSwitch(R.string.run_code, form.code) { form.code = it }
                    SettingsField(form.functions, { form.functions = it }, R.string.run_functions)
                }
            }
        }
        Column(Modifier.padding(16.dp)) {
            if (!valid) Text(stringResource(R.string.run_invalid), color = MaterialTheme.colorScheme.error)
            if (failed) Text(stringResource(R.string.preference_error), color = MaterialTheme.colorScheme.error)
            Button(enabled = valid && !saving, onClick = { form.applyTo(session)?.let { onSave(it, close) } }) {
                Text(stringResource(R.string.run_save))
            }
        }
    }
}

internal class RunSettingsForm(session: ChatSession) {
    var system by mutableStateOf(session.systemInstruction.orEmpty())
    var temperature by mutableStateOf(session.settings.temperature?.toString().orEmpty())
    var topP by mutableStateOf(session.settings.topP?.toString().orEmpty())
    var topK by mutableStateOf(session.settings.topK?.toString().orEmpty())
    var maxTokens by mutableStateOf(session.settings.maxOutputTokens?.toString().orEmpty())
    var stops by mutableStateOf(session.settings.stopSequences.joinToString("\n"))
    var search by mutableStateOf(session.tools.googleSearch)
    var maps by mutableStateOf(session.tools.googleMaps)
    var url by mutableStateOf(session.tools.urlContext)
    var code by mutableStateOf(session.tools.codeExecution)
    var functions by mutableStateOf(session.tools.functionDeclarationsJson.orEmpty())

    fun valid() = temperature.inRange(0.0..2.0) && topP.inRange(0.0..1.0) && topK.isPositiveInt() && maxTokens.isPositiveInt()

    fun applyTo(session: ChatSession): ChatSession? = if (!valid()) null else session.copy(
        systemInstruction = system.takeUnless(String::isBlank),
        settings = session.settings.copy(
            temperature = temperature.number(), topP = topP.number(), topK = topK.trim().toIntOrNull(),
            maxOutputTokens = maxTokens.trim().toIntOrNull(), stopSequences = stops.lines().filterNot(String::isBlank),
        ),
        tools = session.tools.copy(googleSearch = search, googleMaps = maps, urlContext = url, codeExecution = code,
            functionDeclarationsJson = functions.takeUnless(String::isBlank)),
    )

    private fun String.number() = trim().replace(',', '.').toDoubleOrNull()
    private fun String.inRange(range: ClosedFloatingPointRange<Double>) = isBlank() || number()?.let { it in range } == true
    private fun String.isPositiveInt() = isBlank() || trim().toIntOrNull()?.let { it > 0 } == true
}

@Composable
private fun SettingsField(value: String, change: (String) -> Unit, label: Int) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(stringResource(label)) })
}

@Composable
private fun ToolSwitch(label: Int, value: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f))
        Switch(value, change)
    }
}
