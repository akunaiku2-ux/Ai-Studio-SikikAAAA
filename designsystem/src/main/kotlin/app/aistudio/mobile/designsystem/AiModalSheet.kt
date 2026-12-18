package app.aistudio.mobile.designsystem

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.launch

public val LocalSheetClose = staticCompositionLocalOf<() -> Unit> { {} }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun AiModalSheet(
    onDismiss: () -> Unit,
    dismissible: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val userMayDismiss = rememberUpdatedState(dismissible)
    val programmaticClose = remember { mutableStateOf(false) }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { target ->
        target != SheetValue.Hidden || userMayDismiss.value || programmaticClose.value
    })
    val scope = rememberCoroutineScope()
    val reduceMotion = LocalReduceAnimations.current
    ModalBottomSheet(
        onDismissRequest = { if (userMayDismiss.value) onDismiss() },
        sheetState = state,
        sheetGesturesEnabled = dismissible,
    ) {
        val column = this
        CompositionLocalProvider(LocalSheetClose provides {
            if (reduceMotion) onDismiss() else scope.launch {
                programmaticClose.value = true
                try {
                    state.hide()
                    if (!state.isVisible) onDismiss()
                } finally {
                    programmaticClose.value = false
                }
            }
            Unit
        }) { content(column) }
    }
}
