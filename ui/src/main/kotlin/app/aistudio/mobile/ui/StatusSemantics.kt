package app.aistudio.mobile.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics

/** Announce asynchronous status changes without interrupting the current spoken phrase. */
internal fun Modifier.politeStatus(): Modifier = semantics { liveRegion = LiveRegionMode.Polite }
