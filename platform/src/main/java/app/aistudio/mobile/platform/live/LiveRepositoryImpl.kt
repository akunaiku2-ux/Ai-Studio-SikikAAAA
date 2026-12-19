package app.aistudio.mobile.platform.live

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.audiofx.AcousticEchoCanceler
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.NoiseSuppressor
import androidx.annotation.RequiresPermission
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.CoreGateway
import app.aistudio.mobile.contract.LiveChannel
import app.aistudio.mobile.contract.LiveConfig
import app.aistudio.mobile.contract.LiveEvent
import app.aistudio.mobile.contract.LiveRepository
import app.aistudio.mobile.platform.data.AuthProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.math.sqrt

/**
 * Mesin perangkat keras Live (C.5.8): AudioRecord PCM 16 kHz naik ke inti Rust,
 * AudioTrack memutar PCM 24 kHz turun, CameraX mengirim frame JPEG terbatas laju.
 * Izin mikrofon/kamera hanya diperiksa saat fitur dipakai; sesi sebelumnya selalu
 * ditutup lebih dulu agar mikrofon/kamera tidak pernah bocor antar sesi.
 */
class LiveRepositoryImpl(
    context: Context,
    private val core: CoreGateway,
    private val authProvider: AuthProvider,
) : LiveRepository {

    private val appContext: Context = context.applicationContext
    private val cameraScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Aplikasi masuk latar (ON_STOP proses): sesi Live ditutup agar mikrofon/kamera lepas (C.5.8). */
    private val appBackgroundObserver = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_STOP) {
            lifecycleScope.launch { closeSession() }
        }
    }
    private val levelFlow = MutableStateFlow(0f)
    private val sessionMutex = Mutex()
    // Invalidates pending connects when another start or close wins the race.
    private var sessionGeneration = 0L

    @Volatile
    private var session: LiveSession? = null

    @Volatile
    private var cameraProvider: ProcessCameraProvider? = null

    override fun micLevel(): Flow<Float> = levelFlow

    // ProcessLifecycleOwner enforces main-thread access. Register and inspect
    // the state together, so an already-backgrounded process cannot start Live.
    private suspend fun observeForeground() = withContext(NonCancellable + Dispatchers.Main.immediate) {
        val lifecycle = ProcessLifecycleOwner.get().lifecycle
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            throw CoreError.Network("Live hanya dapat dimulai saat aplikasi berada di depan.")
        }
        try {
            lifecycle.addObserver(appBackgroundObserver)
        } catch (_: Exception) {
            runCatching { lifecycle.removeObserver(appBackgroundObserver) }
            throw CoreError.Internal("Status latar aplikasi tidak dapat dipantau.")
        }
    }

    private suspend fun removeBackgroundObserver() = withContext(NonCancellable + Dispatchers.Main.immediate) {
        runCatching { ProcessLifecycleOwner.get().lifecycle.removeObserver(appBackgroundObserver) }
        Unit
    }

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    override suspend fun start(config: LiveConfig): LiveChannel {
        val generation = sessionMutex.withLock {
            sessionGeneration++
            closeSessionLocked()
            // Observe ON_STOP even during permission/account lookup and connect.
            currentCoroutineContext().ensureActive()
            try {
                observeForeground()
                currentCoroutineContext().ensureActive()
            } catch (e: Throwable) {
                removeBackgroundObserver()
                throw e
            }
            sessionGeneration
        }
        var acquired = false
        val coreChannel = try {
            if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
                return FailedLiveChannel(
                    CoreError.Internal("Izin mikrofon belum diberikan. Berikan izin mikrofon untuk memakai Live."),
                )
            }
            val accountId = authProvider.activeAccountId()
                ?: return FailedLiveChannel(CoreError.Internal("Belum ada akun aktif. Masuk dulu untuk memakai Live."))
            val auth = authProvider.authFor(accountId)
            sessionMutex.withLock {
                currentCoroutineContext().ensureActive()
                if (sessionGeneration != generation) {
                    throw CoreError.Network("Permintaan sesi Live sudah digantikan atau ditutup.")
                }
            }
            // Never hold the mutex while connecting: close can invalidate this
            // attempt immediately, even while the network is suspended.
            core.liveConnect(auth, config).also { acquired = true }
        } finally {
            if (!acquired) {
                withContext(NonCancellable) {
                    sessionMutex.withLock {
                        if (sessionGeneration == generation && session == null) {
                            removeBackgroundObserver()
                        }
                    }
                }
            }
        }
        val liveSession = LiveSession(coreChannel, config)
        var adopted = false
        try {
            return sessionMutex.withLock {
                currentCoroutineContext().ensureActive()
                if (sessionGeneration != generation) {
                    throw CoreError.Network("Permintaan sesi Live sudah digantikan atau ditutup.")
                }
                session = liveSession
                liveSession.begin()
                adopted = true
                liveSession
            }
        } catch (e: Throwable) {
            // A late, failed, or cancelled connect has no owner in the UI.
            // Remove only our own session, then always release its resources.
            withContext(NonCancellable) {
                sessionMutex.withLock {
                    if (!adopted && session === liveSession) session = null
                    if (!adopted && sessionGeneration == generation && session == null) {
                        removeBackgroundObserver()
                    }
                    if (!adopted) runCatching { liveSession.close() }
                }
            }
            throw e
        }
    }

    override fun bindCameraPreview(
        lifecycleOwner: androidx.lifecycle.LifecycleOwner,
        surfaceProvider: Preview.SurfaceProvider,
    ) {
        if (!hasPermission(Manifest.permission.CAMERA)) return
        cameraScope.launch {
            val provider = runCatching { cameraProvider() }.getOrNull() ?: return@launch
            val preview = Preview.Builder().build()
            preview.setSurfaceProvider(surfaceProvider)
            val useCases = mutableListOf<UseCase>(preview)
            val activeSession = session
            if (activeSession != null && activeSession.config.withVideo) {
                // CameraX 1.5: ImageAnalysis tak menyediakan format JPEG; frame
                // JPEG diambil berkala via ImageCapture (D8: ~400 ms, hanya
                // saat withVideo).
                val capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .build()
                useCases.add(capture)
                cameraScope.launch {
                    while (session === activeSession && !activeSession.isClosed()) {
                        delay(FRAME_INTERVAL_MS)
                        if (session !== activeSession || activeSession.isClosed()) break
                        val jpeg = captureJpeg(capture) ?: continue
                        activeSession.launchVideoFrame(jpeg)
                    }
                }
            }
            if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return@launch
            }
            runCatching {
                provider.unbindAll()
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    *useCases.toTypedArray(),
                )
            }
        }
    }

    /** Satu frame JPEG via ImageCapture; null bila gagal (sesi tetap berjalan). */
    private suspend fun captureJpeg(capture: ImageCapture): ByteArray? =
        suspendCancellableCoroutine { continuation ->
            capture.takePicture(
                ContextCompat.getMainExecutor(appContext),
                object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        try {
                            val buffer = image.planes.firstOrNull()?.buffer
                            val bytes = buffer?.let {
                                val b = ByteArray(it.remaining())
                                it.get(b)
                                b
                            }
                            continuation.resume(bytes)
                        } catch (e: Exception) {
                            continuation.resume(null)
                        } finally {
                            image.close()
                        }
                    }

                    override fun onError(exception: ImageCaptureException) {
                        continuation.resume(null)
                    }
                },
            )
        }

    private suspend fun cameraProvider(): ProcessCameraProvider {
        cameraProvider?.let { return it }
        val provider = suspendCancellableCoroutine { continuation ->
            val future = ProcessCameraProvider.getInstance(appContext)
            future.addListener(
                { continuation.resume(future.get()) },
                ContextCompat.getMainExecutor(appContext),
            )
        }
        cameraProvider = provider
        return provider
    }

    internal suspend fun closeSession() = sessionMutex.withLock {
        sessionGeneration++
        closeSessionLocked()
    }

    // Must run under sessionMutex so a newer session cannot start while the
    // previous one is releasing its microphone, playback, or camera.
    private suspend fun closeSessionLocked() {
        removeBackgroundObserver()
        val previous = session
        session = null
        withContext(NonCancellable) { previous?.close() }
        levelFlow.value = 0f
        runCatching { cameraProvider?.unbindAll() }
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(appContext, permission) == PackageManager.PERMISSION_GRANTED

    private companion object {
        const val SAMPLE_RATE_IN_HZ = 16_000
        const val SAMPLE_RATE_OUT_HZ = 24_000
        const val FRAME_INTERVAL_MS = 400L
        // Batas penutupan kanal inti (Issue #107): cukup untuk close websocket
        // normal, cukup pendek agar UI tidak menggantung saat transport macet.
        const val TRANSPORT_CLOSE_TIMEOUT_MS = 3_000L
    }

    private inner class LiveSession(
        private val coreChannel: LiveChannel,
        val config: LiveConfig,
    ) : LiveChannel {

        private val downstream = MutableSharedFlow<LiveEvent>(extraBufferCapacity = 64)
        override val events: Flow<LiveEvent> = downstream

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        @Volatile
        private var closed = false

        private var recorder: AudioRecord? = null
        private var track: AudioTrack? = null
        private var echoCanceler: AcousticEchoCanceler? = null
        private var noiseSuppressor: NoiseSuppressor? = null
        private val playbackLock = Any()
        private val playbackState = PlaybackInterruptionState()
        private val activityGate = ManualActivityGate(
            channel = coreChannel,
            manual = config.manualActivityDetection,
            isClosed = { closed },
            onBegin = {
                synchronized(playbackLock) {
                    playbackState.onActivityBegin()
                    flushPlayback()
                }
            },
            onEnd = { synchronized(playbackLock) { playbackState.onActivityEnd() } },
        )

        // AudioTrack.flush() only discards streaming data while paused/stopped.
        // Call under playbackLock so a queued write cannot race the flush.
        private fun flushPlayback() {
            val player = track ?: return
            runCatching {
                player.pause()
                player.flush()
                if (!closed) player.play()
            }
        }

        // Never hold playbackLock across a blocking AudioTrack write: beginActivity
        // and close must be able to pause/flush even when the output buffer is full.
        private suspend fun playAudioChunk(pcm: ByteArray) {
            var offset = 0
            val version = synchronized(playbackLock) {
                playbackState.shouldPlayAudio()
                playbackState.currentVersion()
            }
            while (offset < pcm.size && !closed && currentCoroutineContext().isActive) {
                val written = synchronized(playbackLock) {
                    val shouldPlay = playbackState.shouldPlayAudio()
                    val player = track
                    if (version != playbackState.currentVersion() || !shouldPlay || player == null || closed) {
                        -1
                    } else {
                        runCatching {
                            player.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_NON_BLOCKING)
                        }.getOrDefault(-1)
                    }
                }
                when {
                    written < 0 -> return
                    written == 0 -> delay(5)
                    else -> offset += written
                }
            }
        }

        val lastVideoFrameMillis = AtomicLong(0L)

        @RequiresPermission(Manifest.permission.RECORD_AUDIO)
        fun begin() {
            startPlayback()
            startRecording()
            scope.launch {
                try {
                    coreChannel.events.collect { event ->
                        when (event) {
                            is LiveEvent.AudioChunk -> playAudioChunk(event.pcm24k)
                            is LiveEvent.Transcript -> {
                                if (!event.fromUser) synchronized(playbackLock) { playbackState.onModelTranscript() }
                                downstream.emit(event)
                            }
                            is LiveEvent.Interrupted -> {
                                synchronized(playbackLock) {
                                    flushPlayback()
                                    playbackState.onTurnBoundary()
                                }
                                downstream.emit(event)
                            }
                            is LiveEvent.TurnComplete -> {
                                synchronized(playbackLock) {
                                    playbackState.onTurnBoundary()
                                }
                                downstream.emit(event)
                            }
                            is LiveEvent.Failed -> {
                                downstream.emit(event)
                                close()
                            }
                            else -> downstream.emit(event)
                        }
                    }
                } finally {
                    // Aliran inti selesai tanpa Failed (server mengakhiri sesi):
                    // beri tahu UI lalu lepas perangkat keras lokal — mikrofon
                    // tidak boleh terus menangkap audio ke kanal yang sudah mati.
                    if (!closed) {
                        runCatching {
                            downstream.emit(LiveEvent.Failed(CoreError.Internal("Sesi Live berakhir.")))
                        }
                        close()
                    }
                }
            }
        }

        fun launchVideoFrame(jpeg: ByteArray) {
            scope.launch {
                runCatching { coreChannel.sendVideoFrame(jpeg) }
            }
        }

        @RequiresPermission(Manifest.permission.RECORD_AUDIO)
        private fun startRecording() {
            val minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE_IN_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuffer <= 0) {
                scope.launch {
                    downstream.emit(LiveEvent.Failed(CoreError.Internal("Mikrofon tidak tersedia di perangkat ini.")))
                }
                return
            }
            if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                scope.launch {
                    downstream.emit(
                        LiveEvent.Failed(CoreError.Internal("Izin mikrofon belum diberikan.")),
                    )
                }
                return
            }
            val record = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE_IN_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuffer,
            )
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { record.release() }
                scope.launch {
                    downstream.emit(LiveEvent.Failed(CoreError.Internal("Mikrofon gagal diinisialisasi.")))
                }
                return
            }
            recorder = record
            // AEC/NS hanya bila didukung perangkat; kegagalan efek tidak boleh mematikan sesi.
            runCatching {
                if (AcousticEchoCanceler.isAvailable()) {
                    echoCanceler = AcousticEchoCanceler.create(record.audioSessionId)
                    echoCanceler?.enabled = true
                }
                if (NoiseSuppressor.isAvailable()) {
                    noiseSuppressor = NoiseSuppressor.create(record.audioSessionId)
                    noiseSuppressor?.enabled = true
                }
            }
            record.startRecording()
            scope.launch {
                val shorts = ShortArray(minBuffer / 2)
                val bytes = ByteArray(minBuffer)
                while (!closed && currentCoroutineContext().isActive) {
                    val capturedEpoch = activityGate.recordingEpoch()
                    val read = runCatching { record.read(shorts, 0, shorts.size) }.getOrDefault(-1)
                    if (read > 0) {
                        levelFlow.value = rmsLevel(shorts, read)
                        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                        for (i in 0 until read) buffer.putShort(shorts[i])
                        runCatching { activityGate.sendCaptured(bytes.copyOf(read * 2), capturedEpoch) }
                    }
                }
            }
        }

        private fun startPlayback() {
            if (!config.responseAudio) return
            val minBuffer = AudioTrack.getMinBufferSize(
                SAMPLE_RATE_OUT_HZ,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuffer <= 0) return
            val audioTrack = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE_OUT_HZ)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(minBuffer)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            if (audioTrack.state == AudioTrack.STATE_INITIALIZED) {
                track = audioTrack
                audioTrack.play()
            } else {
                runCatching { audioTrack.release() }
            }
        }

        private fun rmsLevel(samples: ShortArray, count: Int): Float {
            if (count <= 0) return 0f
            var sum = 0.0
            for (i in 0 until count) {
                val normalized = samples[i].toDouble() / Short.MAX_VALUE
                sum += normalized * normalized
            }
            return (sqrt(sum / count)).toFloat().coerceIn(0f, 1f)
        }

        // Treaty 0003: operasi aktivitas manual harus gagal cepat setelah
        // penutupan, termasuk ketika close transport masih dalam proses.
        override val supportsManualActivity: Boolean
            get() = coreChannel.supportsManualActivity

        override suspend fun beginActivity() = activityGate.begin()

        override suspend fun endActivity() = activityGate.end()

        override suspend fun sendAudio(pcm16k: ByteArray) {
            if (!closed) activityGate.sendAudio(pcm16k)
        }

        override suspend fun sendVideoFrame(jpeg: ByteArray) {
            if (!closed) coreChannel.sendVideoFrame(jpeg)
        }

        override suspend fun sendText(text: String) {
            if (!closed) coreChannel.sendText(text)
        }

        fun isClosed(): Boolean = closed

        override suspend fun close() {
            if (closed) return
            closed = true
            runCatching { recorder?.stop() }
            runCatching { recorder?.release() }
            runCatching { echoCanceler?.release() }
            runCatching { noiseSuppressor?.release() }
            synchronized(playbackLock) {
                runCatching { track?.stop() }
                runCatching { track?.release() }
                track = null
            }
            recorder = null
            levelFlow.value = 0f
            // Channel ditutup SEBELUM scope dibatalkan dan di dalam NonCancellable,
            // agar penutupan tetap terjadi walau coroutine pemanggil sudah batal
            // (Issue #16.4). Send* pada wrapper dijaga flag closed di atas.
            // Penutupan transport DIBATASI waktu (Issue #107): close() inti
            // berjalan sebagai job IO terpisah dan pemanggil menunggunya dengan
            // join() berbatas — join adalah titik suspend yang bisa ditinggalkan
            // timeout, berbeda dengan withTimeoutOrNull langsung di sekitar
            // panggilan pemblokir yang tetap menunggu blok selesai (terbukti
            // pada tes blokir-thread). Setelah batas, job dibatalkan: transport
            // kooperatif berhenti, yang memblokir ditinggalkan di thread IO-nya.
            // scope.cancel() di finally menjamin worker sesi berhenti di semua
            // jalur; urutan #16.4 (transport sebelum scope) utuh untuk jalur normal.
            val transportClose = scope.launch { runCatching { coreChannel.close() } }
            try {
                withContext(NonCancellable) {
                    withTimeoutOrNull(TRANSPORT_CLOSE_TIMEOUT_MS) { transportClose.join() }
                }
            } finally {
                transportClose.cancel()
                scope.cancel()
            }
        }
    }

    /** LiveChannel gagal lokal: satu event Failed lalu selesai, tanpa menyentuh jaringan. */
    private class FailedLiveChannel(error: CoreError) : LiveChannel {
        override val events: Flow<LiveEvent> = flowOf(LiveEvent.Failed(error))
        override suspend fun sendAudio(pcm16k: ByteArray) = Unit
        override suspend fun sendVideoFrame(jpeg: ByteArray) = Unit
        override suspend fun sendText(text: String) = Unit
        override suspend fun close() = Unit
    }
}
