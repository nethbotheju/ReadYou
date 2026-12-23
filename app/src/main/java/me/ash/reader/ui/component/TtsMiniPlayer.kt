package me.ash.reader.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.ash.reader.R
import me.ash.reader.infrastructure.android.TextToSpeechManager
import me.ash.reader.ui.ext.collectAsStateValue

@Composable
fun TtsMiniPlayer(
    modifier: Modifier = Modifier,
    textToSpeechManager: TextToSpeechManager,
) {
    val state = textToSpeechManager.stateFlow.collectAsStateValue()
    val title = textToSpeechManager.sessionTitle.collectAsStateValue()
    val isPreparing = state is TextToSpeechManager.State.Preparing
    val isReading = state is TextToSpeechManager.State.Reading
    val isPaused = state is TextToSpeechManager.State.Paused
    val active = isPreparing || isReading || isPaused
    val progress =
        when (state) {
            is TextToSpeechManager.State.Reading -> state.progress
            is TextToSpeechManager.State.Paused -> state.progress
            else -> 0f
        }
    val statusText =
        when {
            isPreparing -> stringResource(R.string.tts_notification_preparing)
            isPaused -> stringResource(R.string.tts_notification_paused)
            else -> stringResource(R.string.tts_notification_reading)
        }

    AnimatedVisibility(
        visible = active,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
        modifier = modifier,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 2.dp,
            shape = MaterialTheme.shapes.large,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isPreparing) {
                        Spacer(modifier = Modifier.size(40.dp))
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(modifier = Modifier.size(12.dp))
                    } else {
                        IconButton(
                            modifier = Modifier.size(40.dp),
                            onClick = {
                                if (isPaused) textToSpeechManager.resume()
                                else if (isReading) textToSpeechManager.pause()
                            },
                        ) {
                            Icon(
                                imageVector =
                                    if (isPaused) Icons.Rounded.PlayArrow
                                    else Icons.Rounded.Pause,
                                contentDescription =
                                    stringResource(
                                        if (isPaused) R.string.tts_resume else R.string.tts_pause
                                    ),
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title?.takeIf { it.isNotBlank() }
                                ?: stringResource(R.string.read_aloud),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    IconButton(
                        modifier = Modifier.size(40.dp),
                        onClick = { textToSpeechManager.stop() },
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.tts_stop),
                        )
                    }
                }
                if (isPreparing) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                    )
                }
            }
        }
    }
}
