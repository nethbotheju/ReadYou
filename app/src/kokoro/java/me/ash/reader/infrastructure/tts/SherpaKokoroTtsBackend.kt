package me.ash.reader.infrastructure.tts

import android.content.Context
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.ash.reader.domain.tts.KokoroModelState
import me.ash.reader.domain.tts.KokoroTtsBackend
import me.ash.reader.domain.tts.KokoroVoice
import me.ash.reader.infrastructure.di.ApplicationScope
import timber.log.Timber

@Singleton
class SherpaKokoroTtsBackend
@Inject
constructor(
    @ApplicationContext private val context: Context,
    private val workManager: WorkManager,
    @ApplicationScope private val applicationScope: CoroutineScope,
) : KokoroTtsBackend {

    private val modelDir = File(context.filesDir, MODEL_DIR)
    private val installed = MutableStateFlow(isModelInstalled())
    private val workInfos = workManager.getWorkInfosForUniqueWorkFlow(WORK_NAME)

    private val engineLock = Any()
    private var tts: OfflineTts? = null
    private var loadedSampleRate = 24000
    @Volatile private var cancelRequested = false

    override val isAvailable: Boolean = true

    override val voices: List<KokoroVoice> = KOKORO_VOICES

    override val modelState: StateFlow<KokoroModelState> =
        combine(installed, workInfos) { isInstalled, infos ->
                if (isInstalled) {
                    KokoroModelState.Ready
                } else {
                    val info = infos.lastOrNull()
                    when (info?.state) {
                        WorkInfo.State.ENQUEUED,
                        WorkInfo.State.BLOCKED -> KokoroModelState.Downloading(0)
                        WorkInfo.State.RUNNING -> {
                            when (info.progress.getString("stage")) {
                                "extracting" -> KokoroModelState.Extracting
                                else ->
                                    KokoroModelState.Downloading(
                                        info.progress.getInt("progress", -1).takeIf { it >= 0 }
                                    )
                            }
                        }
                        WorkInfo.State.FAILED ->
                            KokoroModelState.Error(
                                info.outputData.getString("error") ?: "Download failed"
                            )
                        WorkInfo.State.SUCCEEDED ->
                            if (isModelInstalled()) KokoroModelState.Ready
                            else KokoroModelState.NotDownloaded
                        WorkInfo.State.CANCELLED,
                        null -> KokoroModelState.NotDownloaded
                    }
                }
            }
            .stateIn(
                applicationScope,
                SharingStarted.Eagerly,
                if (isModelInstalled()) KokoroModelState.Ready else KokoroModelState.NotDownloaded,
            )

    init {
        applicationScope.launch {
            workInfos.collect { infos ->
                val info = infos.lastOrNull() ?: return@collect
                if (info.state == WorkInfo.State.SUCCEEDED) {
                    installed.value = isModelInstalled()
                } else if (info.state == WorkInfo.State.RUNNING && isModelInstalled()) {
                    installed.value = true
                }
            }
        }
    }

    override fun startModelDownload() {
        val request =
            OneTimeWorkRequestBuilder<KokoroModelDownloadWorker>()
                .setConstraints(
                    androidx.work.Constraints.Builder()
                        .setRequiredNetworkType(androidx.work.NetworkType.CONNECTED)
                        .build()
                )
                .build()
        workManager.enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    override fun cancelModelDownload() {
        workManager.cancelUniqueWork(WORK_NAME)
    }

    override fun deleteModel() {
        workManager.cancelUniqueWork(WORK_NAME)
        synchronized(engineLock) {
            runCatching { tts?.release() }
            tts = null
        }
        modelDir.deleteRecursively()
        installed.value = false
    }

    override suspend fun prepare(): Boolean =
        withContext(Dispatchers.IO) {
            synchronized(engineLock) {
                if (tts != null) return@synchronized true
                if (!isModelInstalled()) return@synchronized false
                val loaded = loadEngine()
                if (loaded != null) {
                    tts = loaded
                    loadedSampleRate = runCatching { loaded.sampleRate() }.getOrDefault(24000)
                    true
                } else {
                    false
                }
            }
        }

    override fun sampleRate(): Int = loadedSampleRate

    override fun synthesizeStream(
        text: String,
        voiceId: String,
        speed: Float,
        onSamples: (FloatArray) -> Boolean,
    ): Boolean {
        val speakerId = voices.firstOrNull { it.id == voiceId }?.speakerId ?: 3
        synchronized(engineLock) {
            val engine = tts ?: return false
            cancelRequested = false
            var emitted = false
            var continueGeneration = true
            val callback =
                KokoroStreamCallback { samples ->
                    if (cancelRequested || samples.isEmpty()) {
                        continueGeneration = false
                        false
                    } else {
                        emitted = true
                        val keepGoing = onSamples(samples)
                        if (!keepGoing) {
                            continueGeneration = false
                            false
                        } else {
                            true
                        }
                    }
                }
            return try {
                engine.generateWithCallback(
                    text = text,
                    sid = speakerId,
                    speed = speed.coerceIn(0.5f, 2.0f),
                    callback = callback,
                )
                emitted && continueGeneration
            } catch (th: Throwable) {
                Timber.tag(TAG).e(th, "Kokoro synthesis failed")
                false
            }
        }
    }

    override fun cancel() {
        cancelRequested = true
    }

    private fun loadEngine(): OfflineTts? {
        val espeakDir = File(modelDir, "espeak-ng-data")
        val lexicon = File(modelDir, "lexicon-us-en.txt")
        val numThreads =
            Runtime.getRuntime()
                .availableProcessors()
                .coerceIn(2, 6)
        val providers = listOf("xnnpack", "cpu")
        for (provider in providers) {
            var candidate: OfflineTts? = null
            try {
                val kokoro =
                    OfflineTtsKokoroModelConfig().apply {
                        model = File(modelDir, "model.onnx").absolutePath
                        voices = File(modelDir, "voices.bin").absolutePath
                        tokens = File(modelDir, "tokens.txt").absolutePath
                        dataDir = espeakDir.absolutePath
                        this.lexicon =
                            lexicon.takeIf { it.isFile }?.absolutePath ?: ""
                        lang = "en-us"
                    }
                val modelConfig =
                    OfflineTtsModelConfig().apply {
                        this.kokoro = kokoro
                        this.numThreads = numThreads
                        debug = false
                        this.provider = provider
                    }
                val config =
                    OfflineTtsConfig().apply {
                        model = modelConfig
                        maxNumSentences = 1
                        silenceScale = 0.2f
                    }
                candidate = OfflineTts(null, config)
                val test = candidate.generate("...", 3, 1.0f)
                if (test != null && test.samples.isNotEmpty()) {
                    Timber.tag(TAG).i("Loaded Kokoro with provider=$provider threads=$numThreads")
                    return candidate
                }
                runCatching { candidate.release() }
            } catch (th: Throwable) {
                Timber.tag(TAG).e(th, "Kokoro load failed with provider=$provider")
                runCatching { candidate?.release() }
            }
        }
        return null
    }

    private fun isModelInstalled(): Boolean {
        return listOf(
                "model.onnx",
                "tokens.txt",
                "voices.bin",
                "lexicon-us-en.txt",
                "espeak-ng-data/en_dict",
            )
            .all { File(modelDir, it).isFile }
    }

    companion object {
        const val MODEL_DIR = "kokoro-multi-lang-v1_0"
        const val WORK_NAME = "kokoro_model_download"
        const val MODEL_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-multi-lang-v1_0.tar.bz2"
        const val MODEL_SHA256 =
            "60703707bc05ccd48d60e1eb723f38b07d6e474795a0b6a588d7220400e0f7a4"
        private const val TAG = "SherpaKokoroBackend"

        val KOKORO_VOICES: List<KokoroVoice> =
            listOf(
                KokoroVoice("af_alloy", "Alloy", "English (US)", "Female", 0),
                KokoroVoice("af_aoede", "Aoede", "English (US)", "Female", 1),
                KokoroVoice("af_bella", "Bella", "English (US)", "Female", 2),
                KokoroVoice("af_heart", "Heart", "English (US)", "Female", 3),
                KokoroVoice("af_jessica", "Jessica", "English (US)", "Female", 4),
                KokoroVoice("af_kore", "Kore", "English (US)", "Female", 5),
                KokoroVoice("af_nicole", "Nicole", "English (US)", "Female", 6),
                KokoroVoice("af_nova", "Nova", "English (US)", "Female", 7),
                KokoroVoice("af_river", "River", "English (US)", "Female", 8),
                KokoroVoice("af_sarah", "Sarah", "English (US)", "Female", 9),
                KokoroVoice("af_sky", "Sky", "English (US)", "Female", 10),
                KokoroVoice("am_adam", "Adam", "English (US)", "Male", 11),
                KokoroVoice("am_echo", "Echo", "English (US)", "Male", 12),
                KokoroVoice("am_eric", "Eric", "English (US)", "Male", 13),
                KokoroVoice("am_fenrir", "Fenrir", "English (US)", "Male", 14),
                KokoroVoice("am_liam", "Liam", "English (US)", "Male", 15),
                KokoroVoice("am_michael", "Michael", "English (US)", "Male", 16),
                KokoroVoice("am_onyx", "Onyx", "English (US)", "Male", 17),
                KokoroVoice("am_puck", "Puck", "English (US)", "Male", 18),
                KokoroVoice("am_santa", "Santa", "English (US)", "Male", 19),
                KokoroVoice("bf_alice", "Alice", "English (UK)", "Female", 20),
                KokoroVoice("bf_emma", "Emma", "English (UK)", "Female", 21),
                KokoroVoice("bf_isabella", "Isabella", "English (UK)", "Female", 22),
                KokoroVoice("bf_lily", "Lily", "English (UK)", "Female", 23),
                KokoroVoice("bm_daniel", "Daniel", "English (UK)", "Male", 24),
                KokoroVoice("bm_fable", "Fable", "English (UK)", "Male", 25),
                KokoroVoice("bm_george", "George", "English (UK)", "Male", 26),
                KokoroVoice("bm_lewis", "Lewis", "English (UK)", "Male", 27),
                KokoroVoice("ef_dora", "Dora", "Spanish", "Female", 28),
                KokoroVoice("em_alex", "Alex", "Spanish", "Male", 29),
                KokoroVoice("ff_siwis", "Siwis", "French", "Female", 30),
                KokoroVoice("hf_alpha", "Alpha", "Hindi", "Female", 31),
                KokoroVoice("hf_beta", "Beta", "Hindi", "Female", 32),
                KokoroVoice("hm_omega", "Omega", "Hindi", "Male", 33),
                KokoroVoice("hm_psi", "Psi", "Hindi", "Male", 34),
                KokoroVoice("if_sara", "Sara", "Italian", "Female", 35),
                KokoroVoice("im_nicola", "Nicola", "Italian", "Male", 36),
                KokoroVoice("jf_alpha", "Alpha", "Japanese", "Female", 37),
                KokoroVoice("jf_gongitsune", "Gongitsune", "Japanese", "Female", 38),
                KokoroVoice("jf_nezumi", "Nezumi", "Japanese", "Female", 39),
                KokoroVoice("jf_tebukuro", "Tebukuro", "Japanese", "Female", 40),
                KokoroVoice("jm_kumo", "Kumo", "Japanese", "Male", 41),
                KokoroVoice("pf_dora", "Dora", "Portuguese", "Female", 42),
                KokoroVoice("pm_alex", "Alex", "Portuguese", "Male", 43),
                KokoroVoice("pm_santa", "Santa", "Portuguese", "Male", 44),
                KokoroVoice("zf_xiaobei", "Xiaobei", "Chinese", "Female", 45),
                KokoroVoice("zf_xiaoni", "Xiaoni", "Chinese", "Female", 46),
                KokoroVoice("zf_xiaoxiao", "Xiaoxiao", "Chinese", "Female", 47),
                KokoroVoice("zf_xiaoyi", "Xiaoyi", "Chinese", "Female", 48),
                KokoroVoice("zm_yunjian", "Yunjian", "Chinese", "Male", 49),
                KokoroVoice("zm_yunxi", "Yunxi", "Chinese", "Male", 50),
                KokoroVoice("zm_yunxia", "Yunxia", "Chinese", "Male", 51),
                KokoroVoice("zm_yunyang", "Yunyang", "Chinese", "Male", 52),
            )
    }
}
