package com.control.os.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.control.os.core.AssistantState
import kotlin.math.PI
import kotlin.math.sin

/**
 * Central Intelligent CONTROL Frosted-Glass Orb.
 * Reacts smoothly at 60-120 FPS to AssistantState and live audio amplitude using spring physics.
 */
@Composable
fun ControlOrb(
    state: AssistantState,
    audioAmplitude: Float,
    size: Dp = 188.dp,
    onTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val infinite = rememberInfiniteTransition(label = "orb_pulse")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orb_phase"
    )

    val targetScale = when (state) {
        AssistantState.IDLE -> 1.0f
        AssistantState.LISTENING -> 1.06f + audioAmplitude * 0.14f
        AssistantState.UNDERSTANDING -> 1.04f
        AssistantState.SPEAKING -> 1.05f + audioAmplitude * 0.12f
        AssistantState.EXECUTING -> 1.08f
        AssistantState.MULTITASKING -> 1.11f
        AssistantState.COMPLETED -> 1.03f
        AssistantState.ERROR -> 0.96f
    }

    val animatedScale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "orb_scale"
    )

    val coreAccent = when (state) {
        AssistantState.IDLE -> Color(0xFFB8C6DB)
        AssistantState.LISTENING -> Color(0xFFE6F0FF)
        AssistantState.UNDERSTANDING -> Color(0xFFC9D9FF)
        AssistantState.SPEAKING -> Color(0xFFD8E8FF)
        AssistantState.EXECUTING, AssistantState.MULTITASKING -> Color(0xFF9ED8FF)
        AssistantState.COMPLETED -> GlassPalette.AccentSuccess
        AssistantState.ERROR -> GlassPalette.AccentDanger
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTap
            )
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val baseR = (this.size.minDimension * 0.34f) * animatedScale
            val breath = sin(phase) * 4.5f

            // Outer translucent atmospheric halo
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        coreAccent.copy(alpha = 0.24f + audioAmplitude * 0.16f),
                        coreAccent.copy(alpha = 0.06f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = baseR * 1.65f + breath
                ),
                radius = baseR * 1.65f + breath,
                center = center
            )

            // Secondary harmonic glass ring
            drawCircle(
                color = coreAccent.copy(alpha = 0.28f),
                radius = baseR * 1.24f + sin(phase * 1.5f) * (3f + audioAmplitude * 12f),
                center = center,
                style = Stroke(width = 1.5f)
            )

            // Frosted Glass Sphere Core
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.42f),
                        coreAccent.copy(alpha = 0.22f),
                        Color(0xFF0E131D).copy(alpha = 0.86f)
                    ),
                    center = Offset(center.x - baseR * 0.28f, center.y - baseR * 0.28f),
                    radius = baseR * 1.15f
                ),
                radius = baseR,
                center = center
            )

            // Luminous rim specular border
            drawCircle(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.65f),
                        coreAccent.copy(alpha = 0.20f),
                        Color.White.copy(alpha = 0.12f)
                    ),
                    start = Offset(center.x, center.y - baseR),
                    end = Offset(center.x, center.y + baseR)
                ),
                radius = baseR,
                center = center,
                style = Stroke(width = 2.2f)
            )

            // Inner core dot
            drawCircle(
                color = Color.White.copy(alpha = 0.85f),
                radius = (baseR * 0.12f) + audioAmplitude * 8f,
                center = center
            )
        }
    }
}

/**
 * Reactive audio-synchronized waveform bars beneath the CONTROL Orb.
 */
@Composable
fun VoiceWaveform(
    amplitude: Float,
    active: Boolean,
    barCount: Int = 21,
    modifier: Modifier = Modifier
) {
    val infinite = rememberInfiniteTransition(label = "wave")
    val tick by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Restart),
        label = "wave_tick"
    )

    Row(
        modifier = modifier.fillMaxWidth().height(34.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val mid = barCount / 2f
        for (i in 0 until barCount) {
            val dist = kotlin.math.abs(i - mid) / mid
            val envelope = (1f - dist * 0.72f).coerceAtLeast(0.15f)
            val wave = if (active) {
                val osc = (sin(tick + i * 0.55f) * 0.5f + 0.5f)
                (0.18f + (amplitude * 0.82f + 0.15f) * osc * envelope).coerceIn(0.12f, 1f)
            } else {
                0.12f * envelope
            }
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height((30f * wave).dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        if (active) GlassPalette.LuminousIce.copy(alpha = 0.85f)
                        else GlassPalette.SilverMuted.copy(alpha = 0.35f)
                    )
            )
        }
    }
}
