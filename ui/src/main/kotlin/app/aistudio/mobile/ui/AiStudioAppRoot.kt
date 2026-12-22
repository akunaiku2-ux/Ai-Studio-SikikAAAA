package app.aistudio.mobile.ui

import android.os.Build

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.activity.compose.BackHandler
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.aistudio.mobile.contract.ThemeMode
import app.aistudio.mobile.contract.UiDependencies
import app.aistudio.mobile.contract.UiPreferences
import app.aistudio.mobile.designsystem.AiStudioTheme
import app.aistudio.mobile.designsystem.SegmentedGroup
import app.aistudio.mobile.designsystem.StudioPalette
import app.aistudio.mobile.designsystem.usesDynamicColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
public fun AiStudioAppRoot(deps: UiDependencies) {
    val prefs by deps.preferences.ui.collectAsState(UiPreferences())
    val account by deps.accounts.active.collectAsState(null)
    val scope = rememberCoroutineScope()
    val draftCleanupNotice by DraftCleanupNotice.current.collectAsState()
    var failed by remember(deps) { mutableStateOf(false) }
    val update: ((UiPreferences) -> UiPreferences) -> Unit = { transform ->
        scope.launch {
            failed = false
            try {
                deps.preferences.update(transform)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            }
        }
    }
    var destination by rememberSaveable(account?.id) { mutableStateOf(StudioDestination.CHAT) }
    var appliedSession by rememberSaveable(account?.id) { mutableStateOf<String?>(null) }
    var artifactSession by rememberSaveable(account?.id) { mutableStateOf<String?>(null) }
    var settingsSession by rememberSaveable(account?.id) { mutableStateOf<String?>(null) }
    val holder = rememberSaveableStateHolder()
    // Switching retains each account's state, but removal/sign-out must forget it.
    LaunchedEffect(deps.accounts, holder) {
        var previous: Set<String>? = null
        deps.accounts.accounts.collect { accounts ->
            val current = accounts.mapTo(mutableSetOf()) { it.id }
            previous?.minus(current)?.forEach { id -> holder.removeState("prompts:$id") }
            previous = current
        }
    }
    // Preserve the media form while navigating within this account, but discard it on account changes.
    val mediaHolder = key(account?.id) { rememberSaveableStateHolder() }
    BackHandler(enabled = destination != StudioDestination.CHAT) { destination = StudioDestination.CHAT }
    AiStudioTheme(prefs.themeMode.palette(), prefs.dynamicColor, prefs.accentId, prefs.reduceAnimations) {
        Column(Modifier.fillMaxSize()) {
            if (draftCleanupNotice != 0L) {
                val observedNotice = draftCleanupNotice
                Surface(color = MaterialTheme.colorScheme.errorContainer) {
                    Row(Modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.draft_cleanup_warning), Modifier.weight(1f).heightIn(max = 120.dp)
                            .verticalScroll(rememberScrollState()).politeStatus(),
                            color = MaterialTheme.colorScheme.onErrorContainer)
                        TextButton(onClick = { DraftCleanupNotice.dismiss(observedNotice) }) {
                            Text(stringResource(R.string.close_view))
                        }
                    }
                }
            }
            Box(Modifier.weight(1f)) {
        when (destination) {
            StudioDestination.ARTIFACTS -> artifactSession?.let { session ->
                ArtifactsScreen(deps, session) { destination = StudioDestination.CHAT }
            }
            StudioDestination.MEDIA -> mediaHolder.SaveableStateProvider("media-form") {
                GenerateMediaScreen(deps) { destination = StudioDestination.CHAT }
            }
            StudioDestination.LIVE -> LiveStreamScreen(deps) { destination = StudioDestination.CHAT }
            StudioDestination.TEMPLATES -> PromptTemplatesScreen(deps, onBack = { destination = StudioDestination.CHAT }, openChat = {
                appliedSession = it
                destination = StudioDestination.CHAT
            })
            StudioDestination.CHAT -> holder.SaveableStateProvider("prompts:${account?.id}") {
                PromptsScreen(deps, appliedSession, onAppliedSession = { appliedSession = null }, navigate = { destination = it },
                    openArtifacts = { artifactSession = it; destination = StudioDestination.ARTIFACTS },
                    openSettings = { settingsSession = it; destination = StudioDestination.APPEARANCE })
            }
            StudioDestination.APPEARANCE -> Surface(Modifier.fillMaxSize()) {
                Column(
                    Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TextButton(onClick = { destination = StudioDestination.CHAT }) { Text(stringResource(R.string.back_to_chat)) }
                    Text("AI Studio Mobile", style = MaterialTheme.typography.headlineMedium)
                    key(account?.id) {
                        AccountSettings(deps, account)
                        if (account != null) DriveJsonTransfers(deps.library, settingsSession) {
                            appliedSession = it
                            destination = StudioDestination.CHAT
                        }
                    }
                    Text(stringResource(R.string.appearance), style = MaterialTheme.typography.titleLarge)
                    SegmentedGroup(ThemeMode.entries, prefs.themeMode, { stringResource(it.label()) },
                        { mode -> update { it.copy(themeMode = mode) } })
                    PreferenceSwitch(stringResource(R.string.dynamic_color), prefs.dynamicColor) { enabled ->
                        update { it.copy(dynamicColor = enabled) }
                    }
                    if (Build.VERSION.SDK_INT < 31) Text(stringResource(R.string.dynamic_color_unavailable))
                    else if (prefs.dynamicColor && !usesDynamicColor(prefs.themeMode.palette(), true, Build.VERSION.SDK_INT)) {
                        Text(stringResource(R.string.dynamic_color_palette_note))
                    }
                    PreferenceSwitch(stringResource(R.string.reduce_motion), prefs.reduceAnimations) { enabled ->
                        update { it.copy(reduceAnimations = enabled) }
                    }
                    PreferenceSwitch(stringResource(R.string.code_wrap), prefs.wrapCode) { enabled ->
                        update { it.copy(wrapCode = enabled) }
                    }
                    AccentPicker(prefs) { accent -> update { it.copy(accentId = accent) } }
                    if (failed) Text(stringResource(R.string.preference_error), Modifier.politeStatus(), color = MaterialTheme.colorScheme.error)
                    HorizontalDivider()
                    ParameterGuide()
                }
            }
        }
            }
        }
    }
}

internal enum class StudioDestination { CHAT, APPEARANCE, TEMPLATES, LIVE, MEDIA, ARTIFACTS }

@Composable
private fun PreferenceSwitch(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, Modifier.weight(1f))
        Switch(value, onCheckedChange = null)
    }
}

@Composable
internal fun AccentPicker(prefs: UiPreferences, sdkInt: Int = Build.VERSION.SDK_INT, onSelect: (String) -> Unit) {
    val overridden = usesDynamicColor(prefs.themeMode.palette(), prefs.dynamicColor, sdkInt)
    Text(stringResource(R.string.settings_accent), style = MaterialTheme.typography.titleMedium)
    if (overridden) Text(stringResource(R.string.settings_accent_dynamic_note))
    SegmentedGroup(listOf("default", "ochre"), prefs.accentId, {
        stringResource(if (it == "ochre") R.string.settings_accent_ochre else R.string.settings_accent_default)
    }, onSelect, enabled = !overridden)
}

private fun ThemeMode.palette(): StudioPalette = when (this) {
    ThemeMode.LIGHT -> StudioPalette.LIGHT
    ThemeMode.DARK -> StudioPalette.DARK
    ThemeMode.DUSK -> StudioPalette.DUSK
    ThemeMode.PURE_OLED -> StudioPalette.OLED
    ThemeMode.SYSTEM -> StudioPalette.SYSTEM
}

private fun ThemeMode.label(): Int = when (this) {
    ThemeMode.LIGHT -> R.string.theme_light
    ThemeMode.DARK -> R.string.theme_dark
    ThemeMode.DUSK -> R.string.theme_dusk
    ThemeMode.PURE_OLED -> R.string.theme_oled
    ThemeMode.SYSTEM -> R.string.theme_system
}
