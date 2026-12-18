package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.ChatMessage
import app.aistudio.mobile.contract.Part

/** A send is acknowledged by a new matching user message, from events or durable history. */
internal data class SubmittedDraft(
    val text: String,
    val files: List<PendingAttachment>,
    val previousUserMessageIds: Set<String>,
) {
    fun matches(message: ChatMessage): Boolean = message.role == "user" &&
        message.id !in previousUserMessageIds &&
        (text.isEmpty() || message.parts.any { it is Part.Text && it.text == text }) &&
        files.all { it.part in message.parts }
}
