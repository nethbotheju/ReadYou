package me.ash.reader.infrastructure.android

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.Html
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.ash.reader.R
import me.ash.reader.domain.service.TtsSettingsRepository
import me.ash.reader.domain.tts.TtsEngine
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
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _stateFlow = MutableStateFlow<State>(State.Idle)
    val stateFlow: StateFlow<State> = _stateFlow.asStateFlow()

    val state: State
        get() = stateFlow.value

    private val _sessionTitle = MutableStateFlow<String?>(null)
    val sessionTitle: StateFlow<String?> = _sessionTitle.asStateFlow()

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

    fun readHtml(htmlContent: String, title: String? = null) {
        val requestToken = ++readRequestToken
        runOnMain {
            if (requestToken != readRequestToken) return@runOnMain
            cancelCurrentPlayback()
            _sessionTitle.value = title
            _stateFlow.value = State.Preparing
        }
        coroutineScope.launch {
            val chunks =
                withContext(Dispatchers.Default) {
                    val plainText =
                        Html.fromHtml(htmlContent, Html.FROM_HTML_MODE_LEGACY).toString()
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
        runOnMain { stopInternal() }
    }

    fun preview(text: String = context.getString(R.string.tts_preview_sample)) {
        if (text.isBlank()) return
        runOnMain { startPreview(text) }
    }

    fun stopPreview() {
        previewToken++
        runOnMain {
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

    private fun onSettingsChanged(oldSettings: TtsSettings, newSettings: TtsSettings) {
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
        } else {
            _stateFlow.value = State.Reading(index + 1, sessionChunks.size)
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
