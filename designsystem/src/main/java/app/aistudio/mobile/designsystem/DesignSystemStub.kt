package app.aistudio.mobile.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

// STUB-OWNER: ui
// Scaffold awal (Treaty B.3a). Agen UI mengganti SELURUH isi file ini dengan
// sistem desain Material 3 Expressive sungguhan (tema, tipografi, komponen).
object DesignSystemStub {
    const val OWNER: String = "ui"
}

@Composable
fun AiStudioThemeStub(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = lightColorScheme(), content = content)
}
