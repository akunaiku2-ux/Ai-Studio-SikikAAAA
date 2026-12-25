package app.aistudio.mobile.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.aistudio.mobile.contract.*
import app.aistudio.mobile.designsystem.TabularText
import app.aistudio.mobile.designsystem.Sym
import app.aistudio.mobile.designsystem.TonalCircleIcon
import app.aistudio.mobile.designsystem.studioPressFeedback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PromptsScreen(deps: UiDependencies, appliedSession: String?, onAppliedSession: () -> Unit,
    navigate: (StudioDestination) -> Unit, openArtifacts: (String) -> Unit, openSettings: (String?) -> Unit) {
    val account = deps.accounts.active.collectAsState(null).value
    val accountId = account?.id
    // Never reuse remembered session/composer state across accounts.
    key(accountId) {
        if (account == null) {
            Column(Modifier.safeDrawingPadding().padding(24.dp)) {
                Text(stringResource(R.string.no_active_account))
                Button(onClick = { openSettings(null) }) { Text(stringResource(R.string.settings_sign_in)) }
            }
        } else AccountPrompts(deps, account, appliedSession, onAppliedSession, navigate, openArtifacts, openSettings)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccountPrompts(deps: UiDependencies, currentAccount: Account, appliedSession: String?, onAppliedSession: () -> Unit,
    navigate: (StudioDestination) -> Unit, openArtifacts: (String) -> Unit, openSettings: (String?) -> Unit) {
    val accountId = currentAccount.id
    val accounts by deps.accounts.accounts.collectAsState(emptyList())
    // The account list may emit after the active account; retain the identity in that interval.
    val activeAccount = accounts.firstOrNull { it.id == accountId } ?: currentAccount
    var switching by remember { mutableStateOf(false) }
    val models by deps.models.models.collectAsState(emptyList())
    var selectedModel by rememberSaveable { mutableStateOf<String?>(null) }
    var sessionId by rememberSaveable { mutableStateOf<String?>(null) }
    // Scoped to the selected chat, so a previous session cannot lock a newly selected one.
    var chatBusy by remember(sessionId) { mutableStateOf(false) }
    // A slow creation must not override a more recent explicit navigation choice.
    var selectionVersion by remember { mutableIntStateOf(0) }
    LaunchedEffect(appliedSession) {
        if (appliedSession != null) { selectionVersion++; sessionId = appliedSession; onAppliedSession() }
    }
    var search by rememberSaveable { mutableStateOf("") }
    var picker by rememberSaveable { mutableStateOf(false) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var changingModel by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    var sessions by remember { mutableStateOf(emptyList<ChatSession>()) }
    var allSessions by remember { mutableStateOf(emptyList<ChatSession>()) }
    var listFailed by remember { mutableStateOf(false) }
    var allFailed by remember { mutableStateOf(false) }
    var allLoading by remember { mutableStateOf(true) }
    var listJob by remember { mutableStateOf<Job?>(null) }
    var allJob by remember { mutableStateOf<Job?>(null) }
    fun loadList(query: String) {
        listJob?.cancel()
        listFailed = false
        listJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                deps.chats.sessions(query.trim().ifEmpty { null }).collect { value ->
                    coroutineContext.ensureActive()
                    sessions = value
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                coroutineContext.ensureActive()
                sessions = emptyList()
                listFailed = true
            }
        }
        listJob?.start()
    }
    fun loadAllSessions() {
        allJob?.cancel()
        allFailed = false
        allLoading = true
        allJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                deps.chats.sessions().collect { value ->
                    coroutineContext.ensureActive()
                    allSessions = value
                    allLoading = false
                }
                coroutineContext.ensureActive()
                allLoading = false
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                coroutineContext.ensureActive()
                allSessions = emptyList()
                allLoading = false
                allFailed = true
            }
        }
        allJob?.start()
    }
    LaunchedEffect(deps.chats, search) { loadList(search) }
    LaunchedEffect(deps.chats) { loadAllSessions() }
    val zone = java.time.ZoneId.systemDefault()
    val today = java.time.LocalDate.now(zone)
    val grouped = remember(sessions, today, zone) { groupHistory(sessions, today, zone) }
    val activeSession = allSessions.firstOrNull { it.id == sessionId }
    val model = models.firstOrNull { it.id == selectedModel && !it.isMedia } ?: models.firstOrNull { !it.isMedia }

    ModalNavigationDrawer(drawerState = drawer, drawerContent = {
        ModalDrawerSheet {
            LazyColumn(
                Modifier.fillMaxSize().testTag("drawer_list"),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                item(key = "account-header") {
                    DrawerAccountHeader(activeAccount) { scope.launch { drawer.close(); switching = true } }
                }
                item(key = "mode-chat") {
                    DrawerModeItem(stringResource(R.string.drawer_chat), Sym.Chat, selected = true, first = true,
                        onClick = { scope.launch { drawer.close() } })
                }
                item(key = "mode-live") {
                    DrawerModeItem(stringResource(R.string.live_title), Sym.Live, selected = false,
                        onClick = { scope.launch { drawer.close(); navigate(StudioDestination.LIVE) } })
                }
                item(key = "mode-media") {
                    DrawerModeItem(stringResource(R.string.media_title), Sym.Media, selected = false,
                        onClick = { scope.launch { drawer.close(); navigate(StudioDestination.MEDIA) } })
                }
                item(key = "mode-templates") {
                    DrawerModeItem(stringResource(R.string.templates_title), Sym.Templates, selected = false,
                        onClick = { scope.launch { drawer.close(); navigate(StudioDestination.TEMPLATES) } })
                }
                item(key = "mode-artifacts") {
                    val id = activeSession?.id
                    DrawerModeItem(stringResource(R.string.artifacts_title), Sym.Code, selected = false, enabled = id != null,
                        onClick = { if (id != null) scope.launch { drawer.close(); openArtifacts(id) } })
                }
                item(key = "mode-settings") {
                    DrawerModeItem(stringResource(R.string.settings_account), Sym.Tune, selected = false, last = true,
                        onClick = { scope.launch { drawer.close(); openSettings(activeSession?.id) } })
                }
                item(key = "history-search") {
                    OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth().padding(16.dp), singleLine = true,
                        label = { Text(stringResource(R.string.search_history)) })
                }
                for ((bucket, entries) in grouped) {
                    item(key = "history-heading-${bucket.name}") {
                        Text(stringResource(bucket.label), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.labelLarge)
                    }
                    items(entries, key = { "history-session-${it.id}" }) { session ->
                        NavigationDrawerItem(label = { Text(session.title) }, selected = session.id == sessionId,
                            onClick = { selectionVersion++; sessionId = session.id; scope.launch { drawer.close() } })
                    }
                }
            }
        }
    }) {
        Scaffold(topBar = {
            TopAppBar(
                title = {
                    TextButton(enabled = !changingModel && !chatBusy, onClick = { picker = true }) {
                        val label = if (activeSession != null) {
                            models.firstOrNull { it.id == activeSession.model }?.displayName ?: activeSession.model
                        } else model?.displayName ?: stringResource(R.string.pick_model)
                        Text(label, maxLines = 1)
                    }
                },
                navigationIcon = {
                    TonalCircleIcon(Sym.Menu, stringResource(R.string.history), onClick = { scope.launch { drawer.open() } })
                },
                actions = {
                    if (activeSession != null) TonalCircleIcon(Sym.Tune, stringResource(R.string.run_settings_short),
                        enabled = !changingModel && !chatBusy, onClick = { settingsOpen = true })
                    TonalCircleIcon(Sym.Add, stringResource(R.string.new_chat), enabled = model != null && !creating && !allLoading && !allFailed, onClick = {
                        val chosen = model ?: return@TonalCircleIcon
                        creating = true
                        val requestVersion = ++selectionVersion
                        scope.launch {
                            try {
                                error = null
                                val created = deps.chats.createSession(chosen.id)
                                if (selectionVersion == requestVersion) sessionId = created.id
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = e.chatError()
                            } finally {
                                creating = false
                            }
                        }
                    })
                },
            )
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
                error?.let { Text(stringResource(it), Modifier.politeStatus(), color = MaterialTheme.colorScheme.error) }
                if (listFailed || allFailed) {
                    Text(stringResource(R.string.chat_sessions_failure), Modifier.politeStatus(), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { loadList(search); loadAllSessions() }) { Text(stringResource(R.string.chat_retry_sessions)) }
                }
                val id = sessionId
                // Saved selection can outlive a deleted session or a signed-out account.
                // Do not restore its composer until the active account actually owns it.
                if (id == null || activeSession == null) {
                    if (allLoading) app.aistudio.mobile.designsystem.StudioProgress(Modifier.fillMaxWidth())
                    else if (!allFailed) Text(stringResource(if (model == null) R.string.chat_no_models else R.string.chat_start),
                        Modifier.padding(24.dp))
                } else key(id) {
                    ActiveChat(deps, id, activeSession?.tools, openLive = { navigate(StudioDestination.LIVE) },
                        modelChanging = changingModel, canOpenRunSettings = !changingModel && !chatBusy,
                        onBusyChanged = { chatBusy = it }, openRunSettings = { settingsOpen = true })
                }
            }
        }
    }
    if (settingsOpen && activeSession != null) {
        RunSettingsSheet(
        session = activeSession, models = models, saving = saving, failed = saveFailed,
        onDismiss = { settingsOpen = false; saveFailed = false },
        onSave = { updated, close ->
            saving = true
            saveFailed = false
            scope.launch {
                try {
                    deps.chats.updateSession(updated)
                    close()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    saveFailed = true
                } finally {
                    saving = false
                }
            }
        },
        )
    }
    if (picker) ModelPicker(models, onDismiss = { picker = false },
        title = if (activeSession == null) R.string.pick_model_new else R.string.pick_model_current,
        selectedId = activeSession?.model ?: model?.id,
        onSelectChatModel = { chosen ->
            val current = activeSession
            if (current == null) selectedModel = chosen
            else if (chosen != current.model) {
                changingModel = true
                scope.launch {
                    try {
                        deps.chats.updateSession(current.copy(model = chosen))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = e.chatError()
                    } finally {
                        changingModel = false
                    }
                }
            }
        })
    if (switching) AccountSwitcherSheet(
        accounts = accounts,
        activeId = accountId,
        switchAccount = { deps.accounts.switchTo(it) },
        onDismiss = { switching = false },
    )
}

@Composable
private fun ColumnScope.ActiveChat(
    deps: UiDependencies, sessionId: String, tools: ToolsConfig?, openLive: () -> Unit,
    modelChanging: Boolean, canOpenRunSettings: Boolean, onBusyChanged: (Boolean) -> Unit,
    openRunSettings: () -> Unit,
) {
    val chats = deps.chats
    val preferences by deps.preferences.ui.collectAsState(UiPreferences())
    val scope = rememberCoroutineScope()
    val sendInteraction = remember { MutableInteractionSource() }
    val stopInteraction = remember { MutableInteractionSource() }
    var draft by rememberSaveable { mutableStateOf<String?>(null) }
    // Value equality alone cannot distinguish a new edit that happens to return
    // to the submitted text while its acknowledgment is delayed.
    var draftEditVersion by rememberSaveable { mutableStateOf(java.util.UUID.randomUUID().toString()) }
    // Only a draft actually restored with the pending token can be compared to
    // history; a later provider load might be stale or belong to another edit.
    val draftRestoredAtStart = remember { draft != null }
    var draftLoadError by remember { mutableStateOf<Int?>(null) }
    var draftLoading by remember { mutableStateOf(false) }
    var timeline by remember { mutableStateOf(ChatTimeline()) }
    var thinking by remember { mutableStateOf<Map<String, ThinkingObservation>>(emptyMap()) }
    var observedNow by remember { mutableLongStateOf(0L) }
    fun observe(message: ChatMessage) {
        val now = android.os.SystemClock.elapsedRealtime()
        thinking = observeThinking(thinking, message, now)
        observedNow = now
    }
    LaunchedEffect(thinking.values.any { it.endedAt == null }) {
        while (thinking.values.any { it.endedAt == null }) {
            // The label displays whole seconds; avoid extra recompositions between changes.
            delay(1_000)
            observedNow = android.os.SystemClock.elapsedRealtime()
        }
    }
    var historyReady by remember { mutableStateOf(false) }
    var historyFailed by remember { mutableStateOf(false) }
    var historyJob by remember { mutableStateOf<Job?>(null) }
    var operation by remember { mutableStateOf<Job?>(null) }
    var stopping by remember { mutableStateOf(false) }
    var fault by remember { mutableStateOf<Int?>(null) }
    var tokens by remember { mutableStateOf<Int?>(null) }
    var attachments by remember { mutableStateOf(emptyList<PendingAttachment>()) }
    var uploading by remember { mutableStateOf(false) }
    var awaitingSend by rememberSaveable(sessionId, stateSaver = SubmittedDraftSaver) { mutableStateOf<SubmittedDraft?>(null) }
    LaunchedEffect(operation, stopping) { onBusyChanged(operation != null || stopping) }
    DisposableEffect(sessionId) { onDispose { onBusyChanged(false) } }
    fun acknowledge(message: ChatMessage) {
        val submitted = awaitingSend ?: return
        if (submitted.matches(message)) {
            val sameText = submitted.text?.let { it == draft } ?: run {
                val userText = message.parts.filterIsInstance<Part.Text>().filterNot { it.isThought }
                draftRestoredAtStart && userText.size == 1 && userText.single().text == draft
            }
            if (draftEditVersion == submitted.editVersion && sameText) draft = ""
            val sentIds = submitted.files.map { it.id }.toSet()
            attachments = attachments.filterNot { it.id in sentIds }
            awaitingSend = null
        }
    }
    val listState = rememberLazyListState()
    val visible = timeline.visible
    var followLatest by rememberSaveable(sessionId) { mutableStateOf(true) }
    val dragging by listState.interactionSource.collectIsDraggedAsState()

    fun loadHistory() {
        historyJob?.cancel()
        historyReady = false
        historyFailed = false
        historyJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                chats.messages(sessionId).collect { messages ->
                    coroutineContext.ensureActive()
                    messages.forEach { message -> acknowledge(message); observe(message) }
                    timeline = timeline.reconcile(messages)
                    val visibleIds = timeline.visible.mapTo(mutableSetOf()) { it.id }
                    thinking = thinking.filterKeys { it in visibleIds }
                    historyReady = true
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                coroutineContext.ensureActive()
                historyReady = false
                historyFailed = true
            }
        }
        historyJob?.start()
    }
    LaunchedEffect(chats, sessionId) { loadHistory() }
    suspend fun loadDraftSafely() {
        if (draft != null || draftLoading) return
        draftLoading = true
        draftLoadError = null
        try {
            val loaded = chats.loadDraft(sessionId)
            coroutineContext.ensureActive()
            draft = loaded
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            coroutineContext.ensureActive()
            // Never replace an unreadable saved draft with an empty one.
            draftLoadError = e.chatError()
        } finally {
            draftLoading = false
        }
    }
    LaunchedEffect(chats, sessionId) {
        loadDraftSafely()
        // Serialize writes; cancelling an in-flight write can otherwise leave an older draft persisted.
        snapshotFlow { draft }.collect { value ->
            if (value != null) try {
                coroutineContext.ensureActive()
                chats.saveDraft(sessionId, value)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fault = e.chatError()
            }
        }
    }
    LaunchedEffect(chats, sessionId, draft) {
        tokens = null
        val text = draft.orEmpty()
        if (text.isNotBlank()) {
            delay(400)
            try {
                val count = chats.countTokens(sessionId, text).totalTokens
                coroutineContext.ensureActive()
                tokens = count
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // An unavailable token estimate does not block sending.
            }
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow { dragging to listState.canScrollForward }.collect { (isDragging, canScrollForward) ->
            if (isDragging) followLatest = !canScrollForward
        }
    }
    LaunchedEffect(visible, followLatest, dragging) {
        if (followLatest && !dragging && visible.isNotEmpty()) {
            listState.scrollToItem(visible.lastIndex)
            val lastSize = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.size ?: 0
            listState.scrollBy(lastSize.toFloat())
        }
    }

    fun run(sentDraft: String? = null, sentFiles: List<PendingAttachment> = emptyList(), submissionId: String? = null, events: () -> Flow<ChatUiEvent>) {
        if (operation != null || stopping || modelChanging || !historyReady) return
        fault = null
        timeline = timeline.copy(error = null)
        if (sentDraft != null) {
            awaitingSend = SubmittedDraft(sentDraft, sentFiles, sessionId, requireNotNull(submissionId), draftEditVersion)
        }
        operation = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                events().collect { event ->
                    // Ignore events emitted by a non-cooperative source after Stop or disposal.
                    coroutineContext.ensureActive()
                    timeline = timeline.apply(event)
                    when (event) {
                        is ChatUiEvent.Message -> { acknowledge(event.message); observe(event.message) }
                        is ChatUiEvent.Failure -> event.partial?.let { observe(it.copy(isStreaming = false)) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fault = e.chatError()
            } finally {
                val now = android.os.SystemClock.elapsedRealtime()
                thinking = thinking.mapValues { (_, value) -> if (value.endedAt == null) value.copy(endedAt = now) else value }
                observedNow = now
                timeline = timeline.finish()
                operation = null
            }
        }
        operation?.start()
    }

    LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("chat_timeline")
        .timelineUserScroll(listState) { followLatest = it }
        .timelineKeyboardNavigation(listState, stringResource(R.string.chat_timeline_accessibility)) { followLatest = it }, state = listState,
        contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items(visible, key = { it.id }) { message ->
            ChatMessageContent(message, deps.markdown, preferences.wrapCode,
                thinking[message.id]?.elapsed(observedNow))
            if (!message.isStreaming) MessageActions(message, operation == null && !stopping && !modelChanging && historyReady,
                onRegenerate = { run { chats.regenerate(sessionId, message.id) } },
                onEdit = { newText -> run { kotlinx.coroutines.flow.flow {
                    emitAll(chats.editAndRerun(sessionId, message.id, newText))
                } } },
            )
        }
    }
    if (!followLatest && visible.isNotEmpty()) {
        TextButton(onClick = { followLatest = true }, modifier = Modifier.align(Alignment.End)) {
            Text(stringResource(R.string.chat_jump_latest))
        }
    }
    if (historyFailed) {
        Text(stringResource(R.string.chat_history_failure), Modifier.padding(horizontal = 16.dp).politeStatus(),
            color = MaterialTheme.colorScheme.error)
        TextButton(onClick = { loadHistory() }) { Text(stringResource(R.string.chat_retry_history)) }
    }
    draftLoadError?.let { message ->
        Text(stringResource(message), Modifier.padding(horizontal = 16.dp).politeStatus(), color = MaterialTheme.colorScheme.error)
        TextButton(enabled = !draftLoading, onClick = { scope.launch { loadDraftSafely() } }) {
            Text(stringResource(R.string.chat_retry_draft))
        }
    }
    val errorCode = fault ?: timeline.error?.chatError()
    errorCode?.let { Text(stringResource(it), Modifier.padding(horizontal = 16.dp).politeStatus(), color = MaterialTheme.colorScheme.error) }
    tokens?.let { TabularText(stringResource(R.string.token_count, it), Modifier.padding(horizontal = 16.dp)) }
    val activeTools = tools?.let(::activeToolLabels).orEmpty()
    if (activeTools.isNotEmpty()) androidx.compose.foundation.lazy.LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(activeTools, key = { it }) { label ->
            AssistChip(onClick = openRunSettings, enabled = canOpenRunSettings, label = { Text(stringResource(label)) })
        }
    }
    if (attachments.isNotEmpty()) androidx.compose.foundation.lazy.LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(attachments, key = { it.id }) { item ->
            InputChip(selected = false, enabled = operation == null, label = { Text(item.name) },
                onClick = { attachments = attachments.filterNot { it.id == item.id } },
                trailingIcon = { Text(stringResource(R.string.attachment_remove)) })
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        AttachmentPicker(chats, enabled = draft != null && operation == null && !stopping,
            onUploaded = { attachments = attachments + it }, onBusy = { uploading = it })
        TextButton(enabled = operation == null && !uploading && !stopping, onClick = openLive) {
            Text(stringResource(R.string.live_title))
        }
    }
    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(draft.orEmpty(), { next ->
            if (next != draft) { draftEditVersion = java.util.UUID.randomUUID().toString(); draft = next }
        }, Modifier.weight(1f), enabled = draft != null,
            maxLines = 5, label = { Text(stringResource(R.string.composer_hint)) })
        if (operation != null || stopping) {
            Button(enabled = !stopping, interactionSource = stopInteraction, onClick = {
                val running = operation ?: return@Button
                stopping = true
                scope.launch {
                    try {
                        // Signal both the collector and repository before waiting for cleanup.
                        // A non-cooperative collector must not prevent the provider stop request.
                        running.cancel()
                        try { chats.stop(sessionId) } finally { running.join() }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        fault = e.chatError()
                    } finally {
                        stopping = false
                    }
                }
            }) { Text(stringResource(R.string.stop_chat), Modifier.studioPressFeedback(stopInteraction)) }
        } else {
            Button(enabled = draft != null && historyReady && !uploading && !modelChanging && (!draft.isNullOrBlank() || attachments.isNotEmpty()),
                interactionSource = sendInteraction, onClick = {
                val text = draft.orEmpty()
                val files = attachments
                val submissionId = java.util.UUID.randomUUID().toString()
                run(text, files, submissionId) { chats.send(sessionId, text, files.map { it.part }, submissionId) }
            }) { Text(stringResource(R.string.send_chat), Modifier.studioPressFeedback(sendInteraction)) }
        }
    }
}

private fun Throwable.chatError(): Int = when (this) {
    is CoreError.Unauthorized, is CoreError.Forbidden -> R.string.chat_auth_error
    is CoreError.Network, is CoreError.Timeout -> R.string.chat_network_error
    is CoreError.RateLimited -> R.string.chat_quota_error
    is CoreError.Cancelled -> R.string.chat_cancelled
    else -> R.string.chat_error
}

internal fun activeToolLabels(tools: ToolsConfig): List<Int> = buildList {
    if (tools.googleSearch) add(R.string.run_search)
    if (tools.googleMaps) add(R.string.run_maps)
    if (tools.urlContext) add(R.string.run_url)
    if (tools.codeExecution) add(R.string.run_code)
    if (!tools.functionDeclarationsJson.isNullOrBlank()) add(R.string.run_functions)
}
