package me.ash.reader.domain.service

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import timber.log.Timber

@HiltWorker
class AiDigestWorker
@AssistedInject
constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val aiSettingsRepository: AiSettingsRepository,
    private val aiDigestGenerator: AiDigestGenerator,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!aiSettingsRepository.settings.value.digestEnabled) {
            return Result.success()
        }
        return aiDigestGenerator
            .generate()
            .fold(
                onSuccess = { outcome ->
                    when (outcome) {
                        is AiDigestGeneration.Created -> Result.success()
                        is AiDigestGeneration.NoArticles -> {
                            Timber.tag("AiDigest").i(outcome.reason)
                            Result.success()
                        }
                    }
                },
                onFailure = { error ->
                    Timber.tag("AiDigest").w(error, "Daily digest generation failed")
                    if (runAttemptCount < 2) Result.retry() else Result.success()
                },
            )
    }
}
