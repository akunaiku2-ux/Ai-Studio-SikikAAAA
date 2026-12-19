package app.aistudio.mobile.platform.live

/** Caller serializes access with actual AudioTrack writes and flushes. */
internal class PlaybackInterruptionState {
    private var modelTurnActive = false
    private var suppressAudio = false
    private var version = 0L

    fun currentVersion(): Long = version

    fun onModelTranscript() { modelTurnActive = true }

    fun shouldPlayAudio(): Boolean {
        modelTurnActive = true
        return !suppressAudio
    }

    fun onActivityBegin() {
        if (modelTurnActive) version++
        suppressAudio = modelTurnActive
    }
    fun onActivityEnd() { suppressAudio = false }
    fun onTurnBoundary() {
        modelTurnActive = false
        suppressAudio = false
    }
}
