package com.noema.hapticlab

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** Lifetime of each expanding ripple ring in nanoseconds (~600 ms). */
const val RIPPLE_LIFETIME_NS = 600_000_000L

/** Pre-allocated ring-buffer slot for one expanding ripple. */
class RippleSlot {
    var active: Boolean = false
    var x: Float = 0f
    var y: Float = 0f
    var birthNs: Long = 0L
    var maxRadiusPx: Float = 120f
    var strokeWidthPx: Float = 4f
    var baseAlpha: Float = 0.5f
    var softHalo: Boolean = false
    var color: Color = Color.White
}

/**
 * Tracks expanding ripples and spring-damped localized cloth displacement.
 * Shared between real finger touch and the Step 6 auto-demo sweep.
 */
class TouchEffectState(private val maxRipples: Int = 48) {
    val ripples = Array(maxRipples) { RippleSlot() }
    private var nextRippleIdx = 0
    private var lastSpawnNs = 0L

    var isPressed: Boolean = false
    var pointerX: Float = 0f
    var pointerY: Float = 0f

    // Localized fabric drag offset (pixels) + velocity for spring-back release.
    var dragX: Float = 0f
    var dragY: Float = 0f
    private var velX: Float = 0f
    private var velY: Float = 0f
    private var targetDragX: Float = 0f
    private var targetDragY: Float = 0f

    // Anchor where cloth drag follows the finger gently.
    private var lastDragCenterX: Float = 0f
    private var lastDragCenterY: Float = 0f
    var dragCenterX: Float = 0f
    var dragCenterY: Float = 0f

    fun onMove(
        x: Float,
        y: Float,
        speedMmPerS: Float,
        texture: Texture,
        density: Float,
        nowNs: Long,
        revealTextureStyle: Boolean,
    ) {
        if (!isPressed) {
            isPressed = true
            lastDragCenterX = x
            lastDragCenterY = y
            dragCenterX = x
            dragCenterY = y
        } else {
            val dx = x - lastDragCenterX
            val dy = y - lastDragCenterY
            lastDragCenterX = x
            lastDragCenterY = y
            dragCenterX = x
            dragCenterY = y

            // Softer fabrics shift slightly more; stiffer fabrics (Corduroy/Denim) shift less.
            val maxShiftPx = (8f + (1f - texture.sharpness) * 10f) * density
            targetDragX = (targetDragX * 0.88f + dx * 0.45f).coerceIn(-maxShiftPx, maxShiftPx)
            targetDragY = (targetDragY * 0.88f + dy * 0.45f).coerceIn(-maxShiftPx, maxShiftPx)
        }

        pointerX = x
        pointerY = y

        if (speedMmPerS < TextureSignal.MIN_SPEED_MM_S) return

        // Spawn ripples more frequently as finger speed increases.
        val intervalMs = (145f - (speedMmPerS / 150f).coerceIn(0f, 1f) * 115f).coerceIn(28f, 145f)
        val intervalNs = (intervalMs * 1_000_000f).toLong()
        if (lastSpawnNs == 0L || nowNs - lastSpawnNs >= intervalNs) {
            lastSpawnNs = nowNs
            spawnRipple(x, y, speedMmPerS, texture, density, nowNs, revealTextureStyle)
        }
    }

    fun onRelease() {
        isPressed = false
        targetDragX = 0f
        targetDragY = 0f
        lastSpawnNs = 0L
    }

    private fun spawnRipple(
        x: Float,
        y: Float,
        speedMmPerS: Float,
        texture: Texture,
        density: Float,
        nowNs: Long,
        revealTextureStyle: Boolean,
    ) {
        val slot = ripples[nextRippleIdx]
        nextRippleIdx = (nextRippleIdx + 1) % maxRipples

        val softness = if (revealTextureStyle) (1f - texture.sharpness).coerceIn(0f, 1f) else 0.5f
        val strength = if (revealTextureStyle) texture.intensity.coerceIn(0.15f, 1f) else 0.55f
        val speedBoost = (speedMmPerS / 100f).coerceIn(0.7f, 1.3f)

        // Silk/Wool: soft, large ripples. Corduroy/Denim: small, sharp ripples.
        val radiusDp = (46f + softness * 68f) * speedBoost
        val strokeDp = 1.8f + softness * 4.4f
        val alpha = if (revealTextureStyle) {
            when (texture.name) {
                "Silk" -> 0.42f
                "Wool" -> 0.58f
                "Corduroy" -> 0.85f
                "Denim" -> 0.78f
                else -> (0.45f + strength * 0.35f).coerceIn(0.35f, 0.85f)
            }
        } else {
            0.48f
        }

        val rippleColor = if (revealTextureStyle) {
            when (texture.name) {
                "Silk" -> Color(0xFFFFFFFF)
                "Cotton" -> Color(0xFF5D534A)
                "Denim" -> Color(0xFFBFD9FF)
                "Corduroy" -> Color(0xFFFFD8A6)
                "Wool" -> Color(0xFFFFEEDB)
                "Linen" -> Color(0xFF6B5B47)
                else -> Color.White
            }
        } else {
            Color(0xFF4F6B7A)
        }

        slot.active = true
        slot.x = x
        slot.y = y
        slot.birthNs = nowNs
        slot.maxRadiusPx = radiusDp * density
        slot.strokeWidthPx = strokeDp * density
        slot.baseAlpha = alpha
        slot.softHalo = softness > 0.55f
        slot.color = rippleColor
    }

    /** Advances spring-back cloth displacement and expires finished ripples. */
    fun step(nowNs: Long, dtSec: Float) {
        val dt = dtSec.coerceIn(0.001f, 0.05f)
        // Critically-damped-ish spring: responsive while dragging, smooth rebound on release.
        val stiffness = if (isPressed) 140f else 180f
        val damping = if (isPressed) 18f else 15f

        val ax = (targetDragX - dragX) * stiffness - velX * damping
        val ay = (targetDragY - dragY) * stiffness - velY * damping
        velX += ax * dt
        velY += ay * dt
        dragX += velX * dt
        dragY += velY * dt

        if (!isPressed && kotlin.math.abs(dragX) < 0.05f && kotlin.math.abs(dragY) < 0.05f &&
            kotlin.math.abs(velX) < 0.5f && kotlin.math.abs(velY) < 0.5f
        ) {
            dragX = 0f
            dragY = 0f
            velX = 0f
            velY = 0f
        }

        for (r in ripples) {
            if (r.active && nowNs - r.birthNs >= RIPPLE_LIFETIME_NS) {
                r.active = false
            }
        }
    }

    fun hasActiveEffect(): Boolean {
        if (isPressed) return true
        if (kotlin.math.abs(dragX) > 0.05f || kotlin.math.abs(dragY) > 0.05f) return true
        for (r in ripples) if (r.active) return true
        return false
    }

    /**
     * Fills a pre-allocated vertex array for `Canvas.drawBitmapMesh` so fabric near the
     * finger shifts subtly in the movement direction while outer edges stay pinned.
     */
    fun fillMeshVertices(
        verts: FloatArray,
        cols: Int,
        rows: Int,
        width: Float,
        height: Float,
        influenceRadiusPx: Float,
    ) {
        val r2 = max(1f, influenceRadiusPx * influenceRadiusPx)
        var idx = 0
        for (r in 0..rows) {
            val vFrac = r.toFloat() / rows
            val baseY = vFrac * height
            val edgeY = if (r == 0 || r == rows) 0f else min(1f, min(vFrac, 1f - vFrac) * 4f)
            for (c in 0..cols) {
                val uFrac = c.toFloat() / cols
                val baseX = uFrac * width
                val edgeX = if (c == 0 || c == cols) 0f else min(1f, min(uFrac, 1f - uFrac) * 4f)
                val edgePin = edgeX * edgeY

                if (edgePin == 0f || (dragX == 0f && dragY == 0f)) {
                    verts[idx++] = baseX
                    verts[idx++] = baseY
                } else {
                    val dx = baseX - dragCenterX
                    val dy = baseY - dragCenterY
                    val falloff = exp((-(dx * dx + dy * dy) / r2).toDouble()).toFloat() * edgePin
                    verts[idx++] = baseX + dragX * falloff
                    verts[idx++] = baseY + dragY * falloff
                }
            }
        }
    }

    fun currentOffset(): Offset = Offset(pointerX, pointerY)
}
