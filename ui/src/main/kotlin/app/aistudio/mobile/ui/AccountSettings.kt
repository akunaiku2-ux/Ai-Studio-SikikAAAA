package app.aistudio.mobile.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.Account
import app.aistudio.mobile.contract.DriveScopeMode
import app.aistudio.mobile.contract.UiDependencies
import app.aistudio.mobile.designsystem.SegmentedGroup
import app.aistudio.mobile.designsystem.StudioProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

@Composable
internal fun AccountSettings(deps: UiDependencies, account: Account?) {
    val activity = LocalActivity.current
    val context = LocalContext.current.applicationContext
    val draftStore = remember(context) { TemplateDraftStore(context) }
    val coroutine = rememberCoroutineScope()
    var keyInput by remember(account?.id) { mutableStateOf("") } // Do not write secrets into saved instance state.
    var driveMode by rememberSaveable(account?.id) { mutableStateOf(DriveScopeMode.DRIVE_FILE_ONLY) }
    var pending by remember { mutableStateOf(false) }
    var message by remember(account?.id) { mutableStateOf<Int?>(null) }
    var error by remember(account?.id) { mutableStateOf(false) }
    var confirmSignOut by rememberSaveable(account?.id) { mutableStateOf(false) }
    var diagnostics by remember(account?.id) { mutableStateOf<List<Pair<String, String>>?>(null) }
    val syncStatus by deps.library.syncState.collectAsState("idle")

    fun act(success: Int?, action: suspend () -> Unit) {
        if (pending) return
        pending = true
        message = null
        error = false
        coroutine.launch {
            try { action(); message = success }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = true; message = settingsActionErrorMessage(e) }
            finally { pending = false }
        }
    }

    val setupStep = accountSetupStep(account)
    if (setupStep != AccountSetupStep.READY) {
        Text(stringResource(R.string.setup_heading), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.setup_progress, setupStep.ordinal + 1))
        Text(stringResource(when (setupStep) {
            AccountSetupStep.ACCOUNT -> R.string.settings_sign_in_note
            AccountSetupStep.KEY -> R.string.setup_key_note
            AccountSetupStep.DRIVE -> R.string.setup_drive_note
            AccountSetupStep.READY -> error("Setup is already complete")
        }))
    }
    Text(stringResource(R.string.settings_account), style = MaterialTheme.typography.titleLarge)
    if (account == null) {
        Button(enabled = activity != null && !pending, onClick = {
            if (activity != null) act(null) { deps.accounts.signIn(activity).getOrThrow() }
        }) { Text(stringResource(R.string.settings_sign_in)) }
    } else {
        Text(account.displayName, style = MaterialTheme.typography.titleMedium)
        Text(account.email)
        Text(stringResource(if (account.hasApiKey) R.string.settings_key_configured else R.string.settings_key_missing))
        OutlinedTextField(keyInput, { keyInput = it }, Modifier.fillMaxWidth(), enabled = !pending,
            label = { Text(stringResource(R.string.settings_key_label)) }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
        Button(enabled = keyInput.isNotBlank() && !pending, onClick = {
            val value = keyInput.trim()
            act(R.string.settings_key_saved) { deps.accounts.setApiKey(account.id, value).getOrThrow(); keyInput = "" }
        }) { Text(stringResource(R.string.settings_save_key)) }
        Text(stringResource(if (account.driveLinked) R.string.settings_drive_linked else R.string.settings_drive_unlinked),
            style = MaterialTheme.typography.titleMedium)
        SegmentedGroup(DriveScopeMode.entries, driveMode, {
            stringResource(if (it == DriveScopeMode.DRIVE_FILE_ONLY) R.string.settings_drive_file else R.string.settings_drive_full)
        }, { driveMode = it }, enabled = !pending)
        Text(stringResource(R.string.settings_drive_permission_note))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(enabled = activity != null && !pending, onClick = {
                if (activity != null) act(R.string.settings_drive_linked) { deps.accounts.linkDrive(activity, driveMode).getOrThrow() }
            }) { Text(stringResource(R.string.settings_link_drive)) }
            TextButton(enabled = account.driveLinked && !pending && syncStatus != "syncing", onClick = {
                act(null) { deps.library.sync() }
            }) { Text(stringResource(R.string.settings_sync)) }
        }
        if (syncStatus == "syncing") StudioProgress(Modifier.fillMaxWidth())
        if (syncStatus.startsWith("error:")) Text(stringResource(R.string.settings_sync_error), Modifier.politeStatus(), color = MaterialTheme.colorScheme.error)
        TextButton(enabled = !pending, onClick = { confirmSignOut = true }) { Text(stringResource(R.string.settings_sign_out)) }
        if (confirmSignOut) AlertDialog(onDismissRequest = { confirmSignOut = false },
            title = { Text(stringResource(R.string.settings_sign_out_confirm)) },
            text = { Text(stringResource(R.string.settings_sign_out_draft_note), Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { confirmSignOut = false; act(null) { signOutAndCleanTemplateDrafts(deps.accounts, draftStore, account.id, DraftCleanupNotice::report) } }) {
                Text(stringResource(R.string.settings_sign_out))
            } }, dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text(stringResource(R.string.close_view)) } })
    }
    HorizontalDivider()
    TextButton(enabled = !pending, onClick = {
        diagnostics = null
        act(null) { diagnostics = deps.diagnostics.runDiagnostics() }
    }) { Text(stringResource(R.string.settings_diagnostics)) }
    diagnostics?.let { checks ->
        if (checks.isEmpty()) Text(stringResource(R.string.settings_diagnostics_empty))
        else checks.forEach { (name, status) -> Text("$name: $status") }
    }
    if (pending) StudioProgress(Modifier.fillMaxWidth())
    message?.let { Text(stringResource(it), Modifier.politeStatus(), color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) }
    HorizontalDivider()
}

internal enum class AccountSetupStep { ACCOUNT, KEY, DRIVE, READY }

internal fun accountSetupStep(account: Account?): AccountSetupStep = when {
    account == null -> AccountSetupStep.ACCOUNT
    !account.hasApiKey -> AccountSetupStep.KEY
    !account.driveLinked -> AccountSetupStep.DRIVE
    else -> AccountSetupStep.READY
}

/** Map errors to safe actions without revealing credentials or provider error details. */
internal fun settingsActionErrorMessage(error: Throwable): Int = when (error) {
    is CoreError.Unauthorized, is CoreError.Forbidden -> R.string.settings_auth_error
    is CoreError.Network, is CoreError.Timeout -> R.string.chat_network_error
    is CoreError.RateLimited -> R.string.chat_quota_error
    else -> R.string.settings_action_error
}

/** Keep cleanup ordered with account removal even if the settings screen is disposed. */
internal suspend fun signOutAndCleanTemplateDrafts(
    accounts: app.aistudio.mobile.contract.AccountRepository,
    drafts: TemplateDraftStore,
    accountId: String,
    onCleanupFailure: () -> Unit = {},
) = withContext(NonCancellable) {
    withContext(Dispatchers.IO) { drafts.beginSignOut(accountId) }
    var signedOut = false
    try {
        accounts.signOut(accountId)
        signedOut = true
    } finally {
        try {
            val cleaned = withContext(Dispatchers.IO) { drafts.finishSignOut(accountId, signedOut) }
            if (signedOut && !cleaned) throw IllegalStateException("Template draft cleanup failed")
        } catch (error: Exception) {
            if (signedOut) onCleanupFailure()
            throw error
        }
    }
}
