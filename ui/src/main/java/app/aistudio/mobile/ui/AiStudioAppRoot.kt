package app.aistudio.mobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.aistudio.mobile.contract.UiDependencies
import app.aistudio.mobile.designsystem.AiStudioThemeStub

// STUB-OWNER: ui
// Scaffold awal (Treaty B.3a): titik masuk tetap Treaty B.5 dibekukan sebagai
// AiStudioAppRoot(deps). Agen UI mengganti SELURUH isi file ini dengan seluruh
// layar Compose sungguhan. UI tidak memakai Hilt (Treaty B.5).
@Composable
fun AiStudioAppRoot(deps: UiDependencies) {
    val active by deps.accounts.active.collectAsState(initial = null)
    AiStudioThemeStub {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("AI Studio Mobile")
            Text(
                when {
                    active == null -> "Stub UI agen UI — belum ada akun aktif."
                    else -> "Stub UI agen UI — akun aktif: ${active?.email}"
                },
            )
        }
    }
}
