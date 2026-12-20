package app.aistudio.mobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.TemplateRepository
import app.aistudio.mobile.contract.UiDependencies
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Issue #352 (UI): sign-out mencabut draf templat akun tersebut segera,
 * dan editor yang dibuang sesudahnya tidak menulis ulang drafnya.
 * Batas yang tersisa adalah verifikasi process-death perangkat nyata.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TemplateDraftSignOutTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)
    private val store = TemplateDraftStore(RuntimeEnvironment.getApplication())
    private val draft = TemplateDraftData("Judul", "Kat", "Sistem", "isi draf")

    @Before fun cleanDrafts() {
        File(RuntimeEnvironment.getApplication().filesDir, "template-drafts").deleteRecursively()
    }

    @Test fun editorDisposedAfterSignOutRevocationDoesNotResurrectDraft() {
        val template = PromptTemplate("tpl-1", "Stored", "", null, "Prompt", RunSettings(), revision = 3)
        val base = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        val deps = object : UiDependencies by base {
            override val templates = object : TemplateRepository by base.templates {
                override val templates = MutableStateFlow(listOf(template))
            }
        }
        compose.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.templates_edit)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(text(R.string.templates_edit)).performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.templates_name)).fetchSemanticsNodes().isNotEmpty()
        }
        val title = compose.onNodeWithText(text(R.string.templates_name))
        title.performTextClearance()
        title.performTextInput("Secret draft")
        // Sign-out terjadi selagi editor hidup: AccountSettings mencabut
        // epoch dan menghapus file draf akun tersebut (#352).
        compose.runOnIdle { store.deleteAccount("primary") }
        // Flush dispose editor lama tidak boleh menghidupkan draf itu lagi.
        compose.onNodeWithText(text(R.string.close_view)).performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.templates_name)).fetchSemanticsNodes().isEmpty()
        }
        assertNull(store.load("primary", "tpl-1", 3))
        // Dibuka ulang: nilai templat terkini, bukan draf yang dicabut.
        compose.onNodeWithText(text(R.string.templates_edit)).performClick()
        compose.onNodeWithText(text(R.string.templates_name)).assertTextContains("Stored")
    }

    @Test fun signOutFromSettingsDeletesDraftsImmediatelyAndRevokesStaleEditors() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        val account = runBlocking { requireNotNull(deps.accounts.active.first()) }
        assertEquals("primary", account.id)
        assertEquals(DraftWriteResult.SAVED, store.save("primary", "tpl-1", 3, draft))
        assertEquals(DraftWriteResult.SAVED, store.save("secondary", "tpl-1", 3, draft.copy(title = "Tetap")))
        val staleEpoch = store.accountEpoch("primary")

        compose.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) { AccountSettings(deps, account) }
        }
        compose.onNodeWithText(text(R.string.settings_sign_out)).performScrollTo().performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.settings_sign_out_confirm)).fetchSemanticsNodes().isNotEmpty()
        }
        val signOutNodes = compose.onAllNodesWithText(text(R.string.settings_sign_out))
        signOutNodes[signOutNodes.fetchSemanticsNodes().size - 1].performClick()

        compose.waitUntil(10_000) {
            runBlocking { deps.accounts.accounts.first().none { it.id == "primary" } }
        }
        compose.waitUntil(10_000) { store.load("primary", "tpl-1", 3) == null }
        // Akun lain tidak tersentuh, dan editor lama akun yang keluar
        // tetap tertolak menulis meski akunnya sign-in ulang nanti.
        assertEquals("Tetap", store.load("secondary", "tpl-1", 3)?.title)
        assertEquals(
            DraftWriteResult.REVOKED,
            store.save("primary", "tpl-1", 3, draft, expectedEpoch = staleEpoch),
        )
        assertNull(store.load("primary", "tpl-1", 3))
        assertTrue(runBlocking { deps.accounts.active.first()?.id == "secondary" })
    }
}
