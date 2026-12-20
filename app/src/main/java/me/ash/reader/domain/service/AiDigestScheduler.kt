package me.ash.reader.domain.service

import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AiDigestScheduler
@Inject
constructor(
    private val workManager: WorkManager,
    private val aiSettingsRepository: AiSettingsRepository,
) {
    fun ensureScheduled() {
        val settings = aiSettingsRepository.settings.value
        if (!settings.digestEnabled) return
        enqueue(settings.digestTimeMinutes, ExistingPeriodicWorkPolicy.KEEP)
    }

    fun reschedule() {
        val settings = aiSettingsRepository.settings.value
        if (!settings.digestEnabled) {
            workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
            return
        }
        enqueue(settings.digestTimeMinutes, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE)
    }

    private fun enqueue(timeMinutes: Int, policy: ExistingPeriodicWorkPolicy) {
        val request =
            PeriodicWorkRequestBuilder<AiDigestWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(initialDelayMillis(timeMinutes), TimeUnit.MILLISECONDS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag(TAG)
                .build()
        workManager.enqueueUniquePeriodicWork(UNIQUE_WORK_NAME, policy, request)
    }

    companion object {
        const val UNIQUE_WORK_NAME = "AI_DIGEST_WORK"
        const val TAG = "AI_DIGEST"

        internal fun initialDelayMillis(
            timeMinutes: Int,
            now: Long = System.currentTimeMillis(),
            timeZone: TimeZone = TimeZone.getDefault(),
        ): Long {
            val minutes = timeMinutes.coerceIn(0, 24 * 60 - 1)
            val calendar =
                Calendar.getInstance(timeZone).apply {
                    timeInMillis = now
                    set(Calendar.HOUR_OF_DAY, minutes / 60)
                    set(Calendar.MINUTE, minutes % 60)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
            if (calendar.timeInMillis <= now) {
                calendar.add(Calendar.DAY_OF_YEAR, 1)
            }
            return calendar.timeInMillis - now
        }
    }
}
