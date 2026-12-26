package app.aistudio.mobile.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.aistudio.mobile.contract.ChatRepository
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.TemplateSaveResult
import app.aistudio.mobile.contract.TemplateDeleteResult
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import java.util.UUID

@Composable
internal fun PromptTemplatesScreen(deps: UiDependencies, onBack: () -> Unit, openChat: (String) -> Unit) {
    val account by deps.accounts.active.collectAsState(null)
    // Discard editors, confirmations and in-flight screen work when the account changes.
    key(account?.id) {
        if (account == null) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)) {
                TextButton(onClick = onBack) { Text(stringResource(R.string.back_to_chat)) }
                Text(stringResource(R.string.no_active_account))
            }
        } else AccountTemplatesScreen(deps, onBack, openChat)
    }
}

@Composable
private fun AccountTemplatesScreen(deps: UiDependencies, onBack: () -> Unit, openChat: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val account by deps.accounts.active.collectAsState(null)
    val context = LocalContext.current
    val draftStore = remember(context.applicationContext) { TemplateDraftStore(context.applicationContext) }
    // Do not sweep account directories using an asynchronous account-list
    // snapshot: sign-in can change the list before deletion (#393). Confirmed
    // Settings sign-out still cleans its own account; crash recovery remains
    // a privacy-retention limitation until lifecycle and storage are coordinated.
    var search by rememberSaveable { mutableStateOf("") }
    var editor by rememberSaveable { mutableStateOf<String?>(null) }
    // Do not restore destructive consent without the exact observed template.
    var deleteTarget by remember { mutableStateOf<PromptTemplate?>(null) }
    var deleteConflict by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var templates by remember { mutableStateOf(emptyList<PromptTemplate>()) }
    var loadJob by remember { mutableStateOf<Job?>(null) }
    fun loadTemplates() {
        loadJob?.cancel()
        loading = true
        loadFailed = false
        loadJob = scope.launch(start = CoroutineStart.LAZY) {
            try {
                deps.templates.templates.collect { items ->
                    coroutineContext.ensureActive()
                    templates = items
                    loading = false
                }
                coroutineContext.ensureActive()
                loading = false
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                coroutineContext.ensureActive()
                loading = false
                loadFailed = true
            }
        }
        loadJob?.start()
    }
    LaunchedEffect(deps.templates) { loadTemplates() }
    val models by deps.models.models.collectAsState(emptyList())
    val model = models.firstOrNull { !it.isMedia }
    val matches = templates.filter { it.title.contains(search, true) || it.category.contains(search, true) }
    val canAct = !busy && !loading && !loadFailed

    fun perform(action: suspend () -> Unit) {
        if (!canAct) return
        busy = true
        failed = false
        scope.launch {
            try { action() } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true } finally { busy = false }
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = onBack) { Text(stringResource(R.string.back_to_chat)) }
        Text(stringResource(R.string.templates_title), style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.templates_search)) }, singleLine = true)
        Button(enabled = canAct, onClick = { editor = "" }) { Text(stringResource(R.string.templates_new)) }
        if (loading) app.aistudio.mobile.designsystem.StudioProgress(Modifier.fillMaxWidth())
        if (loadFailed) {
            Text(stringResource(R.string.templates_load_failure), Modifier.politeStatus(), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { loadTemplates() }) {
                Text(stringResource(R.string.templates_retry_load))
            }
        }
        if (failed && editor == null) Text(stringResource(R.string.templates_failure), Modifier.politeStatus(), color = MaterialTheme.colorScheme.error)
        if (model == null) Text(stringResource(R.string.chat_no_models))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (matches.isEmpty() && !loading && !loadFailed) item { Text(stringResource(R.string.templates_empty)) }
            items(matches, key = { it.id }) { template ->
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium) {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        Text(template.title, style = MaterialTheme.typography.titleMedium)
                        if (template.category.isNotBlank()) Text(template.category)
                        val applyDescription = stringResource(R.string.templates_apply_named, template.title)
                        val editDescription = stringResource(R.string.templates_edit_named, template.title)
                        val deleteDescription = stringResource(R.string.templates_delete_named, template.title)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(modifier = Modifier.semantics { contentDescription = applyDescription }, enabled = model != null && canAct, onClick = {
                                val selected = model ?: return@TextButton
                                perform { openChat(applyPromptTemplate(deps.chats, selected.id, template)) }
                            }) { Text(stringResource(R.string.templates_apply)) }
                            TextButton(modifier = Modifier.semantics { contentDescription = editDescription }, enabled = canAct, onClick = { editor = template.id }) { Text(stringResource(R.string.templates_edit)) }
                            TextButton(modifier = Modifier.semantics { contentDescription = deleteDescription }, enabled = canAct, onClick = { deleteConflict = false; deleteTarget = template }) { Text(stringResource(R.string.attachment_remove)) }
                        }
                    }
                }
            }
        }
    }
    val editId = editor
    val existing = templates.firstOrNull { it.id == editId }
    // Preserve the editor if a previously visible template disappears while it is being edited.
    val editorSnapshot = rememberSaveable(editId, stateSaver = TemplateSnapshotSaver) { mutableStateOf(existing) }
    var snapshotCaptured by rememberSaveable(editId) { mutableStateOf(existing != null) }
    LaunchedEffect(editId, existing) {
        if (editId != null && existing != null && editorSnapshot.value == null && !snapshotCaptured) {
            editorSnapshot.value = existing
            snapshotCaptured = true
        }
    }
    // If saved state could not be decoded, never silently accept the current version as the old one.
    if (editId != null && editId.isNotEmpty() && snapshotCaptured && editorSnapshot.value == null) {
        AlertDialog(onDismissRequest = { editor = null },
            title = { Text(stringResource(R.string.templates_edit)) },
            text = { Text(stringResource(R.string.templates_snapshot_unavailable)) },
            confirmButton = { TextButton(onClick = { editor = null }) { Text(stringResource(R.string.close_view)) } })
    }
    // A returned conflict remains authoritative across saved-state recreation, even
    // if the observed list has not caught up (or returns to an identical value).
    var editorConflict by rememberSaveable(editId) { mutableStateOf(false) }
    val missing = editId != null && editId.isNotEmpty() && existing == null && !loading && !loadFailed
    // Baseline ringan (Issue #252) hanya membawa id+revision: perubahan
    // dideteksi dari revision yang tidak sama (revision selalu naik pada
    // setiap simpan, treaty 0004), bukan dari kesetaraan konten penuh.
    val editorSnapshotValue = editorSnapshot.value
    val baselineChanged = editorSnapshotValue != null && existing != null &&
        if (editorSnapshotValue.isLightBaseline()) existing.revision != editorSnapshotValue.revision
        else existing != editorSnapshotValue
    val changed = editId != null && editId.isNotEmpty() && existing != null &&
        editorSnapshotValue != null && baselineChanged && !loading && !loadFailed
    if (editId != null && (editId.isEmpty() || editorSnapshotValue != null)) key(editId) {
        // Untuk baseline ringan, field editor dan settings pada simpan
        // diambil dari data tersimpan terkini; simpan tetap terkunci
        // oleh `changed` (revision) dan penjaga CAS di bawah sehingga
        // settings versi lama tidak pernah menimpa perubahan lain.
        val editorTemplate = if (editorSnapshotValue?.isLightBaseline() == true) existing else editorSnapshotValue
        // Empty is reserved for a new editor; an existing id may literally be "new".
        val draftKey = editId
        val draftBaselineRevision = editorSnapshotValue?.revision ?: 0L
        // Shared with the dispose callback, which must not resurrect a saved draft.
        val discardDraftOnDispose = remember { mutableStateOf(false) }
        val draftWriter = remember(account?.id, draftKey) { TemplateDraftWriter() }
        TemplateEditor(editorTemplate, busy, failed, loading, loadFailed, missing, changed || editorConflict,
            draftStore = draftStore, accountId = account?.id, templateId = draftKey,
            baselineRevision = draftBaselineRevision, discardDraftOnDispose = discardDraftOnDispose, draftWriter = draftWriter,
            onRetry = { loadTemplates() }, onClose = { editor = null }) { updated ->
            val current = templates.firstOrNull { it.id == editId }
            val unchanged = if (editorSnapshotValue?.isLightBaseline() == true) {
                current?.revision == editorSnapshotValue.revision
            } else current == editorSnapshotValue
            if (!busy && !loading && !loadFailed && (editId.isEmpty() || unchanged)) {
                perform {
                    val result = deps.templates.saveIfUnchanged(updated)
                    coroutineContext.ensureActive()
                    when (result) {
                        is TemplateSaveResult.Saved -> {
                            discardDraftOnDispose.value = true
                            val owner = account?.id
                            if (owner != null) withContext(NonCancellable + Dispatchers.IO) { draftStore.finishSavedEditor(owner, draftKey, draftBaselineRevision, draftWriter) }
                            editor = null
                        }
                        TemplateSaveResult.Conflict -> editorConflict = true
                    }
                }
            }
        }
    }
    deleteTarget?.let { target ->
        val latest = templates.firstOrNull { it.id == target.id }
        val stale = deleteConflict || (!loading && !loadFailed && latest != target)
        AlertDialog(onDismissRequest = { if (!busy) deleteTarget = null },
            title = { Text(stringResource(R.string.templates_confirm_delete)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.templates_delete_target, target.title))
                    Text(stringResource(R.string.templates_delete_draft_retained))
                    if (stale) Text(stringResource(R.string.templates_changed), Modifier.politeStatus(), color = MaterialTheme.colorScheme.error)
                    if (loadFailed) {
                        Text(stringResource(R.string.templates_load_failure), Modifier.politeStatus(), color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { loadTemplates() }) { Text(stringResource(R.string.templates_retry_load)) }
                    }
                    if (loading) app.aistudio.mobile.designsystem.StudioProgress(Modifier.fillMaxWidth())
                }
            },
            confirmButton = { TextButton(enabled = canAct && !stale, onClick = {
                // Guard a click queued before the latest observed list recomposes.
                if (!busy && !loading && !loadFailed && !deleteConflict && templates.firstOrNull { it.id == target.id } == target) perform {
                    val result = deps.templates.deleteIfUnchanged(target)
                    coroutineContext.ensureActive()
                    when (result) {
                        TemplateDeleteResult.Deleted -> {
                            // A different editor can write a newer draft during the
                            // remote delete. There is no per-draft ownership token:
                            // preserve it rather than delete potentially unsaved work.
                            deleteTarget = null
                        }
                        TemplateDeleteResult.Conflict -> deleteConflict = true
                    }
                }
            }) { Text(stringResource(R.string.attachment_remove)) } },
            dismissButton = { TextButton(enabled = !busy, onClick = { deleteTarget = null }) { Text(stringResource(R.string.close_view)) } },
        )
    }
}

private data class OpenedTemplateDraft(val data: TemplateDraftData, val lease: Long?, val restored: Boolean, val conflict: Boolean)

@Composable
internal fun TemplateEditor(
    template: PromptTemplate?, busy: Boolean, failed: Boolean, loading: Boolean, loadFailed: Boolean, missing: Boolean, changed: Boolean,
    draftStore: TemplateDraftStore? = null, accountId: String? = null, templateId: String = "new",
    baselineRevision: Long = 0L, discardDraftOnDispose: State<Boolean>, draftWriter: TemplateDraftWriter? = null,
    onDraftRetryObserved: () -> Unit = {}, onDraftWriteObserved: (DraftWriteResult) -> Unit = {},
    onDraftTrace: (String) -> Unit = {},
    onRetry: () -> Unit, onClose: () -> Unit, onSave: (PromptTemplate) -> Unit,
) {
    // Read and validate potentially large drafts away from the main thread.
    // Do not expose editable fields until the matching snapshot is ready.
    var opened by remember(draftStore, accountId, templateId, baselineRevision) {
        mutableStateOf<OpenedTemplateDraft?>(null)
    }
    // Bind the lease to this editor before the IO coroutine can be delayed past sign-out.
    val lease = remember(draftStore, accountId, templateId, baselineRevision) {
        if (draftStore != null && accountId != null) draftStore.acquireWriteLease(accountId) else null
    }
    var draftReadFailed by remember(draftStore, accountId, templateId, baselineRevision) { mutableStateOf(false) }
    var draftReadRetry by remember(draftStore, accountId, templateId, baselineRevision) { mutableIntStateOf(0) }
    LaunchedEffect(draftStore, accountId, templateId, baselineRevision, draftReadRetry) {
        val result = withContext(Dispatchers.IO) {
            if (draftStore != null && accountId != null) {
                draftStore.loadForEditor(accountId, templateId, baselineRevision)
            } else Result.success(TemplateDraftRead(null))
        }
        coroutineContext.ensureActive()
        result.fold(
            onSuccess = { read ->
                val persisted = read.data
                opened = OpenedTemplateDraft(persisted ?: TemplateDraftData(
                    title = template?.title.orEmpty(), category = template?.category.orEmpty(),
                    system = template?.systemInstruction.orEmpty(), prompt = template?.userPrompt.orEmpty(),
                ), lease, restored = persisted != null, conflict = read.conflict)
            },
            onFailure = { draftReadFailed = true },
        )
    }
    val ready = opened
    if (ready == null) {
        AlertDialog(onDismissRequest = { if (!busy) onClose() },
            title = { Text(stringResource(if (template == null) R.string.templates_new else R.string.templates_edit)) },
            text = {
                if (draftReadFailed) Text(stringResource(R.string.templates_draft_read_failure), Modifier.politeStatus())
                else app.aistudio.mobile.designsystem.StudioProgress(Modifier.fillMaxWidth())
            },
            confirmButton = {
                if (draftReadFailed) TextButton(onClick = { draftReadFailed = false; draftReadRetry++ }) {
                    Text(stringResource(R.string.templates_draft_read_retry))
                }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text(stringResource(R.string.close_view)) } },
        )
        return
    }
    val initialDraft = ready.data
    var title by remember(templateId, accountId) { mutableStateOf(initialDraft.title) }
    var category by remember(templateId, accountId) { mutableStateOf(initialDraft.category) }
    var system by remember(templateId, accountId) { mutableStateOf(initialDraft.system) }
    var prompt by remember(templateId, accountId) { mutableStateOf(initialDraft.prompt) }
    // A fresh, untouched editor has no unsaved work to persist. Writing its
    // baseline can overwrite another editor's draft at the same revision.
    // Restored drafts retain the existing adoption/cleanup behavior for now.
    var draftEdited by remember(templateId, accountId) { mutableStateOf(false) }
    val store = draftStore
    val ownerAccount = accountId
    // Lease was captured before the asynchronous load, not when saving.
    // Held as state so Retry can refresh it: a failed sign-out attempt
    // bumps the gate generation (#355), permanently invalidating the
    // captured lease while the account remains active.
    val draftLeaseState = remember(draftStore, accountId, templateId, baselineRevision) {
        mutableStateOf(lease)
    }
    var draftLease by draftLeaseState
    var draftWriteError by remember(templateId, accountId) { mutableStateOf<DraftWriteResult?>(if (ready.conflict) DraftWriteResult.CONFLICT else null) }
    var draftWriteRetry by remember(templateId, accountId) { mutableIntStateOf(0) }
    // Tulis terdebounce saat mengetik (menutup process-death di tengah edit)…
    LaunchedEffect(templateId, ownerAccount, draftWriteRetry) {
        onDraftTrace("effect:$draftWriteRetry")
        if (store == null || ownerAccount == null) return@LaunchedEffect
        snapshotFlow { arrayOf(title, category, system, prompt) }.collectLatest { values ->
            onDraftTrace("collect:$draftEdited:$draftWriteRetry")
            if ((!draftEdited && !ready.restored && draftWriteRetry == 0) || discardDraftOnDispose.value) return@collectLatest
            val stamp = store.newWriteStamp()
            delay(250)
            onDraftTrace("delay-complete")
            if (discardDraftOnDispose.value) return@collectLatest
            val result = withContext(Dispatchers.IO) {
                store.save(
                    ownerAccount, templateId, baselineRevision,
                    TemplateDraftData(values[0], values[1], values[2], values[3]),
                    writeStamp = stamp, lease = draftLeaseState.value, writer = draftWriter,
                )
            }
            onDraftWriteObserved(result)
            if (result != DraftWriteResult.SUPERSEDED) {
                draftWriteError = result.takeUnless { it == DraftWriteResult.SAVED }
            }
        }
    }
    // …dan flush sinkron saat komposisi dibuang (rotasi/recreation/close),
    // sehingga edit terakhir termasuk yang belum sempat terdebounce aman.
    // Simpan berhasil menandai draf untuk dibuang sebelum editor ditutup;
    // khusus editor baru revisinya tetap 0 sehingga tidak aman mengandalkan
    // pemeriksaan revisi saat pemulihan.
    DisposableEffect(templateId, ownerAccount) {
        onDispose {
            if (store != null && ownerAccount != null && (draftEdited || ready.restored) && !discardDraftOnDispose.value) {
                runCatching {
                    store.save(
                        ownerAccount, templateId, baselineRevision,
                        TemplateDraftData(title, category, system, prompt),
                        writeStamp = store.newWriteStamp(), lease = draftLeaseState.value, writer = draftWriter,
                    )
                }
            }
        }
    }
    AlertDialog(onDismissRequest = { if (!busy) onClose() },
        title = { Text(stringResource(if (template == null) R.string.templates_new else R.string.templates_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { if (title != it) { title = it; draftEdited = true } }, enabled = !busy, label = { Text(stringResource(R.string.templates_name)) }, singleLine = true)
                OutlinedTextField(category, { if (category != it) { category = it; draftEdited = true } }, enabled = !busy, label = { Text(stringResource(R.string.templates_category)) }, singleLine = true)
                OutlinedTextField(system, { if (system != it) { system = it; draftEdited = true } }, enabled = !busy, label = { Text(stringResource(R.string.run_system_instruction)) }, maxLines = 4)
                OutlinedTextField(prompt, { if (prompt != it) { prompt = it; draftEdited = true } }, enabled = !busy, label = { Text(stringResource(R.string.composer_hint)) }, maxLines = 5)
                draftWriteError?.let { issue ->
                    val message = when (issue) {
                        DraftWriteResult.TOO_LARGE -> R.string.templates_draft_too_large
                        DraftWriteResult.CONFLICT -> R.string.templates_draft_revision_conflict
                        else -> R.string.templates_draft_write_failure
                    }
                    Text(stringResource(message), Modifier.politeStatus(), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = {
                        // Refresh after failed sign-out only. A successful
                        // sign-out permanently revokes this editor's lease,
                        // even if its composition has not yet been disposed.
                        if (store != null && ownerAccount != null) {
                            draftLease = store.refreshWriteLease(ownerAccount, draftLease) ?: draftLease
                        }
                        onDraftRetryObserved()
                        draftWriteRetry++
                    }) { Text(stringResource(R.string.templates_draft_retry)) }
                }
                if (missing) Text(stringResource(R.string.templates_missing), Modifier.politeStatus(), color = MaterialTheme.colorScheme.error)
                if (changed) Text(stringResource(R.string.templates_changed), Modifier.politeStatus(), color = MaterialTheme.colorScheme.error)
                if (busy || loading) app.aistudio.mobile.designsystem.StudioProgress(Modifier.fillMaxWidth())
                if (loadFailed) {
                    Text(stringResource(R.string.templates_load_failure), Modifier.politeStatus(), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = onRetry) { Text(stringResource(R.string.templates_retry_load)) }
                }
                if (failed) Text(stringResource(R.string.templates_failure), Modifier.politeStatus(), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(enabled = !busy && !loading && !loadFailed && !missing && !changed && title.isNotBlank() && prompt.isNotBlank(), onClick = {
            onSave(PromptTemplate(template?.id ?: UUID.randomUUID().toString(), title.trim(), category.trim(),
                system.takeUnless(String::isBlank), prompt, template?.settings ?: RunSettings(), template?.revision ?: 0L))
        }) { Text(stringResource(R.string.run_save)) } },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text(stringResource(R.string.close_view)) } },
    )
}

internal suspend fun applyPromptTemplate(chats: ChatRepository, model: String, template: PromptTemplate): String {
    val created = chats.createSession(model)
    try {
        coroutineContext.ensureActive()
        chats.updateSession(created.copy(title = template.title, systemInstruction = template.systemInstruction,
            settings = template.settings))
        coroutineContext.ensureActive()
        chats.saveDraft(created.id, template.userPrompt)
        coroutineContext.ensureActive()
    } catch (e: Exception) {
        // The newly created session is not exposed to the user until setup succeeds.
        // Clean it up even when navigation or account changes cancel this coroutine.
        withContext(NonCancellable) {
            try { withTimeout(5_000) { chats.deleteSession(created.id) } }
            catch (cleanup: Exception) { e.addSuppressed(cleanup) }
        }
        throw e
    }
    return created.id
}
