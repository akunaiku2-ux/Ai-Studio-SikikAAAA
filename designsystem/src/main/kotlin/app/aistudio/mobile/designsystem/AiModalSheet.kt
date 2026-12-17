package app.aistudio.mobile.designsystem

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.launch

public val LocalSheetClose = staticCompositionLocalOf<() -> Unit> { {} }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun AiModalSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val reduceMotion = LocalReduceAnimations.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        val column = this
        CompositionLocalProvider(LocalSheetClose provides {
            if (reduceMotion) onDismiss() else scope.launch {
                state.hide()
                if (!state.isVisible) onDismiss()
            }
            Unit
        }) { content(column) }
    }
}
