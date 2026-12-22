package me.ash.reader.infrastructure.android

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import me.ash.reader.R
import timber.log.Timber

@AndroidEntryPoint
class TtsPlaybackService : Service() {
    @Inject lateinit var manager: TextToSpeechManager

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observing = false
    private var inForeground = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> manager.pause()
            ACTION_RESUME -> manager.resume()
            ACTION_STOP -> manager.stop()
            ACTION_START -> {
                if (!observing) {
                    observing = true
                    promoteToForeground(manager.state, manager.sessionTitle.value)
                    startObserving()
                }
            }
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        if (
            observing &&
                manager.state !is TextToSpeechManager.State.Idle &&
                manager.state !is TextToSpeechManager.State.Error
        ) {
            manager.stop()
        }
        super.onDestroy()
    }

    private fun startObserving() {
        scope.launch {
            combine(manager.stateFlow, manager.sessionTitle) { state, title -> state to title }
                .collect { (state, title) ->
                    when (state) {
                        is TextToSpeechManager.State.Idle,
                        is TextToSpeechManager.State.Error -> {
                            if (inForeground) {
                                stopForeground(STOP_FOREGROUND_REMOVE)
                                inForeground = false
                            }
                            stopSelf()
                        }
                        else -> {
                            val notification = buildNotification(state, title)
                            if (!inForeground) {
                                promoteToForeground(state, title)
                            } else {
                                runCatching {
                                    NotificationManagerCompat.from(this@TtsPlaybackService)
                                        .notify(NOTIFICATION_ID, notification)
                                }
                                    .onFailure {
                                        Timber.tag(TAG).e(it, "Unable to update TTS notification")
                                    }
                            }
                        }
                    }
                }
        }
    }

    private fun promoteToForeground(state: TextToSpeechManager.State, title: String?) {
        val notification = buildNotification(state, title)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        inForeground = true
    }

    private fun buildNotification(
        state: TextToSpeechManager.State,
        title: String?,
    ): android.app.Notification {
        val contentIntent =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val isPaused = state is TextToSpeechManager.State.Paused
        val isActive =
            state is TextToSpeechManager.State.Reading ||
                state is TextToSpeechManager.State.Paused ||
                state is TextToSpeechManager.State.Preparing
        val stateText =
            when (state) {
                is TextToSpeechManager.State.Paused -> getString(R.string.tts_notification_paused)
                is TextToSpeechManager.State.Preparing ->
                    getString(R.string.tts_notification_preparing)
                else -> getString(R.string.tts_notification_reading)
            }
        val builder =
            NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title?.takeIf { it.isNotBlank() } ?: getString(R.string.read_aloud))
                .setContentText(stateText)
                .setContentIntent(contentIntent)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setOngoing(isActive)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        if (isActive) {
            if (isPaused) {
                builder.addAction(
                    R.drawable.ic_tts_play,
                    getString(R.string.tts_resume),
                    actionIntent(ACTION_RESUME, REQUEST_RESUME),
                )
            } else {
                builder.addAction(
                    R.drawable.ic_tts_pause,
                    getString(R.string.tts_pause),
                    actionIntent(ACTION_PAUSE, REQUEST_PAUSE),
                )
            }
            builder.addAction(
                R.drawable.ic_tts_stop,
                getString(R.string.tts_stop),
                actionIntent(ACTION_STOP, REQUEST_STOP),
            )
        }
        return builder.build()
    }

    private fun actionIntent(action: String, requestCode: Int): PendingIntent =
        PendingIntent.getService(
            this,
            requestCode,
            Intent(this, TtsPlaybackService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun createNotificationChannel() {
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.tts_notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            )
                .apply {
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(false)
                }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        const val ACTION_START = "me.ash.reader.action.TTS_START"
        const val ACTION_PAUSE = "me.ash.reader.action.TTS_PAUSE"
        const val ACTION_RESUME = "me.ash.reader.action.TTS_RESUME"
        const val ACTION_STOP = "me.ash.reader.action.TTS_STOP"

        private const val CHANNEL_ID = "tts_playback"
        private const val NOTIFICATION_ID = 1201
        private const val REQUEST_PAUSE = 1211
        private const val REQUEST_RESUME = 1212
        private const val REQUEST_STOP = 1213
        private const val TAG = "TtsPlaybackService"
    }
}
