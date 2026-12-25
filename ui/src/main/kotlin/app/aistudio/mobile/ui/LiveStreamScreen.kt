package app.aistudio.mobile.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.LifecycleOwner
import app.aistudio.mobile.contract.*
import app.aistudio.mobile.designsystem.AiModalSheet
import app.aistudio.mobile.designsystem.LocalSheetClose
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun LiveStreamScreen(deps: UiDependencies, onBack: () -> Unit) {
    val account by deps.accounts.active.collectAsState(null)
    // A channel, pending permission result and transcript belong to one account.
    // Disposing this subtree cancels startup/collection on account switch.
    key(account?.id) {
        if (account == null) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)) {
                TextButton(onClick = onBack) { Text(stringResource(R.string.back_to_chat)) }
                Text(stringResource(R.string.no_active_account))
            }
        } else AccountLiveStreamScreen(deps, onBack)
    }
}

@Composable
private fun AccountLiveStreamScreen(deps: UiDependencies, onBack: () -> Unit) {
    val repository = deps.live
    val context = LocalContext.current
    val owner = LocalActivity.current as? LifecycleOwner
    val scope = rememberCoroutineScope()
    val models by deps.models.models.collectAsState(emptyList())
    val liveModels = models.filter { it.supportsLive }
    val micFlow = remember(repository) { repository.micLevel() }
    val mic by micFlow.collectAsState(0f)
    var modelId by rememberSaveable { mutableStateOf<String?>(null) }
    var pickModel by rememberSaveable { mutableStateOf(false) }
    var voice by rememberSaveable { mutableStateOf("Puck") }
    var pickVoice by rememberSaveable { mutableStateOf(false) }
    var video by rememberSaveable { mutableStateOf(false) }
    var affective by rememberSaveable { mutableStateOf(false) }
    var proactive by rememberSaveable { mutableStateOf(false) }
    var manual by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    var session by remember { mutableStateOf<LiveChannel?>(null) }
    var connection by remember { mutableStateOf<Job?>(null) }
    var requested by remember { mutableStateOf<LiveConfig?>(null) }
    var sending by remember { mutableStateOf<Job?>(null) }
    var activityJob by remember { mutableStateOf<Job?>(null) }
    var activityOpen by remember { mutableStateOf(false) }
    var manualSession by remember { mutableStateOf(false) }
    var state by remember { mutableStateOf(LiveTranscript()) }
    var error by remember { mutableStateOf<Int?>(null) }

    fun connect(config: LiveConfig) {
        if (connection != null) return
        error = null
        state = LiveTranscript()
        manualSession = config.manualActivityDetection
        activityOpen = false
        connection = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            var channel: LiveChannel? = null
            try {
                val opened = repository.start(config)
                // Record ownership before checking cancellation so the late channel is still closed.
                channel = opened
                coroutineContext.ensureActive()
                session = opened
                opened.events.collect { event ->
                    // A non-cooperative source can emit after the connection is cancelled.
                    coroutineContext.ensureActive()
                    state = state.apply(event)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = liveErrorMessage(e)
            } finally {
                // A send belongs to this channel, not to the next session.
                sending?.cancel()
                sending = null
                activityJob?.cancel()
                activityJob = null
                val shouldEnd = activityOpen
                activityOpen = false
                session = null
                val openedChannel = channel
                withContext(NonCancellable) {
                    if (shouldEnd && openedChannel != null) {
                        // Best effort: closing the session is still required if end stalls or fails.
                        try { withTimeoutOrNull(1_500) { openedChannel.endActivity() } } catch (_: Exception) { }
                    }
                    try { openedChannel?.close() } catch (_: Exception) { error = R.string.live_connection_error }
                }
                manualSession = false
                connection = null
            }
        }
        connection?.start()
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        val config = requested
        requested = null
        if (config != null) {
            val current = modelId?.let { LiveConfig(it, voiceName = voice, affectiveDialog = affective,
                proactiveAudio = proactive, withVideo = video, manualActivityDetection = manual) }
            when {
                !liveRequestStillValid(config, current, liveModels) -> error = R.string.live_setup_changed
                livePermissions(config.withVideo).all {
                    granted[it] == true || context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
                } -> connect(config)
                else -> error = R.string.live_permission_denied
            }
        }
    }
    val chosen = liveModels.firstOrNull { it.id == modelId }
    val active = connection != null
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = onBack) { Text(stringResource(R.string.back_to_chat)) }
        Text(stringResource(R.string.live_title), style = MaterialTheme.typography.headlineMedium)
        if (!active) {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().testTag("live_setup"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.lines.isNotEmpty()) {
                    item {
                        Text(stringResource(R.string.live_previous_transcript), style = MaterialTheme.typography.titleMedium)
                    }
                    items(state.lines) { line -> LiveTranscriptLine(line) }
                }
                item { Text(stringResource(R.string.live_permissions_note)) }
                item {
                    TextButton(enabled = liveModels.isNotEmpty(), onClick = { pickModel = true }) {
                        Text(chosen?.displayName ?: stringResource(R.string.pick_model))
                    }
                }
                if (liveModels.isEmpty()) item { Text(stringResource(R.string.live_no_models)) }
                item { TextButton(onClick = { pickVoice = true }) { Text(stringResource(R.string.live_voice, voice)) } }
                item { LiveOption(R.string.live_camera, video) { video = it } }
                item { LiveOption(R.string.live_affective, affective) { affective = it } }
                item { LiveOption(R.string.live_proactive, proactive) { proactive = it } }
                item { LiveOption(R.string.live_manual_mode, manual) { manual = it } }
                if (manual) item { Text(stringResource(R.string.live_manual_setup_note)) }
            }
        }
        if (active) {
            if (session != null && video && owner != null) AndroidView(
                modifier = Modifier.fillMaxWidth().height(160.dp),
                factory = { ctx -> PreviewView(ctx).apply { repository.bindCameraPreview(owner, surfaceProvider) } },
            )
            val micLabel = stringResource(R.string.live_mic_level)
            Text(micLabel)
            LinearProgressIndicator(progress = { if (mic.isFinite()) mic.coerceIn(0f, 1f) else 0f },
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = micLabel })
            val channel = session
            if (manualSession && channel != null) {
                if (!channel.supportsManualActivity) {
                    Text(stringResource(R.string.live_manual_unsupported), Modifier.politeStatus(), color = MaterialTheme.colorScheme.error)
                } else {
                    Text(stringResource(R.string.live_manual_note))
                    Button(enabled = activityJob == null, onClick = {
                        // Ignore actions queued before the disabled state recomposes,
                        // or from a channel whose connection is already closing.
                        if (activityJob != null || session !== channel || connection?.isActive != true) return@Button
                        error = null
                        val ending = activityOpen
                        activityJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                            val job = coroutineContext[Job]
                            try {
                                if (ending) channel.endActivity() else channel.beginActivity()
                                coroutineContext.ensureActive()
                                if (session === channel) activityOpen = !ending
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { if (session === channel) error = liveErrorMessage(e) }
                            finally { if (activityJob === job) activityJob = null }
                        }
                        activityJob?.start()
                    }) { Text(stringResource(if (activityOpen) R.string.live_manual_end else R.string.live_manual_begin)) }
                }
            }
        }
        if (active) LiveTranscriptFeed(state.lines, Modifier.weight(1f))
        if (state.interrupted) Text(stringResource(R.string.live_interrupted))
        (error ?: state.failure?.let(::liveErrorMessage))?.let {
            Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
        }
        if (!active) Button(enabled = chosen != null && requested == null, onClick = {
            if (requested != null || connection != null) return@Button
            val model = chosen ?: return@Button
            val config = LiveConfig(model.id, voiceName = voice, affectiveDialog = affective, proactiveAudio = proactive,
                withVideo = video, manualActivityDetection = manual)
            val missing = livePermissions(video).filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            if (missing.isEmpty()) connect(config) else {
                requested = config
                if (!launchLivePermissions { permission.launch(missing.toTypedArray()) }) {
                    requested = null
                    error = R.string.live_permission_denied
                }
            }
        }) { Text(stringResource(R.string.live_start)) }
        if (active) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(draft, { draft = it }, Modifier.weight(1f), maxLines = 2,
                    label = { Text(stringResource(R.string.composer_hint)) })
                Button(enabled = session != null && draft.isNotBlank() && sending == null, onClick = {
                    if (sending != null || connection?.isActive != true || draft.isBlank()) return@Button
                    val channel = session ?: return@Button
                    val text = draft
                    sending = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                        val job = coroutineContext[Job]
                        try {
                            channel.sendText(text)
                            coroutineContext.ensureActive()
                            if (session === channel && draft == text) draft = ""
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { if (session === channel) error = liveErrorMessage(e) }
                        finally { if (sending === job) sending = null }
                    }
                    sending?.start()
                }) { Text(stringResource(R.string.send_chat)) }
            }
            TextButton(onClick = { connection?.cancel() }) { Text(stringResource(R.string.live_end)) }
        }
    }
    if (pickModel) ModelPicker(liveModels, onDismiss = { pickModel = false }, onSelectChatModel = { modelId = it }, title = R.string.pick_model, liveMode = true, selectedId = chosen?.id)
    if (pickVoice) AiModalSheet({ pickVoice = false }) {
        val close = LocalSheetClose.current
        listOf("Puck", "Charon", "Kore", "Fenrir", "Aoede").forEach { name ->
            TextButton(onClick = { voice = name; close() }) { Text(name) }
        }
    }
}

@Composable
internal fun LiveTranscriptFeed(lines: List<LiveEvent.Transcript>, modifier: Modifier = Modifier) {
    val listState = rememberLazyListState()
    var followLatest by remember { mutableStateOf(true) }
    var keyboardFocused by remember { mutableStateOf(false) }
    val transcriptLabel = stringResource(R.string.live_transcript_accessibility)
    val scrollScope = rememberCoroutineScope()
    val focusColor = MaterialTheme.colorScheme.primary
    val dragging by listState.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(listState) {
        snapshotFlow { dragging to listState.canScrollForward }.collect { (isDragging, canScrollForward) ->
            if (isDragging) followLatest = !canScrollForward
        }
    }
    LaunchedEffect(lines, followLatest, dragging) {
        if (followLatest && !dragging && lines.isNotEmpty()) {
            listState.scrollToItem(lines.lastIndex)
            val lastSize = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.size ?: 0
            listState.scrollBy(lastSize.toFloat())
        }
    }
    Column(modifier.fillMaxWidth()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("live_transcript")
            .timelineUserScroll(listState) { followLatest = it }
            .then(if (keyboardFocused) Modifier.border(2.dp, focusColor) else Modifier)
            .semantics { contentDescription = transcriptLabel }
            .onFocusChanged { keyboardFocused = it.isFocused }
            .onPreviewKeyEvent { event ->
                val direction = when (event.key) {
                    Key.PageUp -> -1
                    Key.PageDown -> 1
                    else -> 0
                }
                if (direction == 0) false else {
                    if (event.type == KeyEventType.KeyDown) {
                        // Pause before the asynchronous scroll so new lines cannot
                        // race the reader's request back to the end.
                        followLatest = false
                        scrollScope.launch {
                            val layout = listState.layoutInfo
                            val page = (layout.viewportEndOffset - layout.viewportStartOffset).coerceAtLeast(1)
                            listState.scrollBy(direction * page.toFloat())
                            followLatest = !listState.canScrollForward
                        }
                    }
                    true
                }
            }
            .focusable(), state = listState,
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(lines) { line -> LiveTranscriptLine(line) }
        }
        if (!followLatest && lines.isNotEmpty()) {
            TextButton(onClick = { followLatest = true }, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.chat_jump_latest))
            }
        }
    }
}

@Composable
private fun LiveTranscriptLine(line: LiveEvent.Transcript) {
    Text(stringResource(if (line.fromUser) R.string.live_user_line else R.string.live_model_line, line.text))
}

@Composable
internal fun LiveOption(label: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(label), Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}

internal fun liveErrorMessage(error: Throwable): Int = when (error) {
    is CoreError.Unauthorized, is CoreError.Forbidden -> R.string.chat_auth_error
    is CoreError.Network, is CoreError.Timeout -> R.string.chat_network_error
    is CoreError.RateLimited -> R.string.chat_quota_error
    else -> R.string.live_connection_error
}

internal fun livePermissions(video: Boolean): List<String> = buildList {
    add(Manifest.permission.RECORD_AUDIO)
    if (video) add(Manifest.permission.CAMERA)
}

internal data class LiveTranscript(
    val lines: List<LiveEvent.Transcript> = emptyList(), val interrupted: Boolean = false, val failure: CoreError? = null,
) {
    fun apply(event: LiveEvent): LiveTranscript = when (event) {
        is LiveEvent.Transcript -> copy(lines = (lines + event).takeLast(200), interrupted = false)
        LiveEvent.Interrupted -> copy(interrupted = true)
        is LiveEvent.Failed -> copy(failure = event.error)
        is LiveEvent.AudioChunk, LiveEvent.TurnComplete -> this
    }
}

/** A permission result must not authorize a configuration that is no longer selected. */
internal fun liveRequestStillValid(requested: LiveConfig, current: LiveConfig?, models: List<ModelInfo>): Boolean =
    requested == current && models.any { it.id == requested.model && it.supportsLive }

internal inline fun launchLivePermissions(launch: () -> Unit): Boolean = try {
    launch()
    true
} catch (_: android.content.ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}
