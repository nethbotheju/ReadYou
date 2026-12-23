package me.ash.reader.ui.page.home.reading.tts

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import me.ash.reader.R
import me.ash.reader.infrastructure.android.TextToSpeechManager
import me.ash.reader.ui.motion.Direction
import me.ash.reader.ui.motion.sharedYAxisTransitionSlow

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TtsButton(
    modifier: Modifier = Modifier,
    onClick: (TextToSpeechManager.State) -> Unit,
    onStop: () -> Unit = {},
    state: TextToSpeechManager.State
) {
    val context = LocalContext.current
    val hapticFeedback = LocalHapticFeedback.current
    val motionScheme = MaterialTheme.motionScheme
    AnimatedContent(
        targetState = state,
        contentKey = {
            it is TextToSpeechManager.State.Reading ||
                it is TextToSpeechManager.State.Paused ||
                it is TextToSpeechManager.State.Preparing
        },
        transitionSpec = {
            sharedYAxisTransitionSlow(
                direction = if (targetState is TextToSpeechManager.State.Reading || targetState is TextToSpeechManager.State.Paused || targetState is TextToSpeechManager.State.Preparing) Direction.Forward else Direction.Backward,
                motionScheme = motionScheme
            )
        }) { state ->
        when (state) {
            TextToSpeechManager.State.Preparing -> {
                val preparingDescription = stringResource(R.string.tts_notification_preparing)
                Box(
                    modifier = modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .combinedClickable(
                            onClick = {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                                onClick(state)
                            },
                            onLongClick = {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                                onStop()
                            },
                        )
                        .semantics { contentDescription = preparingDescription },
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.dp,
                    )
                }
            }

            is TextToSpeechManager.State.Reading,
            is TextToSpeechManager.State.Paused -> {
                val paused = state is TextToSpeechManager.State.Paused
                val progress =
                    when (state) {
                        is TextToSpeechManager.State.Reading -> state.progress
                        is TextToSpeechManager.State.Paused -> state.progress
                        else -> 0f
                    }
                Box(
                    modifier = modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .combinedClickable(
                            onClick = {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                                onClick(state)
                            },
                            onLongClick = {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                                onStop()
                            },
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    TtsProgressIndicator(
                        { progress },
                        modifier = Modifier
                    )
                    Icon(
                        if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        stringResource(if (paused) R.string.tts_resume else R.string.tts_pause),
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.tertiary
                    )
                }
            }

            else -> {
                Box(
                    modifier = modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .combinedClickable(onClick = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                            onClick(state)
                        }, onLongClick = {
                            try {
                                val intent = Intent().apply {
                                    action = "com.android.settings.TTS_SETTINGS"
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                }
                                context.startActivity(intent)
                            } catch (e: ActivityNotFoundException) {
                                Toast.makeText(
                                    context,
                                    "TTS settings screen not found.",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }), contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Outlined.Headphones,
                        stringResource(R.string.read_aloud),
                        tint = MaterialTheme.colorScheme.outline
                    )
                }
            }
        }
    }

}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TtsProgressIndicator(progress: (() -> Float), modifier: Modifier = Modifier) {

    val animatedProgress by animateFloatAsState(
        targetValue = progress(),
        animationSpec = ProgressIndicatorDefaults.ProgressAnimationSpec
    )
    CircularProgressIndicator(
        progress = { animatedProgress },
        modifier = modifier.size(24.dp),
        gapSize = 0.dp,
        strokeCap = StrokeCap.Butt,
        trackColor = MaterialTheme.colorScheme.outlineVariant,
        strokeWidth = 3.dp
    )
}

@Preview
@Composable
private fun Preview() {
    Column {
        TtsProgressIndicator({ .5f })
//        TtsButton(onClick = {}, state = TextToSpeechManager.State.Idle)
//        TtsButton(onClick = {}, state = TextToSpeechManager.State.Reading(2, 4))
        var state: TextToSpeechManager.State by remember { mutableStateOf(TextToSpeechManager.State.Idle) }
        TtsButton(onClick = {
            state = if (state == TextToSpeechManager.State.Idle) {
                TextToSpeechManager.State.Reading(2, 4)
            } else {
                TextToSpeechManager.State.Idle
            }
        }, state = state)
    }

}