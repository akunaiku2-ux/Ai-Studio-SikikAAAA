package app.aistudio.mobile.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import app.aistudio.mobile.contract.Account
import app.aistudio.mobile.contract.AccountRepository
import app.aistudio.mobile.contract.UiDependencies
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TemplateDraftSnapshotSafetyTest {
    @get:Rule val compose = createComposeRule()
    private val context = RuntimeEnvironment.getApplication()

    @Before fun clear() { File(context.filesDir, "template-drafts").deleteRecursively() }

    @Test fun openingTemplatesDoesNotDeleteDraftsUsingAStaleAccountSnapshot() {
        val store = TemplateDraftStore(context)
        val primary = TemplateDraftData("primary", "", "", "saved")
        val another = TemplateDraftData("other", "", "", "saved")
        assertEquals(DraftWriteResult.SAVED, store.save("primary", "x", 1, primary))
        assertEquals(DraftWriteResult.SAVED, store.save("late-account", "x", 1, another))
        val subscriptions = AtomicInteger()
        val base = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        val deps = object : UiDependencies by base {
            override val accounts = object : AccountRepository by base.accounts {
                override val accounts: Flow<List<Account>> = flow {
                    subscriptions.incrementAndGet()
                    // An incomplete or stale list must not authorize deletion.
                    emit(emptyList())
                }
            }
        }
        compose.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(context.getString(R.string.templates_new)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        assertEquals(0, subscriptions.get())
        assertEquals(primary, store.load("primary", "x", 1))
        assertEquals(another, store.load("late-account", "x", 1))
    }
}
