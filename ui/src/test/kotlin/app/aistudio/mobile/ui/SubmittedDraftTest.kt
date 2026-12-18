package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.ChatMessage
import app.aistudio.mobile.contract.Part
import org.junit.Assert.*
import org.junit.Test

class SubmittedDraftTest {
    private val file = PendingAttachment("attachment", "photo", Part.FileData("image/png", "file-uri"))
    private val sent = SubmittedDraft("hello", listOf(file), setOf("old"))
    private fun message(id: String, role: String, parts: List<Part>) =
        ChatMessage(id, "session", role, parts, null, emptyList(), 1)

    @Test fun requiresANewMatchingUserMessageAndAllFiles() {
        val parts = listOf(file.part, Part.Text("hello"))
        assertFalse(sent.matches(message("old", "user", parts)))
        assertFalse(sent.matches(message("new", "model", parts)))
        assertFalse(sent.matches(message("new", "user", listOf(Part.Text("hello")))))
        assertFalse(sent.matches(message("new", "user", listOf(file.part, Part.Text("different")))))
        assertTrue(sent.matches(message("new", "user", parts)))
    }
}
