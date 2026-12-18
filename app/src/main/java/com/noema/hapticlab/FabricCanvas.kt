package com.noema.hapticlab

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.Shader
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Loads an optional photo drawable named `fabric_<name>` (e.g. `fabric_silk`)
 * from `res/drawable`, or falls back to a procedurally drawn fabric [ImageBitmap]
 * whose ridge/weave spacing matches [Texture.spacingMm] converted via [pxPerMm].
 */
fun loadOrDrawFabricBitmap(
    context: Context,
    texture: Texture,
    widthPx: Int,
    heightPx: Int,
    pxPerMm: Float,
): ImageBitmap {
    val w = widthPx.coerceAtLeast(64)
    val h = heightPx.coerceAtLeast(64)

    // Optional photo override in res/drawable/fabric_<name>
    val resName = "fabric_${texture.name.lowercase()}"
    val resId = context.resources.getIdentifier(resName, "drawable", context.packageName)
    if (resId != 0) {
        val decoded = try {
            BitmapFactory.decodeResource(context.resources, resId)
        } catch (_: Throwable) {
            null
        }
        if (decoded != null) {
            val scaled = Bitmap.createScaledBitmap(decoded, w, h, true)
            if (scaled !== decoded) decoded.recycle()
            return scaled.asImageBitmap()
        }
    }

    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap)
    val spacingPx = max(4f, texture.spacingMm * pxPerMm)

    when (texture.name) {
        "Silk" -> drawSilk(canvas, w.toFloat(), h.toFloat(), spacingPx)
        "Cotton" -> drawCotton(canvas, w.toFloat(), h.toFloat(), spacingPx)
        "Denim" -> drawDenim(canvas, w.toFloat(), h.toFloat(), spacingPx)
        "Corduroy" -> drawCorduroy(canvas, w.toFloat(), h.toFloat(), spacingPx)
        "Wool" -> drawWool(canvas, w.toFloat(), h.toFloat(), spacingPx)
        "Linen" -> drawLinen(canvas, w.toFloat(), h.toFloat(), spacingPx)
        else -> drawCotton(canvas, w.toFloat(), h.toFloat(), spacingPx)
    }

    return bitmap.asImageBitmap()
}

private fun drawSilk(canvas: AndroidCanvas, w: Float, h: Float, spacingPx: Float) {
    // Smooth pearl-lavender / champagne light gradient.
    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(
                AndroidColor.rgb(244, 234, 246),
                AndroidColor.rgb(225, 210, 232),
                AndroidColor.rgb(248, 242, 249),
                AndroidColor.rgb(220, 204, 228),
            ),
            floatArrayOf(0f, 0.35f, 0.65f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
    canvas.drawRect(0f, 0f, w, h, bgPaint)

    // Ultra-fine silk filament shimmer matched to spacingMm (0.4 mm).
    val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = max(1f, spacingPx * 0.25f)
        color = AndroidColor.argb(26, 255, 255, 255)
    }
    var y = 0f
    while (y < h) {
        canvas.drawLine(0f, y, w, y, linePaint)
        y += spacingPx
    }

    // Soft glossy diagonal shiny band.
    val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            w * 0.15f, 0f, w * 0.72f, h,
            intArrayOf(
                AndroidColor.argb(0, 255, 255, 255),
                AndroidColor.argb(145, 255, 252, 255),
                AndroidColor.argb(55, 245, 232, 250),
                AndroidColor.argb(0, 255, 255, 255),
            ),
            floatArrayOf(0f, 0.42f, 0.62f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
    canvas.drawRect(0f, 0f, w, h, sheenPaint)

    // Subtle secondary fold shadow for fluid drape feel.
    val foldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            w * 0.55f, 0f, w, h * 0.85f,
            intArrayOf(
                AndroidColor.argb(0, 120, 95, 130),
                AndroidColor.argb(38, 120, 95, 130),
                AndroidColor.argb(0, 120, 95, 130),
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
    canvas.drawRect(0f, 0f, w, h, foldPaint)
}

private fun drawCotton(canvas: AndroidCanvas, w: Float, h: Float, spacingPx: Float) {
    canvas.drawColor(AndroidColor.rgb(241, 238, 229))

    val threadW = max(1.6f, spacingPx * 0.44f)
    val warpPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.rgb(220, 215, 203)
        strokeWidth = threadW
    }
    val weftPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.rgb(232, 228, 218)
        strokeWidth = threadW
    }
    val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.argb(42, 110, 102, 88)
    }
    val hiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.argb(70, 255, 255, 250)
    }

    // Fine tight cross weave lines spaced by spacingPx (0.8 mm).
    val cols = ceil(w / spacingPx).toInt() + 1
    val rows = ceil(h / spacingPx).toInt() + 1

    for (r in 0..rows) {
        val y = r * spacingPx
        canvas.drawLine(0f, y, w, y, weftPaint)
    }
    for (c in 0..cols) {
        val x = c * spacingPx
        canvas.drawLine(x, 0f, x, h, warpPaint)
    }

    // Subtle plain-weave checkerboard over/under dots.
    val half = threadW * 0.5f
    for (r in 0..rows) {
        val y = r * spacingPx
        for (c in 0..cols) {
            val x = c * spacingPx
            if ((r + c) % 2 == 0) {
                canvas.drawRect(x - half, y - half, x + half, y + half, hiPaint)
            } else {
                canvas.drawRect(x - half, y - half, x + half, y + half, shadePaint)
            }
        }
    }
}

private fun drawDenim(canvas: AndroidCanvas, w: Float, h: Float, spacingPx: Float) {
    // Rich indigo base.
    canvas.drawColor(AndroidColor.rgb(36, 61, 107))

    val diagLight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.rgb(66, 98, 154)
        strokeWidth = max(2f, spacingPx * 0.42f)
    }
    val diagMid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.rgb(48, 76, 128)
        strokeWidth = max(1.5f, spacingPx * 0.25f)
    }
    val diagDark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.rgb(24, 42, 78)
        strokeWidth = max(1.5f, spacingPx * 0.26f)
    }
    val weftTick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.argb(65, 200, 214, 236)
        strokeWidth = max(1f, spacingPx * 0.14f)
    }

    // Perpendicular spacing for 45-degree diagonal twill lines equals spacingPx * sqrt(2) along X.
    val stepX = spacingPx * 1.414f
    val span = w + h
    var x = -h
    var idx = 0
    while (x <= span) {
        val p = when (idx % 3) {
            0 -> diagLight
            1 -> diagMid
            else -> diagDark
        }
        canvas.drawLine(x, 0f, x + h, h, p)
        x += stepX / 2f
        idx++
    }

    // Short cotton slub flecks along horizontal weft for gritty denim look.
    val rnd = Random(31)
    val flecks = ((w * h) / (spacingPx * spacingPx) * 0.9f).toInt().coerceIn(80, 900)
    repeat(flecks) {
        val fx = rnd.nextFloat() * w
        val fy = rnd.nextFloat() * h
        val len = spacingPx * (0.25f + rnd.nextFloat() * 0.55f)
        canvas.drawLine(fx, fy, fx + len, fy, weftTick)
    }
}

private fun drawCorduroy(canvas: AndroidCanvas, w: Float, h: Float, spacingPx: Float) {
    // Deep groove base color.
    canvas.drawColor(AndroidColor.rgb(74, 49, 30))

    val ridgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    val pilePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.argb(26, 255, 232, 205)
        strokeWidth = 1.4f
    }

    // Thick vertical ridges (wales) spaced exactly at spacingMm (3.0 mm).
    var x = 0f
    while (x < w) {
        val ridgeEnd = x + spacingPx
        ridgePaint.shader = LinearGradient(
            x, 0f, ridgeEnd, 0f,
            intArrayOf(
                AndroidColor.rgb(52, 33, 20),   // deep groove shadow
                AndroidColor.rgb(120, 84, 54),  // rising side
                AndroidColor.rgb(168, 126, 86), // plush lit crest
                AndroidColor.rgb(142, 102, 66), // crown falloff
                AndroidColor.rgb(88, 58, 36),   // shaded side
                AndroidColor.rgb(46, 29, 17),   // groove bottom
            ),
            floatArrayOf(0f, 0.14f, 0.42f, 0.65f, 0.88f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(x, 0f, ridgeEnd, h, ridgePaint)

        // Subtle horizontal velvet pile lines along each ridge.
        var y = 3f
        while (y < h) {
            canvas.drawLine(x + spacingPx * 0.15f, y, ridgeEnd - spacingPx * 0.15f, y, pilePaint)
            y += 6f
        }
        x += spacingPx
    }
}

private fun drawWool(canvas: AndroidCanvas, w: Float, h: Float, spacingPx: Float) {
    // Warm heather terracotta-taupe background.
    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 0f, w, h,
            AndroidColor.rgb(154, 118, 86),
            AndroidColor.rgb(128, 92, 64),
            Shader.TileMode.CLAMP,
        )
    }
    canvas.drawRect(0f, 0f, w, h, bgPaint)

    // Fixed random seed so curly fibers NEVER flicker across redraws.
    val rnd = Random(42)
    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    val palette = intArrayOf(
        AndroidColor.argb(135, 224, 198, 168),
        AndroidColor.argb(125, 190, 152, 118),
        AndroidColor.argb(120, 108, 74, 48),
        AndroidColor.argb(115, 240, 222, 198),
        AndroidColor.argb(110, 86, 56, 36),
    )

    val path = AndroidPath()
    val fiberCount = ((w * h) / (spacingPx * spacingPx * 0.35f)).toInt().coerceIn(320, 1800)
    repeat(fiberCount) {
        val sx = rnd.nextFloat() * w
        val sy = rnd.nextFloat() * h
        val len = spacingPx * (0.45f + rnd.nextFloat() * 0.65f)
        val angle = rnd.nextFloat() * Math.PI * 2.0
        val dx = (kotlin.math.cos(angle) * len).toFloat()
        val dy = (sin(angle) * len).toFloat()
        val perpX = -dy * (0.45f + rnd.nextFloat() * 0.55f) * if (rnd.nextBoolean()) 1f else -1f
        val perpY = dx * (0.45f + rnd.nextFloat() * 0.55f) * if (rnd.nextBoolean()) 1f else -1f

        val ex = sx + dx
        val ey = sy + dy
        val cx1 = sx + dx * 0.3f + perpX
        val cy1 = sy + dy * 0.3f + perpY
        val cx2 = sx + dx * 0.7f - perpX * 0.65f
        val cy2 = sy + dy * 0.7f - perpY * 0.65f

        path.reset()
        path.moveTo(sx, sy)
        path.cubicTo(cx1, cy1, cx2, cy2, ex, ey)

        strokePaint.color = palette[rnd.nextInt(palette.size)]
        strokePaint.strokeWidth = max(1.2f, spacingPx * (0.045f + rnd.nextFloat() * 0.05f))
        canvas.drawPath(path, strokePaint)
    }
}

private fun drawLinen(canvas: AndroidCanvas, w: Float, h: Float, spacingPx: Float) {
    // Natural oatmeal/flax linen base.
    canvas.drawColor(AndroidColor.rgb(214, 199, 174))

    // Fixed random seed so uneven thread thickness stays stable.
    val rnd = Random(99)
    val threadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
    }

    val palette = intArrayOf(
        AndroidColor.argb(130, 178, 160, 132),
        AndroidColor.argb(120, 158, 138, 110),
        AndroidColor.argb(125, 232, 222, 204),
        AndroidColor.argb(105, 132, 114, 88),
    )

    val path = AndroidPath()
    // Uneven vertical threads (warp).
    var x = 0f
    while (x < w + spacingPx) {
        val baseJitter = (rnd.nextFloat() * 2f - 1f) * spacingPx * 0.14f
        val tx = x + baseJitter
        threadPaint.color = palette[rnd.nextInt(palette.size)]
        threadPaint.strokeWidth = max(1.6f, spacingPx * (0.14f + rnd.nextFloat() * 0.22f))
        path.reset()
        path.moveTo(tx, 0f)
        var y = 0f
        while (y < h) {
            y += spacingPx * 1.6f
            val wobble = (rnd.nextFloat() * 2f - 1f) * 1.8f
            path.lineTo(tx + wobble, min(h, y))
        }
        canvas.drawPath(path, threadPaint)
        x += spacingPx * (0.82f + rnd.nextFloat() * 0.36f)
    }

    // Uneven horizontal threads (weft) with occasional thicker slubs.
    var y = 0f
    while (y < h + spacingPx) {
        val baseJitter = (rnd.nextFloat() * 2f - 1f) * spacingPx * 0.14f
        val ty = y + baseJitter
        threadPaint.color = palette[rnd.nextInt(palette.size)]
        val slub = if (rnd.nextFloat() < 0.2f) 1.5f else 1f
        threadPaint.strokeWidth = max(1.6f, spacingPx * (0.14f + rnd.nextFloat() * 0.20f) * slub)
        path.reset()
        path.moveTo(0f, ty)
        var curX = 0f
        while (curX < w) {
            curX += spacingPx * 1.6f
            val wobble = (rnd.nextFloat() * 2f - 1f) * 1.8f
            path.lineTo(min(w, curX), ty + wobble)
        }
        canvas.drawPath(path, threadPaint)
        y += spacingPx * (0.82f + rnd.nextFloat() * 0.36f)
    }
}
