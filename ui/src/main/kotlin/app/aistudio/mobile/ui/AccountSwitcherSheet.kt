package app.aistudio.mobile.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.aistudio.mobile.contract.Account
import app.aistudio.mobile.designsystem.AiModalSheet
import app.aistudio.mobile.designsystem.LocalSheetClose
import app.aistudio.mobile.designsystem.SegmentedGroup
import app.aistudio.mobile.designsystem.StudioProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

/** The sheet owns its switch operation; account changes dispose it and cancel its scope. */
@Composable
internal fun AccountSwitcherSheet(
    accounts: List<Account>,
    activeId: String,
    switchAccount: suspend (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    AiModalSheet(onDismiss = onDismiss, dismissible = !pending && !closing) {
        val close = LocalSheetClose.current
        Text(stringResource(R.string.switch_account), Modifier.padding(horizontal = 16.dp),
            style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.account_isolation), Modifier.padding(16.dp))
        if (failed) Text(stringResource(R.string.account_switch_failed),
            Modifier.padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error)
        if (pending) StudioProgress(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            item {
                SegmentedGroup(accounts.map { it.id }, activeId, { id ->
                    val account = accounts.first { it.id == id }
                    stringResource(if (id == activeId) R.string.account_picker_active else R.string.account_picker_item,
                        account.displayName, account.email)
                }, { id ->
                    if (id == activeId) {
                        closing = true
                        close()
                    } else {
                        pending = true
                        failed = false
                        scope.launch {
                            try {
                                switchAccount(id)
                                coroutineContext.ensureActive()
                                closing = true
                                close()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                coroutineContext.ensureActive()
                                failed = true
                            } finally {
                                pending = false
                            }
                        }
                    }
                }, enabled = !pending && !closing)
            }
        }
    }
}
