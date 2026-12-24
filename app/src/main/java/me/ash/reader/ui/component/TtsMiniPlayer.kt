package me.ash.reader.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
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
    onOpenOwner: (() -> Unit)? = null,
) {
    val state = textToSpeechManager.stateFlow.collectAsStateValue()
    val title = textToSpeechManager.sessionTitle.collectAsStateValue()
    val isPreparing = state is TextToSpeechManager.State.Preparing
    val isReading = state is TextToSpeechManager.State.Reading
    val isPaused = state is TextToSpeechManager.State.Paused
    if (!isPreparing && !isReading && !isPaused) return
    val progress =
        when (state) {
            is TextToSpeechManager.State.Reading -> state.progress
            is TextToSpeechManager.State.Paused -> state.progress
            else -> 0f
        }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth().statusBarsPadding()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isPreparing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        IconButton(
                            modifier = Modifier.size(48.dp),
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
                }
                Box(
                    modifier =
                        Modifier.weight(1f)
                            .height(48.dp)
                            .clickable(enabled = onOpenOwner != null) {
                                onOpenOwner?.invoke()
                            }
                            .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = title.orEmpty(),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    modifier = Modifier.size(48.dp),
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
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.outlineVariant,
                )
            }
        }
    }
}
