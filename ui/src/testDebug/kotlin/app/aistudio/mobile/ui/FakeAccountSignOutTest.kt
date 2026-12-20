package app.aistudio.mobile.ui

import android.app.Activity
import app.aistudio.mobile.contract.ChatUiEvent
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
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
        assertTrue(deps.templates.templates.first().contains(secondaryTemplate.copy(revision = 1)))
        deps.accounts.signOut("secondary")
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        deps.accounts.signIn(activity).getOrThrow()
        assertEquals("primary", deps.accounts.active.first()?.id)
        assertTrue(deps.chats.sessions().first().isEmpty())
        assertEquals("", deps.chats.loadDraft(primaryChat.id))
        assertEquals(catalogBuiltinTemplates(), deps.templates.templates.first())
    }
    @Test fun signOutStopsOldDemoStreamEvenAfterSameAccountSignsInAgain() = runBlocking {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        val session = deps.chats.createSession("demo-chat")
        val partialSeen = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val events = mutableListOf<ChatUiEvent>()
        val stream = launch {
            deps.chats.send(session.id, "private", emptyList()).collect { event ->
                events += event
                if (event is ChatUiEvent.Message && event.message.isStreaming) {
                    partialSeen.complete(Unit)
                    resume.await()
                }
            }
        }
        withTimeout(5_000) { partialSeen.await() }
        deps.accounts.signOut("primary")
        deps.accounts.signOut("secondary")
        deps.accounts.signIn(Robolectric.buildActivity(Activity::class.java).setup().get()).getOrThrow()
        val countAtSignOut = events.size
        resume.complete(Unit)
        withTimeout(5_000) { stream.join() }
        assertTrue(stream.isCancelled)
        assertEquals(countAtSignOut, events.size)
        assertTrue(deps.chats.sessions().first().isEmpty())
        assertTrue(deps.chats.messages(session.id).first().isEmpty())
    }

    @Test fun switchingAccountsDoesNotEraseOrInvalidateAnExistingDemoStream() = runBlocking {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        val session = deps.chats.createSession("demo-chat")
        val partialSeen = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val events = mutableListOf<ChatUiEvent>()
        val stream = launch {
            deps.chats.send(session.id, "hello", emptyList()).collect { event ->
                events += event
                if (event is ChatUiEvent.Message && event.message.isStreaming && !partialSeen.isCompleted) {
                    partialSeen.complete(Unit)
                    resume.await()
                }
            }
        }
        withTimeout(5_000) { partialSeen.await() }
        deps.accounts.switchTo("secondary")
        assertTrue(deps.chats.sessions().first().isEmpty())
        deps.accounts.switchTo("primary")
        resume.complete(Unit)
        withTimeout(5_000) { stream.join() }
        assertTrue(!stream.isCancelled)
        assertTrue(events.any { it is ChatUiEvent.Message && !it.message.isStreaming && it.message.role == "model" })
        assertEquals(2, deps.chats.messages(session.id).first().size)
    }

}
