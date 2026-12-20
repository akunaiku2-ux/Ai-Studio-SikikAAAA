package app.aistudio.mobile.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.aistudio.mobile.contract.ThemeMode
import app.aistudio.mobile.designsystem.AiStudioTheme
import app.aistudio.mobile.designsystem.SegmentedGroup
import app.aistudio.mobile.designsystem.StudioPalette
import app.aistudio.mobile.designsystem.TabularText

internal class CatalogActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { Catalog() }
    }
}

@Composable
private fun Catalog() {
    var scenario by rememberSaveable { mutableStateOf(CatalogScenario.NORMAL) }
    var palette by rememberSaveable { mutableStateOf(StudioPalette.LIGHT) }
    var secondAccount by rememberSaveable { mutableStateOf(false) }
    var preview by rememberSaveable { mutableStateOf(false) }
    var components by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current.applicationContext
    val deps = remember(scenario, context) { FakeUiDependencies(scenario, context) }
    LaunchedEffect(deps, palette, secondAccount) {
        val mode = when (palette) {
            StudioPalette.OLED -> ThemeMode.PURE_OLED
            else -> ThemeMode.valueOf(palette.name)
        }
        deps.preferences.update { it.copy(themeMode = mode) }
        if (scenario != CatalogScenario.EMPTY) deps.accounts.switchTo(if (secondAccount) "secondary" else "primary")
    }
    BackHandler(enabled = preview || components) { preview = false; components = false }
    if (components) {
        CatalogComponents(palette = palette, onBack = { components = false })
    } else if (preview) {
        AiStudioAppRoot(deps)
    } else AiStudioTheme(palette = palette, dynamicColor = false) {
        Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.catalog_title), style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(R.string.catalog_local))
                Text(stringResource(R.string.catalog_json_subset))
                Text(stringResource(R.string.catalog_live_simulation))
                SegmentedGroup(StudioPalette.entries.filterNot { it == StudioPalette.SYSTEM }, palette, { value ->
                    stringResource(when (value) {
                        StudioPalette.LIGHT -> R.string.theme_light
                        StudioPalette.DARK -> R.string.theme_dark
                        StudioPalette.DUSK -> R.string.theme_dusk
                        StudioPalette.OLED -> R.string.theme_oled
                        StudioPalette.SYSTEM -> R.string.theme_system
                    })
                }, { palette = it })
                SegmentedGroup(CatalogScenario.entries, scenario, { value ->
                    stringResource(when (value) {
                        CatalogScenario.NORMAL -> R.string.catalog_normal
                        CatalogScenario.SLOW -> R.string.catalog_slow
                        CatalogScenario.FAILURE -> R.string.catalog_failure
                        CatalogScenario.EMPTY -> R.string.catalog_empty
                    })
                }, { scenario = it })
                if (scenario != CatalogScenario.EMPTY) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.catalog_second_account), Modifier.weight(1f))
                    Switch(secondAccount, { secondAccount = it })
                }
                TabularText(stringResource(R.string.token_count, 1280))
                TextButton(onClick = { components = true }) {
                    Text(stringResource(R.string.catalog_components_open))
                }
                Button(onClick = { preview = true }) {
                    Text(stringResource(R.string.catalog_open))
                }
            }
        }
    }
}
