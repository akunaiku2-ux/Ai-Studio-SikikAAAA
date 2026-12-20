package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.ChatMessage
/** Acknowledgment is scoped to the exact client submission, not message content. */
internal data class SubmittedDraft(
    val text: String,
    val files: List<PendingAttachment>,
    val sessionId: String,
    val submissionId: String,
    val editVersion: Long,
) {
    fun matches(message: ChatMessage): Boolean = message.role == "user" &&
        message.sessionId == sessionId && message.clientSubmissionId == submissionId
}
