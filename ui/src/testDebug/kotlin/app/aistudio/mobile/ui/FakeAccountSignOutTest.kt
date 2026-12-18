package app.aistudio.mobile.ui

import android.app.Activity
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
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
class FakeAccountSignOutTest {
    @Test fun signOutForgetsOnlyThatAccountsChatAndTemplateState() = runBlocking {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        val original = catalogBuiltinTemplates().first()
        val primaryChat = deps.chats.createSession("demo-chat")
        deps.chats.saveDraft(primaryChat.id, "Private primary draft")
        deps.templates.save(original.copy(title = "Primary override"))
        deps.templates.delete(original.id)
        deps.accounts.switchTo("secondary")
        val secondaryChat = deps.chats.createSession("demo-chat")
        deps.chats.saveDraft(secondaryChat.id, "Secondary draft")
        val secondaryTemplate = PromptTemplate("same-id", "Secondary template", "", null, "Draft", RunSettings())
        deps.templates.save(secondaryTemplate)
        deps.accounts.signOut("primary")
        assertEquals(listOf(secondaryChat), deps.chats.sessions().first())
        assertEquals("Secondary draft", deps.chats.loadDraft(secondaryChat.id))
        assertTrue(deps.templates.templates.first().contains(secondaryTemplate))
        deps.accounts.signOut("secondary")
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        deps.accounts.signIn(activity).getOrThrow()
        assertEquals("primary", deps.accounts.active.first()?.id)
        assertTrue(deps.chats.sessions().first().isEmpty())
        assertEquals("", deps.chats.loadDraft(primaryChat.id))
        assertEquals(catalogBuiltinTemplates(), deps.templates.templates.first())
    }
}
