package com.winlator.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

// Frost palette anchors (see Color.kt): icy cyan accent, pale ice text and
// the muted blue-grey used for secondary frost tones on every preset.
private val FrostCyan = Color(0xFF55C8F5)
private val FrostIce = Color(0xFFE7F1F8)
private val FrostPaleIce = Color(0xFFA8BAC9)
private val FrostMint = Color(0xFF8FE3C0)
private val WarmLight = Color(0xFFFFD98A)

/**
 * Set to true by the outermost [WinlatorTheme] so nested themes (dialog
 * windows inside fragments, wizard pages, ...) do not stack extra copies
 * of the decoration on top of each other.
 */
val LocalChristmasOverlayPlaced = compositionLocalOf { false }

/**
 * Frost Christmas decoration for Compose surfaces: falling snow plus a
 * garland of glowing lights strung along the top edge. Draw-only — it
 * installs no pointer input, so touches fall through to the UI below.
 * Only ever composed while [ChristmasSeason] is active.
 */
@Composable
fun ChristmasDecorationOverlay(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "christmas_snow")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 24000, easing = LinearEasing)),
        label = "christmas_snow_progress",
    )
    Canvas(modifier = modifier) {
        drawChristmasGarland(size.width, progress)
        drawChristmasSnow(size.width, size.height, progress)
    }
}

internal const val CHRISTMAS_SNOW_FLAKES = 90

internal fun DrawScope.drawChristmasGarland(width: Float, progress: Float) {
    if (width <= 0f) return
    val segmentWidth = size.width / 7f
    val sag = 34.dp.toPx()
    for (segment in 0 until 7) {
        val startX = segment * segmentWidth
        val endX = startX + segmentWidth
        val path = Path()
        path.moveTo(startX, 0f)
        path.quadraticBezierTo((startX + endX) / 2f, sag * 2f, endX, 0f)
        drawPath(
            path = path,
            color = FrostPaleIce.copy(alpha = 0.55f),
            style = Stroke(width = 2.5f, cap = StrokeCap.Round),
        )
        val bulbs = 5
        for (i in 1..bulbs) {
            val t = i / (bulbs + 1f)
            // Point on the quadratic curve start(0,0) control(mid,sag*2) end(seg,0).
            val x = (1f - t) * (1f - t) * startX + 2f * (1f - t) * t * (startX + endX) / 2f + t * t * endX
            val y = 2f * (1f - t) * t * sag * 2f
            val bulbColor = when ((segment * bulbs + i) % 4) {
                0 -> FrostCyan
                1 -> FrostIce
                2 -> FrostMint
                else -> WarmLight
            }
            val twinkle = 0.75f + 0.25f * sin(progress * 12.56f + (segment * bulbs + i) * 1.7f)
            drawCircle(color = bulbColor.copy(alpha = 0.22f * twinkle), radius = 11f, center = Offset(x, y + 5f))
            drawCircle(color = bulbColor.copy(alpha = 0.95f * twinkle), radius = 4.5f, center = Offset(x, y + 5f))
        }
    }
}

internal fun DrawScope.drawChristmasSnow(width: Float, height: Float, progress: Float) {
    if (width <= 0f || height <= 0f) return
    for (i in 0 until CHRISTMAS_SNOW_FLAKES) {
        val seedX = fract(sin(i * 127.1).toFloat() * 43758.5453f)
        val seedY = fract(sin(i * 311.7).toFloat() * 12543.1234f)
        // Integer fall cycles so the loop wraps seamlessly back to the start.
        val cycles = 1f + floor(fract(sin(i * 74.7).toFloat() * 9876.5432f) * 3f)
        val drift = sin(progress * 6.283f * (1f + i % 3) + i * 2.39f) * 8f
        val x = (seedX * width + drift).coerceIn(0f, width)
        val y = fract(seedY + progress * cycles) * height
        val radius = 1.4f + fract(sin(i * 19.19).toFloat() * 7654.321f) * 2.4f
        val alpha = 0.35f + fract(sin(i * 53.5).toFloat() * 4321.8765f) * 0.55f
        val color = if (i % 5 == 0) FrostCyan else FrostIce
        drawCircle(color = color.copy(alpha = alpha), radius = radius, center = Offset(x, y))
        if (i % 9 == 0 && radius > 2.8f) {
            // A few larger flakes get simple asterisk arms.
            val arm = radius * 1.9f
            for (angle in 0 until 3) {
                val radians = angle * 1.0472f + progress * 0.6f
                val dx = cos(radians).toFloat() * arm
                val dy = sin(radians).toFloat() * arm
                drawLine(
                    color = color.copy(alpha = alpha * 0.8f),
                    start = Offset(x - dx, y - dy),
                    end = Offset(x + dx, y + dy),
                    strokeWidth = 1.4f,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

private fun fract(value: Float): Float = value - floor(value)
