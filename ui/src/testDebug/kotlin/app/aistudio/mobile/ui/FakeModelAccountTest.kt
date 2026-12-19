package app.aistudio.mobile.ui

import android.app.Activity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FakeModelAccountTest {
    @Test fun modelsFollowSignOutAndReturnAfterSignIn() = runBlocking {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        val initial = deps.models.models.first()
        assertTrue(initial.any { it.id == "demo-chat" })
        deps.accounts.switchTo("secondary")
        assertEquals(initial, deps.models.models.first())
        deps.accounts.signOut("primary")
        assertEquals(initial, deps.models.models.first())
        deps.accounts.signOut("secondary")
        assertTrue(deps.models.models.first().isEmpty())
        deps.models.refresh()
        assertTrue(deps.models.models.first().isEmpty())
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        deps.accounts.signIn(activity).getOrThrow()
        assertEquals(initial, deps.models.models.first())
    }

    @Test fun emptyCatalogRefreshDoesNotInventAnAccountOrModels() = runBlocking {
        val deps = FakeUiDependencies(CatalogScenario.EMPTY)
        assertTrue(deps.models.models.first().isEmpty())
        deps.models.refresh()
        assertTrue(deps.models.models.first().isEmpty())
        assertEquals(null, deps.accounts.active.first())
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        deps.accounts.signIn(activity).getOrThrow()
        assertTrue(deps.models.models.first().isNotEmpty())
    }
}
