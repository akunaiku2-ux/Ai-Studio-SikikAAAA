package app.aistudio.mobile.ui

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import app.aistudio.mobile.contract.*
import app.aistudio.mobile.designsystem.SegmentedGroup
import coil3.compose.AsyncImage
import app.aistudio.mobile.designsystem.StudioProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.withContext
import java.io.File

internal val IMAGE_ASPECT_RATIOS = listOf("1:1", "3:4", "4:3", "9:16", "16:9")
internal val VIDEO_ASPECT_RATIOS = listOf("16:9", "9:16")

internal enum class MediaMode(val label: Int) {
    IMAGE(R.string.media_image), VIDEO(R.string.media_video), SPEECH(R.string.media_speech), MUSIC(R.string.media_music)
}

@Composable
internal fun GenerateMediaScreen(deps: UiDependencies, onBack: () -> Unit) {
    val models by deps.models.models.collectAsState(emptyList())
    val candidates = models.filter { it.isMedia && !it.supportsLive }
    val scope = rememberCoroutineScope()
    var mode by rememberSaveable { mutableStateOf(MediaMode.IMAGE) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var prompt by rememberSaveable { mutableStateOf("") }
    var imageAspectRatio by rememberSaveable { mutableStateOf("1:1") }
    var videoAspectRatio by rememberSaveable { mutableStateOf("16:9") }
    var multiSpeaker by rememberSaveable { mutableStateOf(false) }
    var firstSpeaker by rememberSaveable { mutableStateOf("Speaker 1") }
    var secondSpeaker by rememberSaveable { mutableStateOf("Speaker 2") }
    var voice by rememberSaveable { mutableStateOf("Kore") }
    var otherVoice by rememberSaveable { mutableStateOf("Puck") }
    var progress by remember { mutableStateOf<Float?>(null) }
    var results by remember { mutableStateOf(emptyList<MediaEvent.Result>()) }
    var generation by remember { mutableStateOf<Job?>(null) }
    var saving by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<Int?>(null) }
    val model = candidates.firstOrNull { it.id == selected }
    val ratio = if (mode == MediaMode.VIDEO) videoAspectRatio else imageAspectRatio
    val request = buildMediaRequest(mode, model?.id, prompt, ratio, multiSpeaker,
        firstSpeaker to voice, secondSpeaker to otherVoice)
    val busy = generation != null

    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = onBack) { Text(stringResource(R.string.back_to_chat)) }
        Text(stringResource(R.string.media_title), style = MaterialTheme.typography.headlineMedium)
        SegmentedGroup(MediaMode.entries, mode, { stringResource(it.label) }, { mode = it }, enabled = !busy)
        Text(stringResource(R.string.media_model_note_pick))
        if (candidates.isEmpty()) Text(stringResource(R.string.media_model_empty))
        else SegmentedGroup(candidates.map { it.id }, selected.orEmpty(),
            { id -> candidates.first { it.id == id }.displayName }, { selected = it }, enabled = !busy)
        OutlinedTextField(prompt, { prompt = it }, Modifier.fillMaxWidth(), enabled = !busy, maxLines = 8,
            label = { Text(stringResource(if (mode == MediaMode.SPEECH) R.string.media_speech_text else R.string.composer_hint)) })
        if (mode == MediaMode.IMAGE || mode == MediaMode.VIDEO) {
            val ratios = if (mode == MediaMode.IMAGE) IMAGE_ASPECT_RATIOS else VIDEO_ASPECT_RATIOS
            Text(stringResource(R.string.media_aspect_ratio))
            SegmentedGroup(ratios, ratio, { it }, { selectedRatio ->
                if (mode == MediaMode.IMAGE) imageAspectRatio = selectedRatio else videoAspectRatio = selectedRatio
            }, enabled = !busy)
        }
        if (mode == MediaMode.SPEECH) {
            FilterChip(multiSpeaker, enabled = !busy, onClick = { multiSpeaker = !multiSpeaker },
                label = { Text(stringResource(R.string.media_multi_speaker)) })
            if (multiSpeaker) OutlinedTextField(firstSpeaker, { firstSpeaker = it }, enabled = !busy, singleLine = true,
                label = { Text(stringResource(R.string.media_speaker_one)) })
            VoiceChoices(voice, enabled = !busy) { voice = it }
            if (multiSpeaker) {
                OutlinedTextField(secondSpeaker, { secondSpeaker = it }, enabled = !busy, singleLine = true,
                    label = { Text(stringResource(R.string.media_speaker_two)) })
                VoiceChoices(otherVoice, enabled = !busy) { otherVoice = it }
            }
        }
        if (busy) {
            StudioProgress(Modifier.fillMaxWidth(), fraction = progress)
            TextButton(onClick = { notice = R.string.media_cancelled; generation?.cancel() }) { Text(stringResource(R.string.stop_chat)) }
        } else Button(enabled = request != null && !saving, onClick = {
            // Disabled state is applied on recomposition; reject queued actions now.
            if (generation != null || saving) return@Button
            val task = request ?: return@Button
            notice = null
            results = emptyList()
            progress = null
            generation = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                val job = coroutineContext[Job]
                try {
                    deps.media.generate(task).collect { event ->
                        coroutineContext.ensureActive()
                        when (event) {
                            is MediaEvent.Progress -> progress = event.fraction?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
                            is MediaEvent.Result -> results = results + event
                        }
                    }
                    coroutineContext.ensureActive()
                    if (results.isEmpty()) notice = R.string.media_no_results
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { coroutineContext.ensureActive(); notice = mediaGenerationErrorMessage(e) }
                finally { if (generation === job) generation = null }
            }
            generation?.start()
        }) { Text(stringResource(R.string.media_generate)) }
        notice?.let { Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        if (results.isNotEmpty()) Text(stringResource(R.string.media_results_temporary))
        results.forEachIndexed { index, result -> key(index) {
            // Give every result, including audio/video players, an unambiguous accessible heading.
            if (results.size > 1) Text(stringResource(R.string.media_result_heading, index + 1),
                Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            MediaPreview(result, index, results.size > 1)
            Button(enabled = !saving, onClick = {
                // The enabled state updates on recomposition; a second action
                // can arrive before then, so guard the state synchronously too.
                if (saving) return@Button
                saving = true
                scope.launch {
                    try {
                        deps.media.saveToGallery(result.mimeType, result.bytes, "AI-Studio-${System.currentTimeMillis()}-${index + 1}")
                        coroutineContext.ensureActive()
                        notice = R.string.media_saved
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { coroutineContext.ensureActive(); notice = R.string.media_save_failure }
                    finally { saving = false }
                }
            }) { Text(if (results.size > 1) stringResource(R.string.media_save_numbered, index + 1) else stringResource(R.string.media_save)) }
        } }
    }
}

@Composable
private fun VoiceChoices(selected: String, enabled: Boolean, onSelect: (String) -> Unit) {
    SegmentedGroup(listOf("Kore", "Puck", "Charon", "Aoede"), selected, { it }, onSelect, enabled = enabled)
}

@Composable
private fun MediaPreview(result: MediaEvent.Result, index: Int, multiple: Boolean) {
    when {
        result.mimeType.startsWith("image/") -> ImageResultFrame {
            AsyncImage(result.bytes, if (multiple) stringResource(R.string.media_preview_numbered, index + 1) else stringResource(R.string.media_preview),
                Modifier.fillMaxSize())
        }
        result.mimeType.startsWith("video/") || result.mimeType.startsWith("audio/") -> PlaybackPreview(result)
        else -> Text(result.mimeType)
    }
}

/** Keep the controls below an image in place while asynchronous decoding changes its intrinsic size. */
@Composable
internal fun ImageResultFrame(content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxWidth().height(320.dp), contentAlignment = androidx.compose.ui.Alignment.Center, content = content)
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun PlaybackPreview(result: MediaEvent.Result) {
    val context = LocalContext.current
    var file by remember(result) { mutableStateOf<File?>(null) }
    var failed by remember(result) { mutableStateOf(false) }
    LaunchedEffect(result) {
        var temp: File? = null
        try {
            val source = withContext(Dispatchers.IO) {
                val extension = if (result.mimeType == "audio/wav") ".wav" else if (result.mimeType.startsWith("video/")) ".mp4" else ".media"
                File.createTempFile("media-preview-", extension, context.cacheDir).also { temp = it; it.writeBytes(result.bytes) }
            }
            file = source
            kotlinx.coroutines.awaitCancellation()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { withContext(NonCancellable + Dispatchers.IO) { temp?.delete() } }
    }
    file?.let { source ->
        val errorListener = remember(source) { playbackFailureListener { failed = true } }
        val player = remember(source) {
            ExoPlayer.Builder(context).build().apply {
                addListener(errorListener)
                setMediaItem(MediaItem.fromUri(Uri.fromFile(source)))
                prepare()
            }
        }
        DisposableEffect(player) { onDispose { player.removeListener(errorListener); player.release() } }
        AndroidView(factory = { PlayerView(it) }, update = { it.player = player },
            modifier = Modifier.fillMaxWidth().height(if (result.mimeType.startsWith("video/")) 240.dp else 100.dp))
    }
    if (failed) Text(stringResource(R.string.media_preview_failure), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

/** Present safe, actionable messages without displaying repository error details. */
internal fun mediaGenerationErrorMessage(error: Throwable): Int = when (error) {
    is CoreError.Unauthorized, is CoreError.Forbidden -> R.string.chat_auth_error
    is CoreError.Network, is CoreError.Timeout -> R.string.chat_network_error
    is CoreError.RateLimited -> R.string.chat_quota_error
    is CoreError.Cancelled -> R.string.media_cancelled
    else -> R.string.media_failure
}

/** Media3 reports decoder and source failures asynchronously, after prepare() returns. */
internal fun playbackFailureListener(onFailure: () -> Unit): Player.Listener = object : Player.Listener {
    override fun onPlayerError(error: PlaybackException) { onFailure() }
}

internal fun buildMediaRequest(mode: MediaMode, model: String?, prompt: String, aspectRatio: String, multiSpeaker: Boolean,
    first: Pair<String, String>, second: Pair<String, String>): MediaRequest? {
    val text = prompt.trim()
    if (model.isNullOrBlank() || text.isBlank()) return null
    return when (mode) {
        MediaMode.IMAGE -> if (aspectRatio in IMAGE_ASPECT_RATIOS) MediaRequest.Image(model, text, aspectRatio) else null
        MediaMode.VIDEO -> if (aspectRatio in VIDEO_ASPECT_RATIOS) MediaRequest.Video(model, text, aspectRatio) else null
        MediaMode.MUSIC -> MediaRequest.Music(model, text)
        MediaMode.SPEECH -> {
            val a = first.first.trim()
            val b = second.first.trim()
            if (multiSpeaker && (a.isEmpty() || b.isEmpty() || a.equals(b, ignoreCase = true))) return null
            MediaRequest.Speech(model, text, if (multiSpeaker) listOf(a to first.second, b to second.second) else listOf("" to first.second))
        }
    }
}
