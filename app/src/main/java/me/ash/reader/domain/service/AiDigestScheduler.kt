package me.ash.reader.domain.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import me.ash.reader.infrastructure.android.AiDigestAlarmReceiver
import timber.log.Timber

@Singleton
class AiDigestScheduler
@Inject
constructor(
    @ApplicationContext private val context: Context,
    private val workManager: WorkManager,
    private val aiSettingsRepository: AiSettingsRepository,
) {
    private val alarmManager: AlarmManager =
        context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun ensureScheduled() {
        // Remove the legacy periodic work that drifted away from the chosen clock time.
        workManager.cancelUniqueWork(LEGACY_UNIQUE_WORK_NAME)
        val settings = aiSettingsRepository.settings.value
        if (!settings.digestEnabled) {
            cancelDigest()
            return
        }
        scheduleAlarm(settings.digestTimeMinutes)
    }

    fun reschedule() {
        cancelAlarm()
        val settings = aiSettingsRepository.settings.value
        if (!settings.digestEnabled) {
            cancelDigest()
            return
        }
        scheduleAlarm(settings.digestTimeMinutes)
    }

    fun onAlarmFired() {
        val settings = aiSettingsRepository.settings.value
        if (!settings.digestEnabled) {
            cancelDigest()
            return
        }
        scheduleAlarm(settings.digestTimeMinutes)
        enqueueDigestNow()
    }

    fun canScheduleExactAlarms(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()

    private fun cancelDigest() {
        cancelAlarm()
        workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
        workManager.cancelUniqueWork(LEGACY_UNIQUE_WORK_NAME)
    }

    private fun scheduleAlarm(timeMinutes: Int) {
        cancelAlarm()
        val triggerAt = nextTriggerMillis(timeMinutes)
        val pendingIntent = alarmPendingIntent()
        try {
            if (canScheduleExactAlarms()) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAt,
                    pendingIntent,
                )
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAt,
                    pendingIntent,
                )
            }
        } catch (th: SecurityException) {
            Timber.tag(TAG).w(th, "Exact alarm not permitted; falling back to inexact alarm")
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAt,
                pendingIntent,
            )
        }
    }

    private fun enqueueDigestNow() {
        val request =
            OneTimeWorkRequestBuilder<AiDigestWorker>()
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .addTag(TAG)
                .build()
        workManager.enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    private fun cancelAlarm() {
        alarmManager.cancel(alarmPendingIntent())
    }

    private fun alarmPendingIntent(): PendingIntent {
        val intent =
            Intent(context, AiDigestAlarmReceiver::class.java)
                .setAction(ACTION_ALARM)
        return PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val ACTION_ALARM = "me.ash.reader.action.AI_DIGEST_ALARM"
        const val TAG = "AI_DIGEST"
        const val UNIQUE_WORK_NAME = "AI_DIGEST_RUN"
        const val LEGACY_UNIQUE_WORK_NAME = "AI_DIGEST_WORK"
        private const val ALARM_REQUEST_CODE = 7301

        internal fun initialDelayMillis(
            timeMinutes: Int,
            now: Long = System.currentTimeMillis(),
            timeZone: TimeZone = TimeZone.getDefault(),
        ): Long {
            val triggerAt = nextTriggerMillis(timeMinutes, now, timeZone)
            return (triggerAt - now).coerceAtLeast(0L)
        }

        internal fun nextTriggerMillis(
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
            return calendar.timeInMillis
        }
    }
}
