package com.example.game

import kotlin.math.cos
import kotlin.math.sin

data class TourPose(
    val camX: Float,
    val camY: Float,
    val camZ: Float,
    val lookX: Float,
    val lookY: Float,
    val lookZ: Float,
    val landmark: String,
)

/** Slow, smooth sweeping movie-tour camera path showcasing every landmark in Neon Monsoon. */
object MovieTourPath {
    const val LOOP_SECONDS = 54f

    private data class Keyframe(
        val cx: Float, val cy: Float, val cz: Float,
        val lx: Float, val ly: Float, val lz: Float,
        val landmark: String,
    )

    private val keys = arrayOf(
        Keyframe(14f, 10f, -125f, -14f, 18f, 95f, "GLASSCORE DOWNTOWN"),
        Keyframe(-18f, 16f, 65f, -82f, 14f, 145f, "WATERFALL PARK"),
        Keyframe(120f, 18f, 195f, 385f, 12f, 180f, "LANTERN MARKET"),
        Keyframe(400f, 10f, 35f, 400f, 11f, 220f, "NEON LANTERN ARCHES"),
        Keyframe(220f, 28f, -140f, 0f, 18f, -270f, "NEON BAY SKYLINE"),
        Keyframe(22f, 18f, -205f, 0f, 10f, -330f, "NEON BAY BRIDGE"),
        Keyframe(-65f, 24f, -430f, 0f, 18f, -520f, "HARBOR DOCKS"),
        Keyframe(-24f, 12f, -110f, 6f, 6f, 18f, "MIDTOWN BOULEVARD"),
    )

    fun sample(timeSec: Float): TourPose {
        val u = ((timeSec % LOOP_SECONDS) + LOOP_SECONDS) % LOOP_SECONDS / LOOP_SECONDS
        val scaled = u * keys.size
        val i1 = scaled.toInt() % keys.size
        val i0 = (i1 + keys.size - 1) % keys.size
        val i2 = (i1 + 1) % keys.size
        val i3 = (i1 + 2) % keys.size
        val t = scaled - scaled.toInt()

        fun cr(a: Float, b: Float, c: Float, d: Float): Float {
            val t2 = t * t
            val t3 = t2 * t
            return 0.5f * (
                (2f * b) +
                    (-a + c) * t +
                    (2f * a - 5f * b + 4f * c - d) * t2 +
                    (-a + 3f * b - 3f * c + d) * t3
                )
        }

        val k0 = keys[i0]; val k1 = keys[i1]; val k2 = keys[i2]; val k3 = keys[i3]
        // Gentle subtle drift sway for cinema handheld polish
        val swayX = sin(timeSec * 0.45f) * 1.4f
        val swayY = cos(timeSec * 0.38f) * 0.7f
        return TourPose(
            camX = cr(k0.cx, k1.cx, k2.cx, k3.cx) + swayX,
            camY = cr(k0.cy, k1.cy, k2.cy, k3.cy).coerceAtLeast(5.5f) + swayY,
            camZ = cr(k0.cz, k1.cz, k2.cz, k3.cz),
            lookX = cr(k0.lx, k1.lx, k2.lx, k3.lx),
            lookY = cr(k0.ly, k1.ly, k2.ly, k3.ly),
            lookZ = cr(k0.lz, k1.lz, k2.lz, k3.lz),
            landmark = k1.landmark,
        )
    }
}
