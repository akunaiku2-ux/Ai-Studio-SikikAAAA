package app.aistudio.mobile.contract

import kotlinx.coroutines.flow.Flow

/* ---------- Files API ---------- */
sealed interface UploadEvent {
    data class Progress(val sentBytes: Long, val totalBytes: Long) : UploadEvent
    data class Done(val fileUri: String, val mimeType: String, val name: String) : UploadEvent
}

/* ---------- Live API ---------- */
data class LiveConfig(
    val model: String,
    val voiceName: String = "Puck",
    val responseAudio: Boolean = true,
    val systemInstruction: String? = null,
    val affectiveDialog: Boolean = false,
    val proactiveAudio: Boolean = false,
    val withVideo: Boolean = false,
)
sealed interface LiveEvent {
    data class AudioChunk(val pcm24k: ByteArray) : LiveEvent
    data class Transcript(val text: String, val fromUser: Boolean) : LiveEvent
    data object Interrupted : LiveEvent
    data object TurnComplete : LiveEvent
    data class Failed(val error: CoreError) : LiveEvent
}
interface LiveChannel {
    val events: Flow<LiveEvent>
    suspend fun sendAudio(pcm16k: ByteArray)
    suspend fun sendVideoFrame(jpeg: ByteArray)
    suspend fun sendText(text: String)
    suspend fun close()
}

/* ---------- Media ---------- */
sealed interface MediaRequest {
    data class Image(val model: String, val prompt: String, val aspectRatio: String = "1:1", val count: Int = 1) : MediaRequest
    data class Video(val model: String, val prompt: String, val aspectRatio: String = "16:9", val imageBase64: String? = null) : MediaRequest
    data class Speech(val model: String, val text: String, val voices: List<Pair<String, String>>) : MediaRequest // (speaker, voice)
    data class Music(val model: String, val prompt: String) : MediaRequest
}
sealed interface MediaEvent {
    data class Progress(val fraction: Float?) : MediaEvent
    data class Result(val mimeType: String, val bytes: ByteArray) : MediaEvent
}
