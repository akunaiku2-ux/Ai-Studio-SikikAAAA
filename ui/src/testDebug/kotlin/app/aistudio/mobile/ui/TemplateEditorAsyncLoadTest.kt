package app.aistudio.mobile.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TemplateEditorAsyncLoadTest {
    @get:Rule val compose = createComposeRule()
    private val context = RuntimeEnvironment.getApplication()
    private fun text(id: Int) = context.getString(id)

    @Before fun clear() { File(context.filesDir, "template-drafts").deleteRecursively() }

    @Test fun editorWaitsForBackgroundLoadBeforeAllowingEdits() {
        val saved = TemplateDraftData("Saved title", "", "", "Saved prompt")
        val store = TemplateDraftStore(context)
        store.save("async-account", "x", 2, saved)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val blocking = TemplateDraftStore(context, beforeLoad = {
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS))
        })
        val discard = mutableStateOf(false)
        try {
            compose.setContent {
                TemplateEditor(template = null, busy = false, failed = false, loading = false, loadFailed = false,
                    missing = false, changed = false, draftStore = blocking, accountId = "async-account",
                    templateId = "x", baselineRevision = 2, discardDraftOnDispose = discard,
                    onRetry = {}, onClose = {}, onSave = {})
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            compose.onNodeWithText(text(R.string.templates_name)).assertDoesNotExist()
            // A blocked disk read must not block the Compose/UI thread.
            compose.runOnIdle { release.countDown() }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText(text(R.string.templates_name)).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText(text(R.string.templates_name)).assertTextContains("Saved title")
        } finally {
            release.countDown()
        }
    }

    @Test fun closingWhileLoadingDoesNotReplacePersistedDraft() {
        val saved = TemplateDraftData("Keep me", "", "", "Prompt")
        val store = TemplateDraftStore(context)
        store.save("async-account", "y", 2, saved)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val blocking = TemplateDraftStore(context, beforeLoad = {
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS))
        })
        val visible = mutableStateOf(true)
        val discard = mutableStateOf(false)
        try {
            compose.setContent {
                if (visible.value) TemplateEditor(template = null, busy = false, failed = false, loading = false,
                    loadFailed = false, missing = false, changed = false, draftStore = blocking,
                    accountId = "async-account", templateId = "y", baselineRevision = 2,
                    discardDraftOnDispose = discard, onRetry = {},
                    onClose = { visible.value = false }, onSave = {})
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            compose.onNodeWithText(text(R.string.close_view)).performClick()
            release.countDown()
            compose.onNodeWithText(text(R.string.templates_name)).assertDoesNotExist()
            assertEquals(saved, store.load("async-account", "y", 2))
        } finally {
            release.countDown()
        }
    }
    @Test fun untouchedFreshEditorDoesNotOverwriteAnotherEditorsDraftOnClose() {
        val store = TemplateDraftStore(context)
        val visible = mutableStateOf(true)
        val discard = mutableStateOf(false)
        val other = TemplateDraftData("Other editor", "", "", "unsaved")
        compose.setContent {
            if (visible.value) TemplateEditor(template = null, busy = false, failed = false, loading = false,
                loadFailed = false, missing = false, changed = false, draftStore = store,
                accountId = "fresh-reader", templateId = "x", baselineRevision = 1,
                discardDraftOnDispose = discard, draftWriter = TemplateDraftWriter(), onRetry = {},
                onClose = { visible.value = false }, onSave = {})
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.templates_name)).fetchSemanticsNodes().isNotEmpty()
        }
        // Advance the debounce after the initial load: no baseline write is warranted.
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        assertEquals(null, store.load("fresh-reader", "x", 1))
        assertEquals(DraftWriteResult.SAVED, store.save("fresh-reader", "x", 1, other, writer = TemplateDraftWriter()))
        compose.onNodeWithText(text(R.string.close_view)).performClick()
        compose.waitForIdle()
        assertEquals(other, store.load("fresh-reader", "x", 1))
    }

    @Test fun signOutBeforeDelayedLoadCannotGiveOldEditorANewLease() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val store = TemplateDraftStore(context, beforeLoad = {
            entered.countDown()
            check(release.await(10, TimeUnit.SECONDS))
        })
        val cleanup = TemplateDraftStore(context)
        val visible = mutableStateOf(true)
        val discard = mutableStateOf(false)
        try {
            compose.setContent {
                if (visible.value) TemplateEditor(template = null, busy = false, failed = false, loading = false,
                    loadFailed = false, missing = false, changed = false, draftStore = store,
                    accountId = "delayed-signout", templateId = "x", baselineRevision = 0,
                    discardDraftOnDispose = discard, onRetry = {},
                    onClose = { visible.value = false }, onSave = {})
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            cleanup.beginSignOut("delayed-signout")
            assertTrue(cleanup.finishSignOut("delayed-signout", signedOut = true))
            release.countDown()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText(text(R.string.templates_name)).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText(text(R.string.templates_name)).performTextInput("old session")
            compose.onNodeWithText(text(R.string.close_view)).performClick()
            compose.waitForIdle()
            assertEquals(null, cleanup.load("delayed-signout", "x", 0))
        } finally {
            release.countDown()
        }
    }

    @Test fun failedDraftReadBlocksEditingAndCanRetryWithoutOverwritingSavedDraft() {
        val saved = TemplateDraftData("Saved before failure", "", "", "Prompt")
        val account = "read-failure"
        val realStore = TemplateDraftStore(context)
        assertEquals(DraftWriteResult.SAVED, realStore.save(account, "x", 1, saved))
        val fail = AtomicBoolean(true)
        val store = TemplateDraftStore(context, beforeLoad = {
            if (fail.get()) throw IOException("injected read failure")
        })
        val discard = mutableStateOf(false)
        compose.setContent {
            TemplateEditor(template = null, busy = false, failed = false, loading = false, loadFailed = false,
                missing = false, changed = false, draftStore = store, accountId = account,
                templateId = "x", baselineRevision = 1, discardDraftOnDispose = discard,
                onRetry = {}, onClose = {}, onSave = {})
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.templates_draft_read_failure)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(text(R.string.templates_name)).assertDoesNotExist()
        assertEquals(saved, realStore.load(account, "x", 1))
        fail.set(false)
        compose.onNodeWithText(text(R.string.templates_draft_read_retry)).performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.templates_name)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(text(R.string.templates_name)).assertTextContains(saved.title)
    }

    @Test fun orphanWriteShowsReadErrorWithoutEnablingOrOverwritingEditor() {
        val account = "orphan-read-ui"
        val store = TemplateDraftStore(context)
        val saved = TemplateDraftData("Saved", "", "", "Prompt")
        assertEquals(DraftWriteResult.SAVED, store.save(account, "orphan", 2, saved))
        val file = File(context.filesDir, "template-drafts").walkTopDown()
            .first { it.isFile && it.name.endsWith(".draft") }
        check(file.delete())
        val partial = File(file.path + ".new")
        partial.writeText("incomplete data")
        val visible = mutableStateOf(true)
        val discard = mutableStateOf(false)
        compose.setContent {
            if (visible.value) TemplateEditor(template = null, busy = false, failed = false, loading = false,
                loadFailed = false, missing = false, changed = false, draftStore = store,
                accountId = account, templateId = "orphan", baselineRevision = 2,
                discardDraftOnDispose = discard, onRetry = {}, onClose = { visible.value = false }, onSave = {})
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.templates_draft_read_failure)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(text(R.string.templates_name)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.close_view)).performClick()
        compose.waitForIdle()
        assertEquals("incomplete data", partial.readText())
    }

}
