package app.aistudio.mobile.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.scrollToIndex
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Velocity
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
            if (index < 0 || index >= state.layoutInfo.totalItemsCount) false else {
                callback(false)
                scope.launch {
                    state.scrollToItem(index)
                    callback(!state.canScrollForward)
                }
                true
            }
        }
    }
}
