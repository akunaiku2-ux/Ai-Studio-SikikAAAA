package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.ChatMessage
import app.aistudio.mobile.contract.Part

/** Client-observed interval, not a server-reported model duration or durable history. */
internal data class ThinkingObservation(val startedAt: Long, val endedAt: Long? = null) {
    fun elapsed(now: Long): Long = ((endedAt ?: now) - startedAt).coerceAtLeast(0L)
}

internal fun observeThinking(
    observations: Map<String, ThinkingObservation>, message: ChatMessage, now: Long,
): Map<String, ThinkingObservation> {
    if (message.role != "model") return observations
    val old = observations[message.id]
    val texts = message.parts.filterIsInstance<Part.Text>()
    val hasThought = texts.any { it.isThought && it.text.isNotEmpty() }
    val hasAnswer = texts.any { !it.isThought && it.text.isNotEmpty() }
    // Do not invent a start time for a previously completed history item.
    val current = old ?: if (message.isStreaming && hasThought) ThinkingObservation(now) else return observations
    val next = if (current.endedAt == null && (!message.isStreaming || hasAnswer)) current.copy(endedAt = now) else current
    return if (next == old) observations else observations + (message.id to next)
}
