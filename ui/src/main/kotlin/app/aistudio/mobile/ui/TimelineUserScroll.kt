package app.aistudio.mobile.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.scrollToIndex
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Track explicit reader navigation without treating newly appended content as a scroll. */
@Composable
internal fun Modifier.timelineUserScroll(state: LazyListState, onFollowChanged: (Boolean) -> Unit): Modifier {
    val callback by rememberUpdatedState(onFollowChanged)
    val scope = rememberCoroutineScope()
    val connection = remember(state) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && consumed.y != 0f) callback(!state.canScrollForward)
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (consumed.y != 0f) callback(!state.canScrollForward)
                return Velocity.Zero
            }
        }
    }
    return nestedScroll(connection).semantics {
        // LazyColumn's built-in accessibility action scrolls the state directly,
        // so it does not pass through nested scrolling. Preserve its behavior
        // while recording the reader's intention before the asynchronous move.
        scrollToIndex { index ->
            require(index >= 0 && index < state.layoutInfo.totalItemsCount) { "Scroll index out of bounds: $index" }
            callback(false)
            scope.launch {
                state.scrollToItem(index)
                callback(!state.canScrollForward)
            }
            true
        }
    }
}

/** A named, visibly focused keyboard target; descendant controls keep their own keys. */
@Composable
internal fun Modifier.timelineKeyboardNavigation(
    state: LazyListState,
    label: String,
    onFollowChanged: (Boolean) -> Unit,
): Modifier {
    var focused by remember(state) { mutableStateOf(false) }
    val callback by rememberUpdatedState(onFollowChanged)
    val scope = rememberCoroutineScope()
    val focusColor = MaterialTheme.colorScheme.primary
    return this
        .then(if (focused) Modifier.border(2.dp, focusColor) else Modifier)
        .semantics { contentDescription = label }
        .onFocusChanged { focused = it.isFocused }
        .onPreviewKeyEvent { event ->
            val direction = if (!focused) 0 else when (event.key) {
                Key.PageUp -> -1
                Key.PageDown -> 1
                else -> 0
            }
            if (direction == 0) false else {
                if (event.type == KeyEventType.KeyDown) {
                    // Pause before the asynchronous scroll so an appended item
                    // cannot race the reader's request back to the end.
                    callback(false)
                    scope.launch {
                        val layout = state.layoutInfo
                        val page = (layout.viewportEndOffset - layout.viewportStartOffset).coerceAtLeast(1)
                        state.scrollBy(direction * page.toFloat())
                        callback(!state.canScrollForward)
                    }
                }
                true
            }
        }
        .onRotaryScrollEvent { event ->
            val delta = event.verticalScrollPixels
            if (!focused || !delta.isFinite() || delta == 0f ||
                (delta < 0f && !state.canScrollBackward) || (delta > 0f && !state.canScrollForward)) {
                false
            } else {
                callback(false)
                scope.launch {
                    state.scrollBy(delta)
                    callback(!state.canScrollForward)
                }
                true
            }
        }
        .focusable()
}
