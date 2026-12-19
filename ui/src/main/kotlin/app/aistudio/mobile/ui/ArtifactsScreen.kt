package app.aistudio.mobile.ui

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.aistudio.mobile.contract.ArtifactFile
import app.aistudio.mobile.contract.ArtifactRepository
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

@Composable
internal fun ArtifactsScreen(deps: UiDependencies, sessionId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val shareTitle = stringResource(R.string.artifacts_share)
    val preferences by deps.preferences.ui.collectAsState(app.aistudio.mobile.contract.UiPreferences())
    var failed by remember(sessionId) { mutableStateOf(false) }
    var exporting by remember(sessionId) { mutableStateOf(false) }
    var exportJob by remember(deps.artifacts, sessionId) { mutableStateOf<Job?>(null) }
    // Consent applies only to the exact version selected, never to a restored or updated file.
    var previewTarget by remember(deps.artifacts, sessionId) { mutableStateOf<ArtifactFile?>(null) }
    var selectedPath by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    var closedFolders by rememberSaveable(sessionId) { mutableStateOf(arrayListOf<String>()) }
    var files by remember(deps.artifacts, sessionId) { mutableStateOf(emptyList<ArtifactFile>()) }
    var loading by remember(deps.artifacts, sessionId) { mutableStateOf(true) }
    var loadFailed by remember(deps.artifacts, sessionId) { mutableStateOf(false) }
    var loadJob by remember(deps.artifacts, sessionId) { mutableStateOf<Job?>(null) }
    fun loadFiles() {
        loadJob?.cancel()
        loadFailed = false
        loading = true
        loadJob = scope.launch(start = CoroutineStart.LAZY) {
            try {
                deps.artifacts.artifactsOf(sessionId).collect { value ->
                    coroutineContext.ensureActive()
                    if (previewTarget != null && value.none { it == previewTarget }) previewTarget = null
                    files = value
                    loading = false
                }
                coroutineContext.ensureActive()
                loading = false
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                coroutineContext.ensureActive()
                loading = false
                loadFailed = true
                previewTarget = null
                // Do not launch a chooser from an export started before observation failed.
                exportJob?.cancel()
            }
        }
        loadJob?.start()
    }
    LaunchedEffect(deps.artifacts, sessionId) { loadFiles() }
    DisposableEffect(deps.artifacts, sessionId) { onDispose { loadJob?.cancel(); exportJob?.cancel() } }
    val entries = remember(files, closedFolders) { artifactTree(files, closedFolders.toSet()) }
    val selected = files.firstOrNull { it.path == selectedPath }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = onBack) { Text(stringResource(R.string.back_to_chat)) }
        Text(stringResource(R.string.artifacts_title), style = MaterialTheme.typography.headlineMedium)
        if (failed) Text(stringResource(R.string.artifacts_failure), Modifier.politeStatus(), color = MaterialTheme.colorScheme.error)
        if (loadFailed) {
            Text(stringResource(R.string.artifacts_load_failure), Modifier.politeStatus(), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { loadFiles() }) { Text(stringResource(R.string.artifacts_retry_load)) }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (files.isEmpty() && !loading && !loadFailed) Text(stringResource(R.string.artifacts_empty))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(enabled = files.isNotEmpty() && !exporting && !loading && !loadFailed, onClick = {
                exporting = true
                failed = false
                exportJob = scope.launch(start = CoroutineStart.LAZY) {
                    try {
                        exportArtifactAndShare(deps.artifacts, sessionId) { result ->
                            val uri = Uri.parse(result)
                            require(uri.scheme == "content" && !uri.authority.isNullOrBlank())
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "application/zip"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                clipData = ClipData.newRawUri(null, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(send, shareTitle))
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { failed = true }
                    finally { exporting = false }
                }
                exportJob?.start()
            }) { Text(shareTitle) }
            if (selected?.path?.endsWith(".html", ignoreCase = true) == true) {
                TextButton(enabled = !loading && !loadFailed, onClick = { previewTarget = selected }) { Text(stringResource(R.string.artifacts_browser)) }
            }
        }
        if (exporting) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (selected == null) {
            LazyColumn(Modifier.weight(1f)) {
                items(entries, key = { "${it.folder}:${it.path}" }) { entry ->
                    val label = if (entry.folder) stringResource(
                        if (entry.path in closedFolders) R.string.artifacts_expand else R.string.artifacts_collapse,
                        entry.label,
                    ) else entry.label
                    TextButton(modifier = Modifier.fillMaxWidth().padding(start = (entry.depth.coerceAtMost(6) * 12).dp),
                        onClick = {
                            if (!entry.folder) { previewTarget = null; selectedPath = entry.path } else closedFolders = ArrayList(
                                if (entry.path in closedFolders) closedFolders - entry.path else closedFolders + entry.path,
                            )
                        }) { Text(label, Modifier.fillMaxWidth()) }
                }
            }
        } else {
            TextButton(onClick = { previewTarget = null; selectedPath = null }) { Text(stringResource(R.string.artifacts_tree)) }
            Text(selected.path, style = MaterialTheme.typography.titleSmall)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                CodeBlockCard(selected.content, selected.language, preferences.wrapCode)
            }
        }
    }
    val confirmedTarget = previewTarget
    if (confirmedTarget != null && confirmedTarget == selected && !loading && !loadFailed) AlertDialog(
        onDismissRequest = { previewTarget = null },
        title = { Text(stringResource(R.string.artifacts_browser)) },
        text = { Text(stringResource(R.string.artifacts_browser_warning)) },
        confirmButton = { TextButton(onClick = {
            previewTarget = null
            // Recheck the latest observation even if a click was queued before recomposition.
            if (!loading && !loadFailed && files.firstOrNull { it.path == selectedPath } == confirmedTarget) {
                try { deps.artifacts.openInExternalBrowser(confirmedTarget.content) } catch (_: Exception) { failed = true }
            }
        }) { Text(stringResource(R.string.artifacts_browser)) } },
        dismissButton = { TextButton(onClick = { previewTarget = null }) { Text(stringResource(R.string.close_view)) } },
    )
}

internal data class ArtifactEntry(val path: String, val label: String, val depth: Int, val folder: Boolean)

internal fun artifactTree(files: List<ArtifactFile>, closed: Set<String>): List<ArtifactEntry> {
    val entries = linkedMapOf<Pair<Boolean, String>, ArtifactEntry>()
    for (file in files.sortedBy { it.path }) {
        val parts = file.path.split('/')
        if (parts.any { it.isBlank() || it == "." || it == ".." || '\\' in it }) continue
        for ((index, part) in parts.withIndex()) {
            val path = parts.take(index + 1).joinToString("/")
            val folder = index < parts.lastIndex
            entries.putIfAbsent(folder to path, ArtifactEntry(path, part, index, folder))
            if (folder && path in closed) break
        }
    }
    return entries.values.toList()
}

/** Do not launch an external chooser for an export that returned after the screen was cancelled. */
internal suspend fun exportArtifactAndShare(repository: ArtifactRepository, sessionId: String, share: (String) -> Unit) {
    val result = repository.export(sessionId)
    coroutineContext.ensureActive()
    share(result)
}
