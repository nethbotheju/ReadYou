package me.ash.reader.infrastructure.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import me.ash.reader.domain.service.AiDigestScheduler

@AndroidEntryPoint
class AiDigestAlarmReceiver : BroadcastReceiver() {
    @Inject lateinit var scheduler: AiDigestScheduler

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == AiDigestScheduler.ACTION_ALARM) {
            scheduler.onAlarmFired()
        }
    }
}
