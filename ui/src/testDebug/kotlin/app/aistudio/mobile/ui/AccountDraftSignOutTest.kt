package app.aistudio.mobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccountDraftSignOutTest {
    @get:Rule val compose = createComposeRule()
    private val context = RuntimeEnvironment.getApplication()
    private fun text(id: Int) = context.getString(id)

    @Before fun clear() { File(context.filesDir, "template-drafts").deleteRecursively() }

    @Test fun confirmingSignOutFromSettingsCleansThatAccountsDraft() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        val account = runBlocking { requireNotNull(deps.accounts.active.first()) }
        val store = TemplateDraftStore(context)
        val lease = requireNotNull(store.acquireWriteLease(account.id))
        val draft = TemplateDraftData("title", "", "", "private")
        store.save(account.id, "x", 1, draft, lease = lease)
        store.save("secondary", "x", 1, draft)
        compose.setContent { Column(Modifier.verticalScroll(rememberScrollState())) { AccountSettings(deps, account) } }
        compose.onNodeWithText(text(R.string.settings_sign_out)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.settings_sign_out_confirm)).assertExists()
        compose.onNodeWithText(text(R.string.settings_sign_out_draft_note)).assertExists()
        compose.onAllNodesWithText(text(R.string.settings_sign_out))[1].performClick()
        compose.waitUntil(10_000) { store.load(account.id, "x", 1) == null }
        assertEquals(DraftWriteResult.REVOKED, store.save(account.id, "x", 1, draft, lease = lease))
        assertNotNull(store.load("secondary", "x", 1))
    }
}
