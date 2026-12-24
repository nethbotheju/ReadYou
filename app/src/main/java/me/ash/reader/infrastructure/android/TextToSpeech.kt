package me.ash.reader.infrastructure.android

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.ash.reader.R
import me.ash.reader.domain.service.TtsSettingsRepository
import me.ash.reader.domain.tts.KokoroTtsBackend
import me.ash.reader.domain.tts.TtsEngine
import me.ash.reader.domain.tts.TtsHtmlSegmenter
import me.ash.reader.domain.tts.TtsSegment
import me.ash.reader.domain.tts.TtsProvider
import me.ash.reader.domain.tts.TtsSettings
import me.ash.reader.domain.tts.TtsVoice
import me.ash.reader.infrastructure.di.ApplicationScope
import timber.log.Timber

@Singleton
class TextToSpeechManager
@Inject
constructor(
    @ApplicationContext private val context: Context,
    @ApplicationScope private val coroutineScope: CoroutineScope,
    private val settingsRepository: TtsSettingsRepository,
    private val kokoroBackend: KokoroTtsBackend,
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _stateFlow = MutableStateFlow<State>(State.Idle)
    val stateFlow: StateFlow<State> = _stateFlow.asStateFlow()

    val state: State
        get() = stateFlow.value

    private val _sessionTitle = MutableStateFlow<String?>(null)
    val sessionTitle: StateFlow<String?> = _sessionTitle.asStateFlow()

    private val _sessionOwnerId = MutableStateFlow<String?>(null)
    val sessionOwnerId: StateFlow<String?> = _sessionOwnerId.asStateFlow()

    private val _previewState = MutableStateFlow<State>(State.Idle)
    val previewState: StateFlow<State> = _previewState.asStateFlow()

    private var settings: TtsSettings = settingsRepository.settings.value

    private var tts: TextToSpeech? = null
    private var boundEngine: String? = null
    private var ttsReady = false
    private var engineGeneration = 0
    private var pendingStart = false

    private var sessionChunks: List<String> = emptyList()
    private var currentIndex = 0
    private var paused = false
    private var sessionToken = 0
    private var utteranceSequence = 0
    private var readRequestToken = 0

    private var previewTts: TextToSpeech? = null
    private var previewToken = 0

    private var kokoroPrepareJob: Job? = null
    private var kokoroProducerJob: Job? = null
    private var kokoroConsumerJob: Job? = null
    private var kokoroPreviewJob: Job? = null
    @Volatile private var kokoroAudioTrack: AudioTrack? = null
    private var kokoroPreviewTrack: AudioTrack? = null
    private var kokoroQueue: ArrayBlockingQueue<KokoroPacket>? = null
    @Volatile private var kokoroSessionToken = 0
    @Volatile private var kokoroPaused = false
    private var kokoroSegments: List<TtsSegment> = emptyList()
    private var kokoroCurrentChunk = 0

    private data class KokoroPacket(
        val chunkIndex: Int,
        val samples: ShortArray,
        val isEnd: Boolean = false,
    )

    private val progressListener =
        object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                mainHandler.post {
                    val (token, sequence, index) = parseUtteranceId(utteranceId) ?: return@post
                    if (token != sessionToken || sequence != utteranceSequence || paused) return@post
                    if (sessionChunks.isEmpty()) return@post
                    _stateFlow.value =
                        State.Reading(
                            current = (index + 1).coerceAtMost(sessionChunks.size),
                            total = sessionChunks.size,
                        )
                }
            }

            override fun onDone(utteranceId: String?) {
                mainHandler.post {
                    val (token, sequence, index) = parseUtteranceId(utteranceId) ?: return@post
                    if (token != sessionToken || sequence != utteranceSequence || paused) return@post
                    if (index != currentIndex) return@post
                    if (index + 1 < sessionChunks.size) {
                        currentIndex = index + 1
                        speakChunk(currentIndex)
                    } else {
                        finishSession()
                    }
                }
            }

            override fun onError(utteranceId: String?) {
                mainHandler.post {
                    val (token, _, _) = parseUtteranceId(utteranceId) ?: return@post
                    if (token != sessionToken) return@post
                    failSession()
                }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                onError(utteranceId)
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                // pause() and stop() explicitly update state.
            }
        }

    init {
        coroutineScope.launch {
            settingsRepository.settings.collect { newSettings ->
                val oldSettings = settings
                settings = newSettings
                withContext(Dispatchers.Main.immediate) {
                    onSettingsChanged(oldSettings, newSettings)
                }
            }
        }
    }

    fun readHtml(htmlContent: String, title: String? = null, ownerId: String? = null) {
        if (isKokoroSelected()) {
            readHtmlKokoro(htmlContent, title, ownerId)
            return
        }
        val requestToken = ++readRequestToken
        runOnMain {
            if (requestToken != readRequestToken) return@runOnMain
            cancelCurrentPlayback()
            _sessionTitle.value = title
            _sessionOwnerId.value = ownerId
            _stateFlow.value = State.Preparing
        }
        coroutineScope.launch {
            val chunks =
                withContext(Dispatchers.Default) {
                    val segments = TtsHtmlSegmenter.segment(htmlContent)
                    val plainText = TtsHtmlSegmenter.toSpeechText(segments)
                    TtsTextChunker.chunk(
                        text = plainText,
                        maxLength =
                            minOf(
                                    TextToSpeech.getMaxSpeechInputLength().coerceAtLeast(200) - 100,
                                    TtsTextChunker.DEFAULT_MAX_CHUNK_LENGTH,
                                )
                                .coerceAtLeast(100),
                    )
                }
            runOnMain {
                if (requestToken != readRequestToken) return@runOnMain
                if (chunks.isEmpty()) {
                    failSession()
                } else {
                    startSession(chunks, title)
                }
            }
        }
    }

    fun pause() {
        runOnMain {
            if (isKokoroSelected()) {
                if (_stateFlow.value !is State.Reading || kokoroSegments.isEmpty()) return@runOnMain
                kokoroPaused = true
                runCatching { kokoroAudioTrack?.pause() }
                _stateFlow.value =
                    State.Paused(
                        current = (kokoroCurrentChunk + 1).coerceAtMost(kokoroSegments.size),
                        total = kokoroSegments.size,
                    )
                return@runOnMain
            }
            if (_stateFlow.value !is State.Reading || sessionChunks.isEmpty()) return@runOnMain
            paused = true
            utteranceSequence++
            runCatching { tts?.stop() }
            _stateFlow.value =
                State.Paused(
                    current = (currentIndex + 1).coerceAtMost(sessionChunks.size),
                    total = sessionChunks.size,
                )
        }
    }

    fun resume() {
        runOnMain {
            if (isKokoroSelected()) {
                if (_stateFlow.value !is State.Paused || kokoroSegments.isEmpty()) return@runOnMain
                kokoroPaused = false
                runCatching { kokoroAudioTrack?.play() }
                _stateFlow.value =
                    State.Reading(
                        current = (kokoroCurrentChunk + 1).coerceAtMost(kokoroSegments.size),
                        total = kokoroSegments.size,
                    )
                return@runOnMain
            }
            if (_stateFlow.value !is State.Paused || sessionChunks.isEmpty()) return@runOnMain
            paused = false
            val currentSettings = settings
            if (tts == null || boundEngine != currentSettings.enginePackage) {
                pendingStart = true
                _stateFlow.value = State.Preparing
                initEngine(currentSettings.enginePackage)
                return@runOnMain
            }
            if (!ttsReady) {
                pendingStart = true
                _stateFlow.value = State.Preparing
                return@runOnMain
            }
            val currentTts = tts ?: return@runOnMain
            configureForText(
                currentTts,
                currentSettings,
                sessionChunks.getOrNull(currentIndex).orEmpty(),
            )
            speakChunk(currentIndex.coerceIn(0, sessionChunks.lastIndex))
        }
    }

    fun stop() {
        readRequestToken++
        runOnMain {
            stopKokoroPlayback(clearState = true)
            stopInternal()
        }
    }

    fun preview(text: String = context.getString(R.string.tts_preview_sample)) {
        if (text.isBlank()) return
        runOnMain {
            if (isKokoroSelected()) {
                startKokoroPreview(text)
            } else {
                stopKokoroPreview()
                startPreview(text)
            }
        }
    }

    fun stopPreview() {
        previewToken++
        runOnMain {
            stopKokoroPreview()
            previewTts?.let {
                runCatching { it.stop() }
                runCatching { it.shutdown() }
            }
            previewTts = null
            _previewState.value = State.Idle
        }
    }

    suspend fun getEngines(): List<TtsEngine> {
        val tempTts = createTempTts("") ?: return emptyList()
        return try {
            tempTts.engines
                .orEmpty()
                .map { engine ->
                    TtsEngine(
                        packageName = engine.name,
                        label =
                            engine.label
                                ?.takeIf { it.isNotBlank() }
                                ?: engine.name,
                    )
                }
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase(Locale.getDefault()) }
        } finally {
            withContext(Dispatchers.Main.immediate) { runCatching { tempTts.shutdown() } }
        }
    }

    suspend fun getVoices(enginePackage: String): List<TtsVoice> {
        val tempTts = createTempTts(enginePackage) ?: return emptyList()
        return try {
            tempTts.voices
                .orEmpty()
                .map { voice ->
                    TtsVoice(
                        name = voice.name,
                        locale = voice.locale,
                        quality = voice.quality,
                        latency = voice.latency,
                        isNetworkRequired = voice.isNetworkConnectionRequired,
                    )
                }
                .distinctBy { it.name }
                .sortedWith(
                    compareBy<TtsVoice> {
                            if (it.locale.language.equals(Locale.getDefault().language, ignoreCase = true)) {
                                0
                            } else {
                                1
                            }
                        }
                        .thenBy { it.locale.toLanguageTag() }
                        .thenByDescending { it.quality }
                        .thenBy { it.name }
                )
        } finally {
            withContext(Dispatchers.Main.immediate) { runCatching { tempTts.shutdown() } }
        }
    }

    private suspend fun createTempTts(enginePackage: String): TextToSpeech? {
        val initResult = CompletableDeferred<Int>()
        val initListener = TextToSpeech.OnInitListener { status ->
            if (!initResult.isCompleted) initResult.complete(status)
        }
        val newTts =
            withContext(Dispatchers.Main.immediate) {
                try {
                    if (enginePackage.isBlank()) {
                        TextToSpeech(context, initListener)
                    } else {
                        TextToSpeech(context, initListener, enginePackage)
                    }
                } catch (th: Throwable) {
                    Timber.tag(TAG).e(th, "Unable to create temporary TTS engine")
                    null
                }
            } ?: return null
        val status = withTimeoutOrNull(5000L) { initResult.await() }
        if (status == TextToSpeech.SUCCESS) return newTts
        withContext(Dispatchers.Main.immediate) { runCatching { newTts.shutdown() } }
        return null
    }

    private fun startPreview(text: String) {
        previewToken++
        val token = previewToken
        previewTts?.let {
            runCatching { it.stop() }
            runCatching { it.shutdown() }
        }
        previewTts = null
        _previewState.value = State.Preparing

        val currentSettings = settings
        val initResult = CompletableDeferred<Int>()
        val initListener = TextToSpeech.OnInitListener { status ->
            if (!initResult.isCompleted) initResult.complete(status)
        }
        val newTts =
            try {
                if (currentSettings.enginePackage.isBlank()) {
                    TextToSpeech(context, initListener)
                } else {
                    TextToSpeech(context, initListener, currentSettings.enginePackage)
                }
            } catch (th: Throwable) {
                Timber.tag(TAG).e(th, "Unable to create preview TTS engine")
                _previewState.value = State.Error
                return
            }
        previewTts = newTts

        coroutineScope.launch {
            val status = withTimeoutOrNull(5000L) { initResult.await() }
            runOnMain {
                if (token != previewToken) {
                    runCatching { newTts.shutdown() }
                    return@runOnMain
                }
                if (status != TextToSpeech.SUCCESS) {
                    runCatching { newTts.shutdown() }
                    previewTts = null
                    _previewState.value = State.Error
                    return@runOnMain
                }
                configureForText(newTts, currentSettings, text)
                newTts.setOnUtteranceProgressListener(
                    object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            runOnMain {
                                if (token == previewToken) {
                                    _previewState.value = State.Reading(1, 1)
                                }
                            }
                        }

                        override fun onDone(utteranceId: String?) {
                            runOnMain {
                                if (token == previewToken) {
                                    runCatching { newTts.shutdown() }
                                    previewTts = null
                                    _previewState.value = State.Idle
                                }
                            }
                        }

                        override fun onError(utteranceId: String?) {
                            runOnMain {
                                if (token == previewToken) {
                                    runCatching { newTts.shutdown() }
                                    previewTts = null
                                    _previewState.value = State.Error
                                }
                            }
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            onError(utteranceId)
                        }
                    }
                )
                val result = newTts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "preview:$token")
                if (result == TextToSpeech.ERROR) {
                    runCatching { newTts.shutdown() }
                    previewTts = null
                    _previewState.value = State.Error
                } else {
                    _previewState.value = State.Reading(1, 1)
                }
            }
        }
    }

    private fun isKokoroSelected(): Boolean =
        settings.provider == TtsProvider.KOKORO && kokoroBackend.isAvailable

    private fun readHtmlKokoro(htmlContent: String, title: String?, ownerId: String?) {
        val requestToken = ++readRequestToken
        runOnMain {
            if (requestToken != readRequestToken) return@runOnMain
            stopKokoroPlayback(clearState = false)
            cancelCurrentPlayback()
            _sessionTitle.value = title
            _sessionOwnerId.value = ownerId
            _stateFlow.value = State.Preparing
        }
        coroutineScope.launch {
            val segments =
                withContext(Dispatchers.Default) { TtsHtmlSegmenter.segment(htmlContent) }
            runOnMain {
                if (requestToken != readRequestToken) return@runOnMain
                if (segments.isEmpty()) {
                    failKokoroSession()
                } else {
                    startKokoroSession(segments, title, ownerId)
                }
            }
        }
    }

    private fun startKokoroSession(
        segments: List<TtsSegment>,
        title: String?,
        ownerId: String?,
    ) {
        stopKokoroPlayback(clearState = false)
        val token = ++kokoroSessionToken
        kokoroSegments = segments
        kokoroCurrentChunk = 0
        kokoroPaused = false
        _sessionTitle.value = title
        _sessionOwnerId.value = ownerId
        _stateFlow.value = State.Preparing
        val voice = settings.kokoroVoice
        val speed = settings.speechRate
        val queue = ArrayBlockingQueue<KokoroPacket>(32)
        kokoroQueue = queue
        startPlaybackService()
        kokoroPrepareJob =
            coroutineScope.launch {
                val ready = withContext(Dispatchers.IO) { kokoroBackend.prepare() }
                if (!ready) {
                    runOnMain { if (token == kokoroSessionToken) failKokoroSession() }
                    return@launch
                }
                val sampleRate = withContext(Dispatchers.IO) { kokoroBackend.sampleRate() }
                runOnMain {
                    if (token != kokoroSessionToken) return@runOnMain
                    val track = createKokoroAudioTrack(sampleRate)
                    if (track == null) {
                        failKokoroSession()
                        return@runOnMain
                    }
                    kokoroAudioTrack = track
                    startKokoroJobs(token, queue, track, voice, speed, segments, sampleRate)
                }
            }
    }

    private fun startKokoroJobs(
        token: Int,
        queue: ArrayBlockingQueue<KokoroPacket>,
        track: AudioTrack,
        voice: String,
        speed: Float,
        segments: List<TtsSegment>,
        sampleRate: Int,
    ) {
        kokoroProducerJob =
            coroutineScope.launch(Dispatchers.IO) {
                var failed = false
                fun enqueue(packet: KokoroPacket): Boolean {
                    while (token == kokoroSessionToken) {
                        try {
                            if (queue.offer(packet, 100, TimeUnit.MILLISECONDS)) return true
                        } catch (_: InterruptedException) {
                            return false
                        }
                    }
                    return false
                }
                try {
                    for ((index, segment) in segments.withIndex()) {
                        if (token != kokoroSessionToken) break
                        val success =
                            kokoroBackend.synthesizeStream(
                                segment.text,
                                voice,
                                speed,
                            ) { samples ->
                                if (token != kokoroSessionToken) return@synthesizeStream false
                                val shorts = floatSamplesToShorts(samples)
                                enqueue(KokoroPacket(index, shorts)) &&
                                    token == kokoroSessionToken
                            }
                        if (!success) {
                            if (token == kokoroSessionToken) failed = true
                            break
                        }
                        if (
                            index < segments.lastIndex &&
                                segment.pauseAfterMs > 0 &&
                                token == kokoroSessionToken
                        ) {
                            val frames =
                                (sampleRate.coerceAtLeast(1).toLong() * segment.pauseAfterMs / 1000L)
                                    .toInt()
                            if (frames > 0) {
                                if (!enqueue(KokoroPacket(index, ShortArray(frames)))) {
                                    break
                                }
                            }
                        }
                    }
                    if (token == kokoroSessionToken) {
                        enqueue(KokoroPacket(-1, ShortArray(0), isEnd = true))
                    }
                    if (failed) {
                        runOnMain { if (token == kokoroSessionToken) failKokoroSession() }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (th: Throwable) {
                    Timber.tag(TAG).e(th, "Kokoro producer failed")
                    runOnMain { if (token == kokoroSessionToken) failKokoroSession() }
                }
            }
        kokoroConsumerJob =
            coroutineScope.launch(Dispatchers.IO) {
                var framesWritten = 0L
                var lastChunk = -1
                var startedPlaying = false
                try {
                    while (token == kokoroSessionToken) {
                        val packet =
                            try {
                                queue.poll(150, TimeUnit.MILLISECONDS)
                            } catch (_: InterruptedException) {
                                null
                            } ?: continue
                        if (packet.isEnd) break
                        if (!startedPlaying) {
                            val started =
                                runOnMainResult {
                                    if (token == kokoroSessionToken) {
                                        kokoroCurrentChunk = packet.chunkIndex
                                        _stateFlow.value =
                                            State.Reading(
                                                current =
                                                    (packet.chunkIndex + 1).coerceAtMost(
                                                        kokoroSegments.size
                                                    ),
                                                total = kokoroSegments.size,
                                            )
                                        runCatching { track.play() }.isSuccess
                                    } else {
                                        false
                                    }
                                }
                            if (!started) break
                            startedPlaying = true
                            lastChunk = packet.chunkIndex
                        }
                        if (packet.chunkIndex != lastChunk) {
                            lastChunk = packet.chunkIndex
                            runOnMain {
                                if (token == kokoroSessionToken) {
                                    kokoroCurrentChunk = packet.chunkIndex
                                    if (!kokoroPaused) {
                                        _stateFlow.value =
                                            State.Reading(
                                                current =
                                                    (packet.chunkIndex + 1).coerceAtMost(
                                                        kokoroSegments.size
                                                    ),
                                                total = kokoroSegments.size,
                                            )
                                    }
                                }
                            }
                        }
                        var offset = 0
                        while (offset < packet.samples.size && token == kokoroSessionToken) {
                            val written =
                                try {
                                    track.write(
                                        packet.samples,
                                        offset,
                                        packet.samples.size - offset,
                                        AudioTrack.WRITE_BLOCKING,
                                    )
                                } catch (_: Throwable) {
                                    -1
                                }
                            if (written <= 0) break
                            offset += written
                            framesWritten += written
                        }
                    }
                    if (token == kokoroSessionToken) {
                        val totalFrames = framesWritten
                        val sampleRate = kotlin.math.max(1, kokoroBackend.sampleRate())
                        val maxWaitMs =
                            (totalFrames * 1000L / sampleRate) + 5_000L
                        var elapsedUnpaused = 0L
                        while (token == kokoroSessionToken) {
                            val head =
                                try {
                                    track.playbackHeadPosition.toLong() and 0xffffffffL
                                } catch (_: Throwable) {
                                    totalFrames
                                }
                            if (head >= totalFrames) break
                            if (elapsedUnpaused >= maxWaitMs) break
                            try {
                                Thread.sleep(30)
                            } catch (_: InterruptedException) {
                                break
                            }
                            if (!kokoroPaused) elapsedUnpaused += 30
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (th: Throwable) {
                    Timber.tag(TAG).e(th, "Kokoro playback failed")
                } finally {
                    runOnMain {
                        if (token == kokoroSessionToken) finishKokoroSession()
                    }
                }
            }
    }

    private fun stopKokoroPlayback(clearState: Boolean = true) {
        kokoroSessionToken++
        kokoroPaused = false
        runCatching { kokoroBackend.cancel() }
        kokoroQueue?.clear()
        kokoroQueue = null
        kokoroPrepareJob?.cancel()
        kokoroPrepareJob = null
        kokoroProducerJob?.cancel()
        kokoroProducerJob = null
        kokoroConsumerJob?.cancel()
        kokoroConsumerJob = null
        kokoroAudioTrack?.let { track ->
            runCatching {
                track.pause()
                track.flush()
                track.release()
            }
        }
        kokoroAudioTrack = null
        kokoroSegments = emptyList()
        kokoroCurrentChunk = 0
        if (clearState) {
            _sessionTitle.value = null
            _sessionOwnerId.value = null
            _stateFlow.value = State.Idle
        }
    }

    private fun finishKokoroSession() {
        stopKokoroPlayback(clearState = false)
        _sessionTitle.value = null
        _sessionOwnerId.value = null
        _stateFlow.value = State.Idle
    }

    private fun failKokoroSession() {
        stopKokoroPlayback(clearState = false)
        _sessionTitle.value = null
        _sessionOwnerId.value = null
        _stateFlow.value = State.Error
    }

    private fun createKokoroAudioTrack(sampleRate: Int): AudioTrack? {
        return try {
            val rate = sampleRate.takeIf { it > 0 } ?: 24000
            val minBuffer =
                AudioTrack.getMinBufferSize(
                    rate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                )
            val bufferSize = maxOf(minBuffer, rate * 2 * 8)
            val attributes =
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            val format =
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (th: Throwable) {
            Timber.tag(TAG).e(th, "Unable to create Kokoro AudioTrack")
            null
        }
    }

    private fun floatSamplesToShorts(samples: FloatArray): ShortArray {
        val out = ShortArray(samples.size)
        for (i in samples.indices) {
            val f = samples[i].coerceIn(-1f, 1f)
            out[i] = (f * 32767f).toInt().toShort()
        }
        return out
    }

    private fun stopKokoroPreview() {
        kokoroPreviewJob?.cancel()
        kokoroPreviewJob = null
        kokoroPreviewTrack?.let { track ->
            runCatching {
                track.pause()
                track.flush()
                track.release()
            }
        }
        kokoroPreviewTrack = null
    }

    private fun startKokoroPreview(text: String) {
        stopKokoroPreview()
        val token = ++previewToken
        _previewState.value = State.Preparing
        val voice = settings.kokoroVoice
        val speed = settings.speechRate
        kokoroPreviewJob =
            coroutineScope.launch {
                try {
                    if (!withContext(Dispatchers.IO) { kokoroBackend.prepare() }) {
                        Timber.tag(TAG).e("Kokoro preview prepare failed")
                        runOnMain {
                            if (token == previewToken) _previewState.value = State.Error
                        }
                        return@launch
                    }
                    val collected = mutableListOf<ShortArray>()
                    val success =
                        withContext(Dispatchers.IO) {
                            kokoroBackend.synthesizeStream(text, voice, speed) { samples ->
                                if (token != previewToken) {
                                    false
                                } else {
                                    collected.add(floatSamplesToShorts(samples))
                                    true
                                }
                            }
                        }
                    if (!success || collected.isEmpty()) {
                        runOnMain {
                            if (token == previewToken) _previewState.value = State.Error
                        }
                        return@launch
                    }
                    val total = collected.sumOf { it.size }
                    val all = ShortArray(total)
                    var copied = 0
                    collected.forEach { part ->
                        part.copyInto(all, copied)
                        copied += part.size
                    }
                    val sampleRate = withContext(Dispatchers.IO) { kokoroBackend.sampleRate() }
                    val track = createKokoroAudioTrack(sampleRate)
                    if (track == null) {
                        runOnMain {
                            if (token == previewToken) _previewState.value = State.Error
                        }
                        return@launch
                    }
                    val started =
                        runOnMainResult {
                            if (token != previewToken) {
                                runCatching { track.release() }
                                false
                            } else {
                                kokoroPreviewTrack = track
                                _previewState.value = State.Reading(1, 1)
                                runCatching { track.play() }.isSuccess
                            }
                        }
                    if (!started) {
                        runCatching { track.release() }
                        return@launch
                    }
                    withContext(Dispatchers.IO) {
                        var offset = 0
                        while (offset < all.size && token == previewToken) {
                            val written =
                                try {
                                    track.write(
                                        all,
                                        offset,
                                        minOf(4096, all.size - offset),
                                        AudioTrack.WRITE_BLOCKING,
                                    )
                                } catch (_: Throwable) {
                                    -1
                                }
                            if (written <= 0) break
                            offset += written
                        }
                        if (token == previewToken) {
                            val totalFrames = all.size.toLong()
                            val rate = kotlin.math.max(1, sampleRate)
                            val maxWaitMs = totalFrames * 1000L / rate + 3_000L
                            val deadline = System.currentTimeMillis() + maxWaitMs
                            while (
                                token == previewToken && System.currentTimeMillis() < deadline
                            ) {
                                val head =
                                    try {
                                        track.playbackHeadPosition.toLong() and 0xffffffffL
                                    } catch (_: Throwable) {
                                        totalFrames
                                    }
                                if (head >= totalFrames) break
                                try {
                                    Thread.sleep(30)
                                } catch (_: InterruptedException) {
                                    break
                                }
                            }
                        }
                    }
                    runOnMain {
                        if (token == previewToken) {
                            runCatching {
                                track.pause()
                                track.flush()
                                track.release()
                            }
                            kokoroPreviewTrack = null
                            _previewState.value = State.Idle
                        } else {
                            runCatching { track.release() }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (th: Throwable) {
                    Timber.tag(TAG).e(th, "Kokoro preview failed")
                    runOnMain {
                        if (token == previewToken) _previewState.value = State.Error
                    }
                }
            }
    }

    private fun onSettingsChanged(oldSettings: TtsSettings, newSettings: TtsSettings) {
        val oldKokoro =
            oldSettings.provider == TtsProvider.KOKORO && kokoroBackend.isAvailable
        val newKokoro =
            newSettings.provider == TtsProvider.KOKORO && kokoroBackend.isAvailable
        if (oldKokoro != newKokoro) {
            readRequestToken++
            stopKokoroPlayback(clearState = true)
            stopInternal()
            return
        }
        if (newKokoro) return
        val currentTts = tts ?: return
        if (oldSettings.enginePackage != newSettings.enginePackage) {
            stopInternal()
            initEngine(newSettings.enginePackage)
            return
        }
        if (!ttsReady) return
        if (oldSettings.voiceName != newSettings.voiceName) {
            configureForText(currentTts, newSettings, currentChunkText())
        }
        currentTts.setSpeechRate(
            newSettings.speechRate.coerceIn(
                TtsSettings.MIN_SPEECH_RATE,
                TtsSettings.MAX_SPEECH_RATE,
            )
        )
        currentTts.setPitch(
            newSettings.pitch.coerceIn(TtsSettings.MIN_PITCH, TtsSettings.MAX_PITCH)
        )
    }

    private fun initEngine(enginePackage: String) {
        val generation = ++engineGeneration
        tts?.let {
            runCatching { it.stop() }
            runCatching { it.shutdown() }
        }
        tts = null
        ttsReady = false
        boundEngine = enginePackage
        val listener =
            TextToSpeech.OnInitListener { status ->
                mainHandler.post { onEngineInitResult(generation, status) }
            }
        try {
            tts =
                if (enginePackage.isBlank()) {
                    TextToSpeech(context, listener)
                } else {
                    TextToSpeech(context, listener, enginePackage)
                }
        } catch (th: Throwable) {
            Timber.tag(TAG).e(th, "Unable to initialize TTS engine $enginePackage")
            onEngineInitResult(generation, TextToSpeech.ERROR)
        }
    }

    private fun onEngineInitResult(generation: Int, status: Int) {
        if (generation != engineGeneration) return
        val currentTts = tts
        if (status != TextToSpeech.SUCCESS || currentTts == null) {
            Timber.tag(TAG).e("TTS engine initialization failed: $status")
            runCatching { tts?.shutdown() }
            tts = null
            ttsReady = false
            boundEngine = null
            val hadPending = pendingStart || _stateFlow.value !is State.Idle
            pendingStart = false
            if (hadPending) {
                failSession()
            }
            return
        }
        ttsReady = true
        currentTts.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        currentTts.setOnUtteranceProgressListener(progressListener)
        configureForText(currentTts, settings, currentChunkText())
        if (pendingStart) {
            pendingStart = false
            beginSpeaking()
        }
    }

    private fun startSession(chunks: List<String>, title: String?) {
        cancelCurrentPlayback()
        sessionChunks = chunks
        currentIndex = 0
        paused = false
        _sessionTitle.value = title
        val currentSettings = settings
        if (tts == null || boundEngine != currentSettings.enginePackage) {
            pendingStart = true
            _stateFlow.value = State.Preparing
            initEngine(currentSettings.enginePackage)
        } else if (!ttsReady) {
            pendingStart = true
            _stateFlow.value = State.Preparing
        } else {
            _stateFlow.value = State.Preparing
            beginSpeaking()
        }
    }

    private fun beginSpeaking() {
        val currentTts = tts ?: return
        if (!ttsReady || sessionChunks.isEmpty()) return
        paused = false
        configureForText(currentTts, settings, sessionChunks.firstOrNull().orEmpty())
        startPlaybackService()
        speakChunk(currentIndex.coerceIn(0, sessionChunks.lastIndex))
    }

    private fun speakChunk(index: Int) {
        val currentTts = tts ?: return
        if (!ttsReady) return
        val chunk = sessionChunks.getOrNull(index)
        if (chunk == null) {
            finishSession()
            return
        }
        currentIndex = index
        val sequence = ++utteranceSequence
        val utteranceId = "$sessionToken:$sequence:$index"
        currentTts.setSpeechRate(
            settings.speechRate.coerceIn(
                TtsSettings.MIN_SPEECH_RATE,
                TtsSettings.MAX_SPEECH_RATE,
            )
        )
        currentTts.setPitch(
            settings.pitch.coerceIn(TtsSettings.MIN_PITCH, TtsSettings.MAX_PITCH)
        )
        val result = currentTts.speak(chunk, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        if (result == TextToSpeech.ERROR) {
            failSession()
        }
    }

    private fun finishSession() {
        sessionToken++
        utteranceSequence++
        sessionChunks = emptyList()
        currentIndex = 0
        paused = false
        pendingStart = false
        _sessionTitle.value = null
        _sessionOwnerId.value = null
        _stateFlow.value = State.Idle
    }

    private fun failSession() {
        sessionToken++
        utteranceSequence++
        sessionChunks = emptyList()
        currentIndex = 0
        paused = false
        pendingStart = false
        runCatching { tts?.stop() }
        _sessionTitle.value = null
        _sessionOwnerId.value = null
        _stateFlow.value = State.Error
    }

    private fun cancelCurrentPlayback() {
        sessionToken++
        utteranceSequence++
        sessionChunks = emptyList()
        currentIndex = 0
        paused = false
        pendingStart = false
        runCatching { tts?.stop() }
    }

    private fun stopInternal() {
        cancelCurrentPlayback()
        _sessionTitle.value = null
        _sessionOwnerId.value = null
        _stateFlow.value = State.Idle
    }

    private fun configureForText(
        target: TextToSpeech,
        currentSettings: TtsSettings,
        text: String,
    ) {
        val selectedVoice =
            currentSettings.voiceName
                .takeIf { it.isNotBlank() }
                ?.let { name ->
                    target.voices.orEmpty().firstOrNull { voice -> voice.name == name }
                }
        if (selectedVoice != null) {
            val result = target.setVoice(selectedVoice)
            if (result != TextToSpeech.SUCCESS) {
                Timber.tag(TAG).w("Unable to select voice ${selectedVoice.name}: $result")
            }
        } else if (text.isNotBlank() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val detectedLocale =
                context.detectLocaleFromText(text.take(500)).firstOrNull()?.locale
            if (detectedLocale != null) {
                target.language = detectedLocale
            }
        }
        target.setSpeechRate(
            currentSettings.speechRate.coerceIn(
                TtsSettings.MIN_SPEECH_RATE,
                TtsSettings.MAX_SPEECH_RATE,
            )
        )
        target.setPitch(
            currentSettings.pitch.coerceIn(TtsSettings.MIN_PITCH, TtsSettings.MAX_PITCH)
        )
    }

    private fun currentChunkText(): String =
        sessionChunks.getOrNull(currentIndex) ?: sessionChunks.firstOrNull().orEmpty()

    private fun parseUtteranceId(utteranceId: String?): Triple<Int, Int, Int>? {
        val parts = utteranceId?.split(':') ?: return null
        if (parts.size != 3) return null
        val token = parts[0].toIntOrNull() ?: return null
        val sequence = parts[1].toIntOrNull() ?: return null
        val index = parts[2].toIntOrNull() ?: return null
        return Triple(token, sequence, index)
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private fun <T> runOnMainResult(block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return block()
        }
        val latch = java.util.concurrent.CountDownLatch(1)
        var result: Any? = null
        mainHandler.post {
            result = block()
            latch.countDown()
        }
        latch.await(5, TimeUnit.SECONDS)
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun startPlaybackService() {
        runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, TtsPlaybackService::class.java)
                        .setAction(TtsPlaybackService.ACTION_START),
                )
            }
            .onFailure { Timber.tag(TAG).e(it, "Unable to start TTS playback service") }
    }

    sealed interface State {
        data object Idle : State

        data object Preparing : State

        data class Reading(val current: Int, val total: Int) : State {
            val progress: Float
                get() = if (total <= 0) 0f else current.toFloat() / total
        }

        data class Paused(val current: Int, val total: Int) : State {
            val progress: Float
                get() = if (total <= 0) 0f else current.toFloat() / total
        }

        data object Error : State
    }

    private companion object {
        const val TAG = "TextToSpeechManager"
    }
}

@RequiresApi(Build.VERSION_CODES.Q)
private fun Context.detectLocaleFromText(
    text: CharSequence,
    minConfidence: Float = 80.0f,
): Sequence<LocaleWithConfidence> {
    val textClassificationManager =
        getSystemService<TextClassificationManager>() ?: return emptySequence()
    val textClassifier = textClassificationManager.textClassifier

    val textRequest = TextLanguage.Request.Builder(text).build()
    val detectedLanguage = textClassifier.detectLanguage(textRequest)

    return sequence {
        for (i in 0 until detectedLanguage.localeHypothesisCount) {
            val localeDetected = detectedLanguage.getLocale(i)
            val confidence = detectedLanguage.getConfidenceScore(localeDetected) * 100.0f
            if (confidence >= minConfidence) {
                yield(
                    LocaleWithConfidence(
                        locale = localeDetected.toLocale(),
                        confidence = confidence,
                    ),
                )
            }
        }
    }
}

data class LocaleWithConfidence(
    val locale: Locale,
    val confidence: Float,
)
