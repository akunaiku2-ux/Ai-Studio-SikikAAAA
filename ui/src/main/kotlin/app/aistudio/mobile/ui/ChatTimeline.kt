package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.ChatMessage
import app.aistudio.mobile.contract.ChatUiEvent
import app.aistudio.mobile.contract.CoreError

/** Repository history is durable; event snapshots cover the gap until Room catches up. */
internal data class ChatTimeline(
    val history: List<ChatMessage> = emptyList(),
    val pending: List<ChatMessage> = emptyList(),
    val error: CoreError? = null,
) {
    val visible: List<ChatMessage>
        get() = (history + pending).associateBy { it.id }.values.toList()

    fun reconcile(messages: List<ChatMessage>): ChatTimeline {
        val committed = messages.associateBy { it.id }
        return copy(history = messages, pending = pending.filter { committed[it.id] != it })
    }

    fun apply(event: ChatUiEvent): ChatTimeline = when (event) {
        is ChatUiEvent.Message -> upsert(event.message)
        is ChatUiEvent.Failure -> (event.partial?.let { upsert(it.copy(isStreaming = false)) } ?: this)
            .finish().copy(error = event.error)
    }

    fun finish(): ChatTimeline = copy(pending = pending.map { it.copy(isStreaming = false) }).reconcile(history)

    private fun upsert(message: ChatMessage): ChatTimeline = copy(
        pending = (pending + message).associateBy { it.id }.values.toList(),
    ).reconcile(history)
}
