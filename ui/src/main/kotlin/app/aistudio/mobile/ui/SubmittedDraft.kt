package app.aistudio.mobile.ui

import android.os.Bundle
import androidx.compose.runtime.saveable.Saver
import app.aistudio.mobile.contract.ChatMessage
/** Acknowledgment is scoped to the exact client submission, not message content. */
internal data class SubmittedDraft(
    // Text and attachment data are intentionally not duplicated in saved state.
    // A restored record has null text and no attachment references.
    val text: String?,
    val files: List<PendingAttachment>,
    val sessionId: String,
    val submissionId: String,
    val editVersion: String,
) {
    fun matches(message: ChatMessage): Boolean = message.role == "user" &&
        message.sessionId == sessionId && message.clientSubmissionId == submissionId
}

/** Small metadata-only record; malformed or oversized saved state fails closed. */
internal val SubmittedDraftSaver = Saver<SubmittedDraft?, Bundle>(
    save = { pending -> Bundle().apply {
        if (pending != null && pending.sessionId.length in 1..256 &&
            pending.submissionId.length in 1..256 && isEditVersion(pending.editVersion)) {
            putString("session", pending.sessionId)
            putString("token", pending.submissionId)
            putString("version", pending.editVersion)
        }
    } },
    restore = { saved ->
        runCatching {
            val session = saved.getString("session")
            val token = saved.getString("token")
            val version = saved.getString("version")
            if (session.isNullOrBlank() || session.length > 256 || token.isNullOrBlank() || token.length > 256 ||
                version == null || !isEditVersion(version)) null
            else SubmittedDraft(null, emptyList(), session, token, version)
        }.getOrNull()
    },
)

private fun isEditVersion(value: String): Boolean = value.length == 36 &&
    runCatching { java.util.UUID.fromString(value).toString() == value }.getOrDefault(false)
