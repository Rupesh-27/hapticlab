package com.noema.hapticlab

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

private const val GRAPH_WINDOW_NS = 3_000_000_000L
private const val GRAPH_CAPACITY = 512

/**
 * Scrolling 3-second waveform of [TextureSignal]'s envelope, sampled every frame.
 * Newest sample is drawn on the right; flat line when not touching.
 * Works identically whether sound is ON or OFF.
 */
@Composable
fun VibrationGraph(
    signal: TextureSignal,
    fabricName: String,
    accentColor: Color,
    methodName: String,
    modifier: Modifier = Modifier,
) {
    // Fixed ring buffer of (timestampNs, envelope) pairs so there are zero per-frame allocations.
    val times = remember { LongArray(GRAPH_CAPACITY) }
    val values = remember { FloatArray(GRAPH_CAPACITY) }
    var head by remember { mutableIntStateOf(0) }
    var count by remember { mutableIntStateOf(0) }
    var nowNs by remember { mutableLongStateOf(0L) }
    var displaySpeed by remember { mutableFloatStateOf(0f) }
    var displayBumps by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(signal) {
        var prevFrameNs = 0L
        while (true) {
            withFrameNanos { frameNs ->
                val dtSec = if (prevFrameNs == 0L) {
                    1f / 60f
                } else {
                    ((frameNs - prevFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                }
                prevFrameNs = frameNs

                val env = signal.pollGraphEnvelope(dtSec)
                times[head] = frameNs
                values[head] = env
                head = (head + 1) % GRAPH_CAPACITY
                if (count < GRAPH_CAPACITY) count++

                nowNs = frameNs
                displaySpeed = signal.activeSpeedMmPerS()
                displayBumps = signal.bumpRateHz()
            }
        }
    }

    val strokePath = remember { Path() }
    val fillPath = remember { Path() }

    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF141820))
                .border(1.dp, Color(0xFF2D3545), RoundedCornerShape(8.dp)),
        ) {
            // Read frame tick so Canvas invalidates every frame.
            val currentNs = nowNs
            val w = size.width
            val h = size.height
            val padTop = 10.dp.toPx()
            val padBottom = 10.dp.toPx()
            val plotH = (h - padTop - padBottom).coerceAtLeast(1f)
            val baseY = h - padBottom

            // Subtle horizontal grid lines (25%, 50%, 75%, 100%).
            for (i in 1..4) {
                val y = baseY - (plotH * i / 4f)
                drawLine(
                    color = Color(0xFF232A36),
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = 1f,
                )
            }
            // Subtle vertical 1-second markers.
            for (sec in 1..2) {
                val x = w * (1f - sec / 3f)
                drawLine(
                    color = Color(0xFF232A36),
                    start = Offset(x, padTop),
                    end = Offset(x, baseY),
                    strokeWidth = 1f,
                )
            }
            // Baseline.
            drawLine(
                color = Color(0xFF3A4458),
                start = Offset(0f, baseY),
                end = Offset(w, baseY),
                strokeWidth = 1.5f,
            )

            if (count == 0 || currentNs == 0L) return@Canvas

            strokePath.reset()
            fillPath.reset()

            var started = false
            var firstX = 0f
            var lastX = w
            val startIdx = (head - count + GRAPH_CAPACITY) % GRAPH_CAPACITY

            for (i in 0 until count) {
                val idx = (startIdx + i) % GRAPH_CAPACITY
                val ageNs = currentNs - times[idx]
                if (ageNs > GRAPH_WINDOW_NS || ageNs < 0L) continue
                val x = w * (1f - ageNs.toFloat() / GRAPH_WINDOW_NS.toFloat())
                val v = values[idx].coerceIn(0f, 1f)
                val y = baseY - v * plotH

                if (!started) {
                    strokePath.moveTo(x, y)
                    fillPath.moveTo(x, baseY)
                    fillPath.lineTo(x, y)
                    firstX = x
                    started = true
                } else {
                    strokePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
                lastX = x
            }

            if (started) {
                // Connect smoothly to the right edge so the line always reaches "now".
                fillPath.lineTo(lastX, baseY)
                fillPath.lineTo(firstX, baseY)
                fillPath.close()

                drawPath(
                    path = fillPath,
                    color = accentColor.copy(alpha = 0.22f),
                )
                drawPath(
                    path = strokePath,
                    color = accentColor,
                    style = Stroke(
                        width = 2.2.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            GraphStatChip(
                label = "Fabric",
                value = fabricName,
                dotColor = accentColor,
                modifier = Modifier.weight(1f),
            )
            GraphStatChip(
                label = "Speed",
                value = "${displaySpeed.roundToInt()} mm/s",
                modifier = Modifier.weight(1f),
            )
            GraphStatChip(
                label = "Bumps/s",
                value = "${displayBumps.roundToInt()}",
                modifier = Modifier.weight(0.85f),
            )
            GraphStatChip(
                label = "Method",
                value = methodName.take(6),
                modifier = Modifier.weight(0.95f),
            )
        }
    }
}

@Composable
private fun GraphStatChip(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    dotColor: Color? = null,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = Color(0xFFF3F4F6),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE0E3E8)),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
        ) {
            Text(
                text = label,
                fontSize = 9.sp,
                color = Color(0xFF6B7280),
                maxLines = 1,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (dotColor != null) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = value,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF1F2937),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** High-contrast accent color per fabric for the waveform graph. */
fun textureGraphColor(texture: Texture): Color = when (texture.name) {
    "Silk" -> Color(0xFFF3C6E8)
    "Cotton" -> Color(0xFF90CAF9)
    "Denim" -> Color(0xFF5C8DF6)
    "Corduroy" -> Color(0xFFFFB74D)
    "Wool" -> Color(0xFFA5D6A7)
    "Linen" -> Color(0xFFD7CCC8)
    "Cotton Blend" -> Color(0xFFB3E5FC)
    "Polyester" -> Color(0xFFCE93D8)
    "Viscose" -> Color(0xFFF8BBD0)
    else -> Color(0xFF4DD0E1)
}
