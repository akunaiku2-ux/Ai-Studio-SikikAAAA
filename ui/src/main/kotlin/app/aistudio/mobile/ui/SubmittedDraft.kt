package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.ChatMessage
import app.aistudio.mobile.contract.Part

/** A send is acknowledged by a new matching user message, from events or durable history. */
internal data class SubmittedDraft(
    val text: String,
    val files: List<PendingAttachment>,
    val previousUserMessageIds: Set<String>,
) {
    fun matches(message: ChatMessage): Boolean {
        if (message.role != "user" || message.id in previousUserMessageIds) return false
        // Consume one part per attachment: checking membership alone would allow
        // one file to acknowledge two identical attachments. Reject extra parts
        // rather than clearing a draft for a different concurrently added message.
        val remaining = message.parts.toMutableList()
        for (file in files) if (!remaining.remove(file.part)) return false
        if (text.isNotEmpty()) return remaining == listOf(Part.Text(text))
        // Repositories may represent an attachment-only message with or without
        // an explicit empty text part.
        return remaining.isEmpty() || remaining == listOf(Part.Text(""))
    }
}
