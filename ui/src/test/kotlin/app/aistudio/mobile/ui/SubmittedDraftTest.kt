package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.ChatMessage
import app.aistudio.mobile.contract.Part
import org.junit.Assert.*
import org.junit.Test

class SubmittedDraftTest {
    private val file = PendingAttachment("attachment", "photo", Part.FileData("image/png", "file-uri"))
    private val sent = SubmittedDraft("hello", listOf(file), "session", "token-new", 0L)
    private fun message(token: String?, session: String = "session", role: String = "user") =
        ChatMessage("id", session, role, listOf(file.part, Part.Text("hello")), null, emptyList(), 1, clientSubmissionId = token)

    @Test fun onlyExactSubmissionInTheSameSessionAcknowledges() {
        assertFalse(sent.matches(message(null)))
        assertFalse(sent.matches(message("token-old")))
        assertFalse(sent.matches(message("token-new", session = "other")))
        assertFalse(sent.matches(message("token-new", role = "model")))
        assertTrue(sent.matches(message("token-new")))
    }
}
