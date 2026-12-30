package com.example.game

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A playable street circuit laid over existing drivable boulevards in the current city. */
data class RaceOpponent(
    val name: String,
    var x: Float,
    var z: Float,
    var heading: Float,
    var speedMs: Float,
    var targetIndex: Int = 0,
    var completedLaps: Int = 0,
)

data class RaceFrame(
    val timeSeconds: Float,
    val playerX: Float,
    val playerZ: Float,
    val playerHeading: Float,
    val opponents: List<Triple<Float, Float, Float>>,
)

/**
 * Race director: deterministic waypoint AI, ordered checkpoint progression,
 * contact detection and a bounded recent-frame buffer for replay/collision review.
 * All motion is advanced from the renderer's frame delta; the player remains owned
 * by PhysicsEngine's fixed 120 Hz simulation.
 */
class RaceDirector(
    val mode: RaceMode,
    val region: WorldRegion,
    private val route: List<RaceCheckpoint> = defaultRoute(mode),
) {
    val session = RaceSession(mode, region, route)
    val opponents = mutableListOf(
        RaceOpponent("KAI", -5.2f, -30f, 0f, 0f),
        RaceOpponent("MIRA", 5.2f, -39f, 0f, 0f),
        RaceOpponent("REN", -5.2f, -48f, 0f, 0f),
    )
    private val replayFrames = ArrayDeque<RaceFrame>()
    private var elapsed = 0f
    private var collisionCooldown = 0f
    private var slowMotionRemaining = 0f
    val simulationScale: Float get() = if (slowMotionRemaining > 0f) 0.38f else 1f
    var lastCollisionStrength: Float = 0f
        private set

    val replaySnapshot: List<RaceFrame> get() = replayFrames.toList()
    val racePosition: Int
        get() {
            val playerProgress = session.result().completedCheckpoints
            val ahead = opponents.count { it.completedLaps * route.size + it.targetIndex > playerProgress }
            return (1 + ahead).coerceIn(1, opponents.size + 1)
        }

    fun start() {
        if (session.status == RaceStatus.READY) session.start()
    }

    fun update(
        dtSeconds: Float,
        playerX: Float,
        playerZ: Float,
        playerHeading: Float,
        playerSpeedMs: Float,
    ): RaceResult {
        val dt = dtSeconds.coerceIn(0f, 0.05f)
        elapsed += dt
        collisionCooldown = (collisionCooldown - dt).coerceAtLeast(0f)
        slowMotionRemaining = (slowMotionRemaining - dt).coerceAtLeast(0f)
        lastCollisionStrength = 0f
        if (session.status == RaceStatus.RACING) {
            session.update(dt, playerX, playerZ)
            opponents.forEach { updateOpponent(it, dt) }
            if (collisionCooldown <= 0f) {
                for (opponent in opponents) {
                    val dx = opponent.x - playerX
                    val dz = opponent.z - playerZ
                    val distanceSq = dx * dx + dz * dz
                    if (distanceSq < 4.4f * 4.4f) {
                        lastCollisionStrength = ((4.4f - sqrt(distanceSq)) / 4.4f)
                            .coerceIn(0.12f, 1f)
                        collisionCooldown = 0.85f
                        slowMotionRemaining = 0.42f
                        break
                    }
                }
            }
        }
        replayFrames.addLast(
            RaceFrame(
                elapsed, playerX, playerZ, playerHeading,
                opponents.map { Triple(it.x, it.z, it.heading) },
            ),
        )
        while (replayFrames.size > 360) replayFrames.removeFirst()
        return session.result()
    }

    private fun updateOpponent(car: RaceOpponent, dt: Float) {
        val target = route[car.targetIndex % route.size]
        val dx = target.x - car.x
        val dz = target.z - car.z
        val desiredHeading = atan2(dx, dz)
        val angleError = wrapAngle(desiredHeading - car.heading)
        val cornerFactor = (abs(angleError) / 1.15f).coerceIn(0f, 1f)
        val targetSpeed = 39f * (1f - cornerFactor * 0.48f)
        val acceleration = when {
            car.speedMs < targetSpeed - 1.5f -> 9.2f
            car.speedMs > targetSpeed + 1.5f -> -13f
            else -> 0f
        }
        car.speedMs = (car.speedMs + acceleration * dt).coerceIn(0f, 43f)
        val steerRate = (2.15f * (car.speedMs / 12f).coerceIn(0.25f, 1f))
        car.heading += angleError.coerceIn(-0.62f, 0.62f) * minOf(1f, steerRate * dt)
        car.x += sin(car.heading) * car.speedMs * dt
        car.z += cos(car.heading) * car.speedMs * dt
        if (dx * dx + dz * dz < target.radius * target.radius) {
            car.targetIndex++
            if (car.targetIndex >= route.size) {
                car.targetIndex = 0
                car.completedLaps++
            }
        }
    }

    private fun wrapAngle(value: Float): Float {
        var angle = value
        while (angle > PI) angle -= (2.0 * PI).toFloat()
        while (angle < -PI) angle += (2.0 * PI).toFloat()
        return angle
    }

    companion object {
        fun defaultRoute(mode: RaceMode): List<RaceCheckpoint> {
            val points = when (mode) {
                RaceMode.DRAG -> listOf(0f to 240f, 0f to 560f)
                RaceMode.OVAL -> listOf(
                    -400f to -100f, -400f to 240f, -200f to 400f, 0f to 560f,
                    200f to 400f, 400f to 240f, 400f to -100f, 200f to -300f,
                    0f to -520f, -200f to -300f,
                )
                else -> listOf(
                    0f to 240f, 200f to 240f, 400f to 240f, 400f to 400f,
                    200f to 400f, 0f to 400f, -200f to 400f, -400f to 400f,
                    -400f to 240f, -400f to -100f, 0f to -100f, 0f to 240f,
                )
            }
            val count = maxOf(mode.checkpointCount, points.size)
            return List(count) { index ->
                val point = points[index % points.size]
                RaceCheckpoint(index, point.first, point.second, if (mode == RaceMode.DRAG) 24f else 20f)
            }
        }
    }
}
