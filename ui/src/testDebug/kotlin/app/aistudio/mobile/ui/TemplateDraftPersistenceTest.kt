package app.aistudio.mobile.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.TemplateRepository
import app.aistudio.mobile.contract.TemplateSaveResult
import app.aistudio.mobile.contract.UiDependencies
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Issue #252: draf editor templat persisten di store per-(akun, templat),
 * terisolasi antar akun dan tidak dimuat saat revision baseline berubah.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TemplateDraftPersistenceTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private val template = PromptTemplate(
        id = "tpl-1", title = "Stored", category = "", systemInstruction = null,
        userPrompt = "Prompt", settings = RunSettings(), revision = 3,
    )

    @Before fun cleanDrafts() {
        File(RuntimeEnvironment.getApplication().filesDir, "template-drafts").deleteRecursively()
    }

    private fun depsWith(stored: MutableStateFlow<List<PromptTemplate>>): UiDependencies {
        val base = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        return object : UiDependencies by base {
            override val templates = object : TemplateRepository by base.templates {
                override val templates = stored
                override suspend fun saveIfUnchanged(expected: PromptTemplate): TemplateSaveResult =
                    TemplateSaveResult.Saved(expected.copy(revision = expected.revision + 1))
            }
        }
    }

    private fun openEditorAndWaitForTitle() {
        compose.onNodeWithText(text(R.string.templates_edit)).performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.templates_name)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun draftIsIsolatedPerAccountAndRestoredOnSwitchBack() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        val deps = object : UiDependencies by base {
            override val templates = object : TemplateRepository by base.templates {
                override val templates = MutableStateFlow(listOf(template))
            }
        }
        compose.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        openEditorAndWaitForTitle()
        val title = compose.onNodeWithText(text(R.string.templates_name))
        title.performTextClearance()
        title.performTextInput("Primary draft")
        // Tutup editor tanpa simpan: draf tetap hidup di store akun pertama.
        compose.onNodeWithText(text(R.string.close_view)).performClick()

        compose.runOnIdle { runBlocking { base.accounts.switchTo("secondary") } }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.templates_edit)).fetchSemanticsNodes().isNotEmpty()
        }
        openEditorAndWaitForTitle()
        // Akun kedua tidak melihat draf akun pertama.
        compose.onNodeWithText(text(R.string.templates_name)).assertTextContains("Stored")
        compose.onNodeWithText(text(R.string.close_view)).performClick()

        compose.runOnIdle { runBlocking { base.accounts.switchTo("primary") } }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.templates_edit)).fetchSemanticsNodes().isNotEmpty()
        }
        openEditorAndWaitForTitle()
        compose.onNodeWithText(text(R.string.templates_name)).assertTextContains("Primary draft")
    }

    @Test fun storageFailureIsVisibleAndRetryCanRecover() {
        val root = File(RuntimeEnvironment.getApplication().filesDir, "template-drafts")
        root.writeText("not a directory")
        val stored = MutableStateFlow(emptyList<PromptTemplate>())
        compose.setContent { PromptTemplatesScreen(depsWith(stored), onBack = {}, openChat = {}) }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.templates_new)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(text(R.string.templates_new)).performClick()
        compose.onNodeWithText(text(R.string.templates_name)).performTextInput("Draft")
        // Kegagalan penulisan terdeteksi lewat debounce + IO sungguhan; pada
        // run suite penuh batas 10 dtk wall-clock pernah terlampaui
        // (ComposeTimeoutException di run main e124c21, rerun hijau).
        // Assertion tidak berubah, hanya anggaran tunggunya (pola PR #324).
        compose.waitForIdle()
        compose.waitUntil(60_000) {
            compose.onAllNodesWithText(text(R.string.templates_draft_write_failure)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.runOnIdle { check(root.delete()) }
        // Klik retry via semantics action langsung: gesture performClick()
        // bergantung posisi node di layar dan pada harness ini pernah
        // meleset untuk tombol di area scroll Dialog (probe #365: onClick
        // tidak pernah terpanggil) sehingga teks kegagalan tidak pernah
        // hilang sampai timeout 60 dtk. Dispatch semantics deterministik.
        compose.onNode(hasText(text(R.string.templates_draft_retry)) and hasClickAction())
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.waitUntil(60_000) {
            compose.onAllNodesWithText(text(R.string.templates_draft_write_failure)).fetchSemanticsNodes().isEmpty()
        }
        // A disappeared warning alone is not evidence that retry wrote the
        // current draft. Verify the actual account/key/revision on disk (#364).
        val store = TemplateDraftStore(RuntimeEnvironment.getApplication())
        compose.waitUntil(60_000) { store.load("primary", "", 0)?.title == "Draft" }
        assertEquals("Draft", store.load("primary", "", 0)?.title)
    }

    @Test fun retryReacquiresLeaseAfterFailedSignOutInvalidation() {
        val store = TemplateDraftStore(RuntimeEnvironment.getApplication())
        val discard = mutableStateOf(false)
        val showEditor = mutableStateOf(true)
        compose.setContent {
            if (showEditor.value) {
                TemplateEditor(
                    template = template, busy = false, failed = false, loading = false,
                    loadFailed = false, missing = false, changed = false,
                    draftStore = store, accountId = "retry-lease-injected", templateId = "tpl-1",
                    baselineRevision = 3, discardDraftOnDispose = discard,
                    onRetry = {}, onClose = { showEditor.value = false }, onSave = {},
                )
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.templates_name)).fetchSemanticsNodes().isNotEmpty()
        }
        val title = compose.onNodeWithText(text(R.string.templates_name))
        title.performTextClearance()
        title.performTextInput("Draft sebelum gagal")
        compose.waitForIdle()
        // Percobaan sign-out yang gagal (#355): generasi gerbang naik
        // sehingga lease editor lama basi, tetapi akun tetap aktif dan
        // lease baru dapat diperoleh.
        compose.runOnIdle {
            store.beginSignOut("retry-lease-injected")
            check(store.finishSignOut("retry-lease-injected", signedOut = false))
        }
        assertEquals("gerbang harus terlepas setelah sign-out gagal", true, store.acquireWriteLease("retry-lease-injected") != null)
        title.performTextInput(" revisi")
        // Penulisan debounce berikut ditolak REVOKED dan kegagalan
        // ditampilkan beserta tombol retry.
        compose.waitUntil(60_000) {
            compose.onAllNodesWithText(text(R.string.templates_draft_write_failure)).fetchSemanticsNodes().isNotEmpty()
        }
        // Retry memperbarui lease editor ke generasi terkini. Klik via
        // semantics action langsung: gesture performClick() bergantung
        // posisi node di layar dan meleset untuk tombol di area scroll
        // Dialog pada harness ini (terbukti dari probe produksi: onClick
        // tidak pernah terpanggil). Penutupan editor kemudian memicu
        // flush dispose sinkron; flush hanya berhasil bila lease sudah
        // diperbarui oleh klik Retry — pada kode sebelum perbaikan lease
        // editor tetap basi, flush ditolak REVOKED, dan draf hilang.
        compose.onNode(hasText(text(R.string.templates_draft_retry)) and hasClickAction())
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText(text(R.string.close_view)).performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.templates_name)).fetchSemanticsNodes().isEmpty()
        }
        assertEquals("Draft sebelum gagal revisi", store.load("retry-lease-injected", "tpl-1", 3)?.title)
    }

    @Test fun retryCannotReviveEditorAfterSuccessfulSignOut() {
        val store = TemplateDraftStore(RuntimeEnvironment.getApplication())
        val discard = mutableStateOf(false)
        val show = mutableStateOf(true)
        compose.setContent {
            if (show.value) TemplateEditor(
                template = template, busy = false, failed = false, loading = false,
                loadFailed = false, missing = false, changed = false, draftStore = store,
                accountId = "successful-signout-retry", templateId = "tpl-1", baselineRevision = 3,
                discardDraftOnDispose = discard, onRetry = {}, onClose = { show.value = false }, onSave = {},
            )
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.templates_name)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.runOnIdle {
            store.beginSignOut("successful-signout-retry")
            check(store.finishSignOut("successful-signout-retry", signedOut = true))
        }
        // Simulate the old editor remaining composed while account UI catches up.
        compose.onNodeWithText(text(R.string.templates_name)).performTextInput(" stale")
        compose.waitUntil(60_000) {
            compose.onAllNodesWithText(text(R.string.templates_draft_write_failure)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasText(text(R.string.templates_draft_retry)) and hasClickAction())
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText(text(R.string.close_view)).performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.templates_name)).fetchSemanticsNodes().isEmpty()
        }
        assertEquals(null, store.load("successful-signout-retry", "tpl-1", 3))
    }

    @Test fun successfulNewTemplateDoesNotResurrectSavedDraftOnReopen() {
        val stored = MutableStateFlow(emptyList<PromptTemplate>())
        compose.setContent { PromptTemplatesScreen(depsWith(stored), onBack = {}, openChat = {}) }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.templates_new)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(text(R.string.templates_new)).performClick()
        compose.onNodeWithText(text(R.string.templates_name)).performTextInput("Saved new title")
        compose.onNodeWithText(text(R.string.composer_hint)).performTextInput("Saved new prompt")
        compose.onNodeWithText(text(R.string.run_save)).performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.templates_name)).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText(text(R.string.templates_new)).performClick()
        // Draft loading is asynchronous; reopening can show the loading dialog first.
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.templates_name)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(text(R.string.templates_name)).assertTextContains("", substring = false)
        compose.onNodeWithText(text(R.string.composer_hint)).assertTextContains("", substring = false)
    }

    @Test fun changedRevisionWarnsAndSavingNewVersionKeepsPreviousDraft() {
        val stored = MutableStateFlow(listOf(template))
        compose.setContent { PromptTemplatesScreen(depsWith(stored), onBack = {}, openChat = {}) }
        openEditorAndWaitForTitle()
        compose.onNodeWithText(text(R.string.templates_name)).performTextClearance()
        compose.onNodeWithText(text(R.string.templates_name)).performTextInput("Previous draft")
        compose.onNodeWithText(text(R.string.close_view)).performClick()
        compose.runOnIdle { stored.value = listOf(template.copy(title = "Current revision", revision = 4)) }
        openEditorAndWaitForTitle()
        compose.waitUntil(60_000) {
            compose.onAllNodesWithText(text(R.string.templates_draft_revision_conflict)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(text(R.string.run_save)).performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.templates_name)).fetchSemanticsNodes().isEmpty()
        }
        val store = TemplateDraftStore(RuntimeEnvironment.getApplication())
        assertEquals("Previous draft", store.load("primary", "tpl-1", 3)?.title)
    }

    @Test fun draftDiscardedWhenTemplateChangedWhileEditorClosed() {
        val stored = MutableStateFlow(listOf(template))
        compose.setContent { PromptTemplatesScreen(depsWith(stored), onBack = {}, openChat = {}) }
        openEditorAndWaitForTitle()
        val title = compose.onNodeWithText(text(R.string.templates_name))
        title.performTextClearance()
        title.performTextInput("Stale draft")
        compose.onNodeWithText(text(R.string.close_view)).performClick()

        // Templat berubah (revision naik) saat editor tertutup: draf basi
        // berbasis revision lama tidak boleh dimuat.
        compose.runOnIdle { stored.value = listOf(template.copy(title = "Changed elsewhere", revision = 4)) }
        openEditorAndWaitForTitle()
        compose.onNodeWithText(text(R.string.templates_name)).assertTextContains("Changed elsewhere")
    }
}
