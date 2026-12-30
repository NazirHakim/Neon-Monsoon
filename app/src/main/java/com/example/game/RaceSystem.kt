package com.example.game

/**
 * First playable racing layer for Neon Monsoon.
 *
 * Track geometry is deliberately data-driven: each destination can later own a
 * dedicated road network/track asset without changing race progression logic.
 */
enum class RaceMode(val title: String, val laps: Int, val checkpointCount: Int, val description: String) {
    DRAG("DRAG RACE", 1, 2, "Standing-start sprint with a timed finish."),
    OVAL("OVAL RACING", 5, 4, "Multi-lap speedway with position battles."),
    ROAD("ROAD RACING", 3, 8, "Point-to-point roads with mandatory checkpoints."),
    STREET_CIRCUIT("STREET CIRCUIT", 3, 10, "Tight city blocks, braking zones and neon streets."),
    FORMULA("FORMULA CIRCUIT", 8, 12, "Technical high-speed circuit with pit-style lap discipline."),
}

enum class WorldRegion(val country: String, val location: String, val identity: String, val nightPalette: String) {
    DUBAI("United Arab Emirates", "Dubai", "Marina skyline, desert highway and palm-lined coastal roads", "cyan / gold"),
    TOKYO("Japan", "Tokyo", "Dense elevated expressways, narrow neon alleys and industrial docks", "magenta / cyan"),
    LONDON("United Kingdom", "London", "River bridges, historic stone streets and modern financial district", "violet / amber"),
    NEW_YORK("United States", "New York", "Manhattan grid, waterfront tunnels and broad avenues", "blue / pink"),
    TORONTO("Canada", "Toronto", "CN-style skyline, lakeside expressway and winter-ready streets", "ice blue / violet"),
    MUMBAI("India", "Mumbai", "Coastal sea link, monsoon markets and dense urban lanes", "saffron / teal"),
    SHANGHAI("China", "Shanghai", "Futuristic riverfront towers, elevated roads and neon boulevards", "red / cyan"),
    PARIS("France", "Paris", "Grand boulevards, river crossings and illuminated avenues", "warm white / blue"),
}

/** Ordered route gates. A checkpoint is passed only when the player crosses its gate. */
data class RaceCheckpoint(val id: Int, val x: Float, val z: Float, val radius: Float = 18f)

enum class RaceStatus { READY, COUNTDOWN, RACING, FINISHED }

data class RaceResult(
    val elapsedSeconds: Float,
    val completedLaps: Int,
    val completedCheckpoints: Int,
    val finished: Boolean,
)

/**
 * Deterministic race state independent of rendering. The game loop calls update()
 * once per frame with the player's world position and delta time.
 */
class RaceSession(
    val mode: RaceMode,
    val region: WorldRegion,
    checkpoints: List<RaceCheckpoint>,
) {
    val checkpoints: List<RaceCheckpoint> = checkpoints.toList()
    var status: RaceStatus = RaceStatus.READY
        private set
    var elapsedSeconds: Float = 0f
        private set
    var completedLaps: Int = 0
        private set
    var nextCheckpointIndex: Int = 0
        private set

    init {
        require(checkpoints.size >= mode.checkpointCount) {
            "${mode.title} requires at least ${mode.checkpointCount} checkpoints"
        }
        require(checkpoints.map { it.id }.distinct().size == checkpoints.size) {
            "Checkpoint IDs must be unique"
        }
    }

    fun start() {
        check(status == RaceStatus.READY) { "Race can only start once" }
        status = RaceStatus.RACING
    }

    fun update(dtSeconds: Float, playerX: Float, playerZ: Float): RaceResult {
        require(dtSeconds >= 0f && dtSeconds.isFinite()) { "dtSeconds must be finite and non-negative" }
        if (status == RaceStatus.RACING) {
            elapsedSeconds += dtSeconds.coerceAtMost(0.1f)
            val gate = checkpoints[nextCheckpointIndex]
            val dx = playerX - gate.x
            val dz = playerZ - gate.z
            if (dx * dx + dz * dz <= gate.radius * gate.radius) {
                nextCheckpointIndex++
                if (nextCheckpointIndex >= checkpoints.size) {
                    nextCheckpointIndex = 0
                    completedLaps++
                    if (completedLaps >= mode.laps) status = RaceStatus.FINISHED
                }
            }
        }
        return result()
    }

    fun result() = RaceResult(
        elapsedSeconds = elapsedSeconds,
        completedLaps = completedLaps,
        completedCheckpoints = completedLaps * checkpoints.size + nextCheckpointIndex,
        finished = status == RaceStatus.FINISHED,
    )
}

/** Lightweight opponent intent used by the race director; steering remains physics-owned. */
data class AiRacerProfile(
    val displayName: String,
    val targetSpeedMs: Float,
    val aggression: Float,
    val consistency: Float,
) {
    init {
        require(displayName.isNotBlank())
        require(targetSpeedMs in 5f..110f)
        require(aggression in 0f..1f)
        require(consistency in 0f..1f)
    }

    fun throttleFor(currentSpeedMs: Float, corneringFactor: Float): Float {
        val corner = corneringFactor.coerceIn(0f, 1f)
        val safeTarget = targetSpeedMs * (1f - corner * (0.28f + aggression * 0.22f))
        val speedError = (safeTarget - currentSpeedMs) / safeTarget.coerceAtLeast(1f)
        return (0.35f + speedError * (0.45f + consistency * 0.35f)).coerceIn(0f, 1f)
    }

    fun brakeFor(currentSpeedMs: Float, corneringFactor: Float): Float {
        val corner = corneringFactor.coerceIn(0f, 1f)
        val safeTarget = targetSpeedMs * (1f - corner * (0.28f + aggression * 0.22f))
        return ((currentSpeedMs - safeTarget) / targetSpeedMs.coerceAtLeast(1f)).coerceIn(0f, 1f)
    }
}
