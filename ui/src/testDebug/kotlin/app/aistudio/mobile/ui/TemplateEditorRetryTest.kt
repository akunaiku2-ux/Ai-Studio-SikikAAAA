package app.aistudio.mobile.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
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
class TemplateEditorRetryTest {
    @get:Rule val compose = createComposeRule()
    private val context = RuntimeEnvironment.getApplication()
    private fun text(id: Int) = context.getString(id)

    @Before fun clear() { File(context.filesDir, "template-drafts").deleteRecursively() }

    @Test fun retryPersistsCurrentTextAfterInjectedWriteFailure() {
        val failWrites = AtomicBoolean(true)
        val failures = AtomicInteger()
        val successes = AtomicInteger()
        val clicks = AtomicInteger()
        val results = java.util.concurrent.CopyOnWriteArrayList<DraftWriteResult>()
        val trace = java.util.concurrent.CopyOnWriteArrayList<String>()
        val store = TemplateDraftStore(context, writeFile = { file, bytes ->
            if (failWrites.get()) {
                failures.incrementAndGet()
                throw IOException("injected failure")
            }
            writeDraftAtomically(file, bytes)
            successes.incrementAndGet()
        })
        val discard = mutableStateOf(false)
        compose.setContent {
            TemplateEditor(template = null, busy = false, failed = false, loading = false,
                loadFailed = false, missing = false, changed = false, draftStore = store,
                accountId = "retry-injected", templateId = "x", baselineRevision = 0,
                discardDraftOnDispose = discard, onDraftRetryObserved = { clicks.incrementAndGet() },
                onDraftWriteObserved = { results.add(it) }, onDraftTrace = { trace.add(it) }, onRetry = {}, onClose = {}, onSave = {})
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.templates_name)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(text(R.string.templates_name)).performTextInput("Retry content")
        compose.waitUntil(60_000) {
            failures.get() > 0 && compose.onAllNodesWithText(text(R.string.templates_draft_write_failure))
                .fetchSemanticsNodes().isNotEmpty()
        }
        failWrites.set(false)
        // Dispatch semantics langsung: gesture performClick() bergantung
        // posisi node dan pernah terbukti tidak mengeksekusi onClick
        // tombol retry di area scroll Dialog harness ini (probe #365).
        compose.onNode(hasText(text(R.string.templates_draft_retry)) and hasClickAction())
            .performSemanticsAction(SemanticsActions.OnClick)
        try {
            compose.waitUntil(60_000) {
                successes.get() > 0 && compose.onAllNodesWithText(text(R.string.templates_draft_write_failure))
                    .fetchSemanticsNodes().isEmpty()
            }
        } catch (failure: Throwable) {
            val warnings = compose.onAllNodesWithText(text(R.string.templates_draft_write_failure)).fetchSemanticsNodes().size
            val retries = compose.onAllNodesWithText(text(R.string.templates_draft_retry)).fetchSemanticsNodes().size
            throw AssertionError("Retry stalled: failures=${failures.get()}, successes=${successes.get()}, warnings=$warnings, retries=$retries, clicks=${clicks.get()}, results=$results, trace=$trace", failure)
        }
        assertTrue(failures.get() > 0)
        assertEquals("Retry content", store.load("retry-injected", "x", 0)?.title)
    }
}
