package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.ChatUiEvent
import app.aistudio.mobile.contract.CoreError
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FakeChatRepositoryTest {
    @Test fun draftsAndSessionsAreIsolatedAcrossAccounts() = runBlocking {
        val active = MutableStateFlow<String?>("first")
        val fake = FakeChatRepository(active, CatalogScenario.NORMAL)
        val session = fake.createSession("demo")
        fake.saveDraft(session.id, "private demo draft")
        active.value = "second"
        assertTrue(fake.sessions().first().isEmpty())
        assertEquals("", fake.loadDraft(session.id))
        active.value = "first"
        assertEquals(listOf(session), fake.sessions().first())
        assertEquals("private demo draft", fake.loadDraft(session.id))
    }

    @Test fun failureCommitsPartialMessageWithoutStreamingFlag() = runBlocking {
        val fake = FakeChatRepository(MutableStateFlow<String?>("first"), CatalogScenario.FAILURE)
        val session = fake.createSession("demo")
        val events = fake.send(session.id, "halo", emptyList()).toList()
        val failure = events.last() as ChatUiEvent.Failure
        assertTrue(failure.error is CoreError.Network)
        assertEquals(failure.partial, fake.messages(session.id).first().last())
        assertFalse(fake.messages(session.id).first().last().isStreaming)
    }
}
