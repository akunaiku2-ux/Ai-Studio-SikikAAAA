package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
}
