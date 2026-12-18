package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.ChatRepository
import app.aistudio.mobile.contract.ChatSession
import app.aistudio.mobile.contract.RunSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ApplyPromptTemplateTest {
    @Test fun appliesSettingsAndCreatesDraftWithoutSendingAMessage() = runBlocking {
        val chats = FakeChatRepository(MutableStateFlow<String?>("first"), CatalogScenario.NORMAL)
        val template = PromptTemplate("t", "Ringkasan", "Tulis", "Ringkas dengan jelas", "Ringkas ini", RunSettings(topP = .4))
        val id = applyPromptTemplate(chats, "demo", template)
        val session = chats.sessions().first().single()
        assertEquals(id, session.id)
        assertEquals(template.title, session.title)
        assertEquals(template.systemInstruction, session.systemInstruction)
        assertEquals(template.settings, session.settings)
        assertEquals(template.userPrompt, chats.loadDraft(id))
        assertEquals(0, chats.messages(id).first().size)
    }

    @Test fun cancellationDuringSetupRemovesTheUnexposedSession() = runBlocking {
        val base = FakeChatRepository(MutableStateFlow<String?>("first"), CatalogScenario.NORMAL)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val chats = object : ChatRepository by base {
            override suspend fun updateSession(session: ChatSession) {
                entered.complete(Unit)
                release.await()
                base.updateSession(session)
            }
        }
        val template = PromptTemplate("t", "Title", "", null, "Draft", RunSettings())
        val job = launch { applyPromptTemplate(chats, "demo", template) }
        entered.await()
        assertEquals(1, base.sessions().first().size)
        job.cancelAndJoin()
        assertTrue(base.sessions().first().isEmpty())
    }

}
