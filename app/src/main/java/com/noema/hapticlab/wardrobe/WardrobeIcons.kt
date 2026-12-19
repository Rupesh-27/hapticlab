package com.noema.hapticlab.wardrobe

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Simple hanger icon for the Wardrobe navigation tab. */
@Composable
fun HangerIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)

        // Hook curve.
        val hook = Path().apply {
            moveTo(w * 0.42f, h * 0.24f)
            cubicTo(w * 0.42f, h * 0.08f, w * 0.62f, h * 0.08f, w * 0.58f, h * 0.24f)
            lineTo(w * 0.50f, h * 0.36f)
        }
        drawPath(hook, color = color, style = stroke)

        // Hanger triangle body.
        val body = Path().apply {
            moveTo(w * 0.50f, h * 0.36f)
            lineTo(w * 0.90f, h * 0.72f)
            quadraticTo(w * 0.94f, h * 0.80f, w * 0.84f, h * 0.80f)
            lineTo(w * 0.16f, h * 0.80f)
            quadraticTo(w * 0.06f, h * 0.80f, w * 0.10f, h * 0.72f)
            close()
        }
        drawPath(body, color = color, style = stroke)
    }
}

/** Simple touch/wave icon for the Textures navigation tab. */
@Composable
fun TextureTabIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)

        val rows = listOf(0.28f, 0.50f, 0.72f)
        for (ry in rows) {
            val y = h * ry
            val p = Path().apply {
                moveTo(w * 0.12f, y)
                quadraticTo(w * 0.31f, y - h * 0.12f, w * 0.50f, y)
                quadraticTo(w * 0.69f, y + h * 0.12f, w * 0.88f, y)
            }
            drawPath(p, color = color, style = stroke)
        }
    }
}

/** Minimal gear icon for server settings. */
@Composable
fun GearIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f
        val cy = h * 0.5f
        val outerR = w * 0.42f
        val innerR = w * 0.28f
        val strokeWidth = w * 0.09f

        drawCircle(
            color = color,
            radius = innerR,
            center = Offset(cx, cy),
            style = Stroke(width = strokeWidth),
        )
        drawCircle(
            color = color,
            radius = w * 0.10f,
            center = Offset(cx, cy),
            style = Stroke(width = strokeWidth * 0.85f),
        )

        for (i in 0 until 8) {
            val angle = i * (PI / 4.0)
            val startX = cx + (innerR + strokeWidth * 0.2f) * cos(angle).toFloat()
            val startY = cy + (innerR + strokeWidth * 0.2f) * sin(angle).toFloat()
            val endX = cx + outerR * cos(angle).toFloat()
            val endY = cy + outerR * sin(angle).toFloat()
            drawLine(
                color = color,
                start = Offset(startX, startY),
                end = Offset(endX, endY),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
        }
    }
}

/** Minimal camera icon. */
@Composable
fun CameraIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)

        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.08f, h * 0.28f),
            size = Size(w * 0.84f, h * 0.56f),
            cornerRadius = CornerRadius(w * 0.12f, w * 0.12f),
            style = stroke,
        )
        val topBump = Path().apply {
            moveTo(w * 0.30f, h * 0.28f)
            lineTo(w * 0.38f, h * 0.16f)
            lineTo(w * 0.62f, h * 0.16f)
            lineTo(w * 0.70f, h * 0.28f)
        }
        drawPath(topBump, color = color, style = stroke)
        drawCircle(
            color = color,
            radius = w * 0.16f,
            center = Offset(w * 0.50f, h * 0.56f),
            style = stroke,
        )
    }
}

/** Minimal gallery/upload icon. */
@Composable
fun GalleryIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)

        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.08f, h * 0.14f),
            size = Size(w * 0.84f, h * 0.72f),
            cornerRadius = CornerRadius(w * 0.12f, w * 0.12f),
            style = stroke,
        )
        drawCircle(color = color, radius = w * 0.075f, center = Offset(w * 0.30f, h * 0.36f))
        val ridge = Path().apply {
            moveTo(w * 0.14f, h * 0.78f)
            lineTo(w * 0.40f, h * 0.52f)
            lineTo(w * 0.58f, h * 0.68f)
            lineTo(w * 0.72f, h * 0.54f)
            lineTo(w * 0.88f, h * 0.78f)
        }
        drawPath(ridge, color = color, style = stroke)
    }
}

/** Minimal save/download icon. */
@Composable
fun SaveIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val strokeWidth = w * 0.09f
        drawLine(color, Offset(w * 0.5f, h * 0.14f), Offset(w * 0.5f, h * 0.64f), strokeWidth, StrokeCap.Round)
        drawLine(color, Offset(w * 0.28f, h * 0.44f), Offset(w * 0.5f, h * 0.66f), strokeWidth, StrokeCap.Round)
        drawLine(color, Offset(w * 0.72f, h * 0.44f), Offset(w * 0.5f, h * 0.66f), strokeWidth, StrokeCap.Round)
        val tray = Path().apply {
            moveTo(w * 0.14f, h * 0.68f)
            lineTo(w * 0.14f, h * 0.86f)
            lineTo(w * 0.86f, h * 0.86f)
            lineTo(w * 0.86f, h * 0.68f)
        }
        drawPath(tray, color = color, style = Stroke(strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Minimal share icon. */
@Composable
fun ShareIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val strokeWidth = w * 0.085f
        val left = Offset(w * 0.22f, h * 0.50f)
        val topRight = Offset(w * 0.76f, h * 0.22f)
        val bottomRight = Offset(w * 0.76f, h * 0.78f)
        drawLine(color, left, topRight, strokeWidth, StrokeCap.Round)
        drawLine(color, left, bottomRight, strokeWidth, StrokeCap.Round)
        drawCircle(color, w * 0.11f, left)
        drawCircle(color, w * 0.11f, topRight)
        drawCircle(color, w * 0.11f, bottomRight)
    }
}

/** Minimal close (X) icon. */
@Composable
fun CloseIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val strokeWidth = w * 0.10f
        drawLine(color, Offset(w * 0.2f, h * 0.2f), Offset(w * 0.8f, h * 0.8f), strokeWidth, StrokeCap.Round)
        drawLine(color, Offset(w * 0.8f, h * 0.2f), Offset(w * 0.2f, h * 0.8f), strokeWidth, StrokeCap.Round)
    }
}
