package com.example.game

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class RaceWaypoint(val x: Float, val z: Float, val targetSpeedMs: Float = 56f, val radius: Float = 22f)

data class RaceTrackDef(
    val mode: GameMode,
    val location: WorldLocation,
    val name: String,
    val laps: Int,
    val isClosedLoop: Boolean,
    val startX: Float,
    val startZ: Float,
    val startHeadingRad: Float,
    val waypoints: List<RaceWaypoint>,
)

/** Real AI racing opponent navigating track checkpoints with dynamic speed control & rubber-banding. */
class AiRacer(
    val index: Int,
    val label: String,
    val bodyR: Float,
    val bodyG: Float,
    val bodyB: Float,
    val skill: Float,
    val laneOffset: Float,
) {
    var x = 0f
    var y = 0f
    var z = 0f
    var yaw = 0f
    var velX = 0f
    var velZ = 0f
    var speedMs = 0f
    var waypointIdx = 0
    var checkpointsPassed = 0
    var lap = 1
    var finished = false
    var finishTimeSec = 0f
    var steerVisual = 0f
    var wheelSpin = 0f
    var isBraking = false

    fun placeAt(px: Float, pz: Float, heading: Float) {
        x = px
        z = pz
        y = CityLayout.bridgeDeckY(px, pz)
        yaw = heading
        velX = 0f; velZ = 0f; speedMs = 0f
        waypointIdx = 0; checkpointsPassed = 0; lap = 1
        finished = false; finishTimeSec = 0f
        steerVisual = 0f; isBraking = false
    }

    fun step(
        dt: Float,
        track: RaceTrackDef,
        canMove: Boolean,
        raceElapsedSec: Float,
        playerProgress: Float,
    ) {
        if (!canMove) return
        val wps = track.waypoints
        if (wps.isEmpty()) return

        val wp = wps[waypointIdx.coerceIn(0, wps.lastIndex)]
        // Offset target laterally slightly so AI pack races side-by-side instead of single file
        val nextIdx = if (track.isClosedLoop) (waypointIdx + 1) % wps.size else (waypointIdx + 1).coerceAtMost(wps.lastIndex)
        val nwp = wps[nextIdx]
        val segDx = nwp.x - wp.x
        val segDz = nwp.z - wp.z
        val segLen = sqrt(segDx * segDx + segDz * segDz).coerceAtLeast(1f)
        val perpX = -segDz / segLen
        val perpZ = segDx / segLen
        val tx = wp.x + perpX * laneOffset
        val tz = wp.z + perpZ * laneOffset

        val dx = tx - x
        val dz = tz - z
        val dist = sqrt(dx * dx + dz * dz).coerceAtLeast(0.01f)
        val desiredYaw = atan2(dx, dz)
        var yawErr = desiredYaw - yaw
        while (yawErr > Math.PI) yawErr -= (2.0 * Math.PI).toFloat()
        while (yawErr < -Math.PI) yawErr += (2.0 * Math.PI).toFloat()

        val steerCmd = (yawErr * 2.2f).coerceIn(-1f, 1f)
        steerVisual += (steerCmd * 0.42f - steerVisual) * min(1f, 8f * dt)
        val maxTurnRate = (2.15f + if (speedMs < 20f) 0.5f else 0f)
        yaw += steerCmd * maxTurnRate * dt

        // Corner speed reduction + gentle rubber-banding keeps races exciting
        val cornerFactor = (1f - abs(yawErr) * 0.55f).coerceIn(0.45f, 1f)
        val myProgress = progressMetric(track)
        val rubberBand = (1f + ((playerProgress - myProgress) * 0.0005f)).coerceIn(0.86f, 1.12f)
        val targetSpd = wp.targetSpeedMs * skill * cornerFactor * rubberBand
        val accel = if (finished) -12f else if (speedMs < targetSpd) 14.5f * skill else -16f
        isBraking = accel < -2f && speedMs > 4f
        speedMs = (speedMs + accel * dt).coerceIn(0f, 86f)

        val fwdX = sin(yaw)
        val fwdZ = cos(yaw)
        velX = velX * (1f - min(1f, 6f * dt)) + fwdX * speedMs * min(1f, 6f * dt)
        velZ = velZ * (1f - min(1f, 6f * dt)) + fwdZ * speedMs * min(1f, 6f * dt)

        x += velX * dt
        z += velZ * dt
        val ty = CityLayout.bridgeDeckY(x, z)
        y += (ty - y) * min(1f, 16f * dt)
        wheelSpin += (speedMs / 0.35f) * dt

        // Check waypoint arrival
        val wdx = wp.x - x
        val wdz = wp.z - z
        if (wdx * wdx + wdz * wdz <= wp.radius * wp.radius && !finished) {
            checkpointsPassed++
            if (track.isClosedLoop) {
                waypointIdx = (waypointIdx + 1) % wps.size
                if (waypointIdx == 0) {
                    if (lap >= track.laps) {
                        finished = true
                        finishTimeSec = raceElapsedSec
                    } else {
                        lap++
                    }
                }
            } else {
                if (waypointIdx >= wps.lastIndex) {
                    finished = true
                    finishTimeSec = raceElapsedSec
                } else {
                    waypointIdx++
                }
            }
        }
    }

    fun progressMetric(track: RaceTrackDef): Float {
        if (finished) return 1_000_000f - finishTimeSec * 100f
        val wps = track.waypoints
        val wp = wps[waypointIdx.coerceIn(0, wps.lastIndex)]
        val dist = sqrt((wp.x - x) * (wp.x - x) + (wp.z - z) * (wp.z - z))
        return checkpointsPassed * 1000f - dist
    }
}

/** Deterministic route definitions strictly mapped onto the drivable Dubai road network! */
object TrackCatalog {
    fun buildTrack(mode: GameMode, location: WorldLocation = WorldLocation.DUBAI): RaceTrackDef = when (mode) {
        GameMode.DRAG -> RaceTrackDef(
            mode = mode,
            location = location,
            name = "${location.displayName} Marina Drag Strip",
            laps = 1,
            isClosedLoop = false,
            startX = 0f,
            startZ = -80f,
            startHeadingRad = 0f,
            waypoints = listOf(
                RaceWaypoint(0f, 120f, 84f, 22f),
                RaceWaypoint(0f, 340f, 88f, 22f),
                RaceWaypoint(0f, 540f, 92f, 24f),
            ),
        )
        GameMode.OVAL -> RaceTrackDef(
            mode = mode,
            location = location,
            name = "${location.displayName} Skyline Oval",
            laps = mode.defaultLaps,
            isClosedLoop = true,
            startX = 0f,
            startZ = 0f,
            startHeadingRad = 0f,
            waypoints = listOf(
                RaceWaypoint(0f, 240f, 58f, 26f),
                RaceWaypoint(200f, 240f, 66f, 26f),
                RaceWaypoint(400f, 240f, 58f, 26f),
                RaceWaypoint(400f, -100f, 58f, 26f),
                RaceWaypoint(200f, -100f, 66f, 26f),
                RaceWaypoint(0f, -100f, 58f, 26f),
            ),
        )
        GameMode.ROAD_RACE -> RaceTrackDef(
            mode = mode,
            location = location,
            name = "${location.displayName} Highway Run",
            laps = mode.defaultLaps,
            isClosedLoop = true,
            startX = 0f,
            startZ = -40f,
            startHeadingRad = 0f,
            waypoints = listOf(
                RaceWaypoint(0f, 240f, 54f, 25f),
                RaceWaypoint(0f, 560f, 52f, 25f),
                RaceWaypoint(400f, 560f, 58f, 25f),
                RaceWaypoint(400f, 240f, 60f, 25f),
                RaceWaypoint(400f, -100f, 52f, 25f),
                RaceWaypoint(0f, -100f, 56f, 25f),
            ),
        )
        GameMode.STREET_CIRCUIT -> RaceTrackDef(
            mode = mode,
            location = location,
            name = "${location.displayName} Neon Street Circuit",
            laps = mode.defaultLaps,
            isClosedLoop = true,
            startX = 0f,
            startZ = -60f,
            startHeadingRad = 0f,
            waypoints = listOf(
                RaceWaypoint(0f, 70f, 44f, 22f),
                RaceWaypoint(200f, 70f, 44f, 22f),
                RaceWaypoint(200f, 240f, 48f, 22f),
                RaceWaypoint(400f, 240f, 48f, 22f),
                RaceWaypoint(400f, 400f, 46f, 22f),
                RaceWaypoint(200f, 400f, 44f, 22f),
                RaceWaypoint(200f, 560f, 44f, 22f),
                RaceWaypoint(0f, 560f, 48f, 22f),
                RaceWaypoint(0f, 240f, 58f, 22f),
                RaceWaypoint(0f, -100f, 52f, 22f),
            ),
        )
        GameMode.FORMULA, GameMode.FREE_ROAM -> RaceTrackDef(
            mode = mode,
            location = location,
            name = "${location.displayName} Grand Prix Circuit",
            laps = max(1, mode.defaultLaps),
            isClosedLoop = true,
            startX = 0f,
            startZ = -20f,
            startHeadingRad = 0f,
            waypoints = listOf(
                RaceWaypoint(0f, 240f, 66f, 26f),
                RaceWaypoint(-400f, 240f, 60f, 26f),
                RaceWaypoint(-400f, 560f, 58f, 26f),
                RaceWaypoint(0f, 560f, 66f, 26f),
                RaceWaypoint(400f, 560f, 60f, 26f),
                RaceWaypoint(400f, 240f, 64f, 26f),
                RaceWaypoint(400f, -100f, 60f, 26f),
                RaceWaypoint(400f, -520f, 56f, 26f),
                RaceWaypoint(0f, -520f, 62f, 26f),
                RaceWaypoint(0f, -100f, 66f, 26f),
            ),
        )
    }
}

/** Manages starting grid, countdown, checkpoint/lap progression, positions, AI racers & rewards. */
class RaceManager {
    var activeTrack: RaceTrackDef? = null
        private set
    var raceActive: Boolean = false
        private set
    var raceFinished: Boolean = false
        private set
    var countdownTimer: Float = 0f
        private set
    var raceTimerSec: Float = 0f
        private set
    var currentLapStartSec: Float = 0f
        private set
    var bestLapSec: Float = 0f
        private set
    var playerLap: Int = 1
        private set
    var playerWaypointIdx: Int = 0
        private set
    var playerCheckpointsPassed: Int = 0
        private set
    var playerPosition: Int = 1
        private set
    var lastResult: RaceResultRecord? = null
        private set

    val aiRacers = listOf(
        AiRacer(0, "VIPER", 0.90f, 0.14f, 0.24f, skill = 0.96f, laneOffset = -3.8f),
        AiRacer(1, "NOVA", 0.10f, 0.72f, 0.92f, skill = 0.90f, laneOffset = 3.8f),
        AiRacer(2, "SOLAR", 0.98f, 0.62f, 0.12f, skill = 0.85f, laneOffset = 0.2f),
    )

    fun startRace(mode: GameMode, location: WorldLocation, physics: PhysicsEngine) {
        if (!mode.isRace) {
            exitToFreeRoam()
            return
        }
        val track = TrackCatalog.buildTrack(mode, location)
        activeTrack = track
        raceActive = true
        raceFinished = false
        countdownTimer = 3.2f
        raceTimerSec = 0f
        currentLapStartSec = 0f
        bestLapSec = 0f
        playerLap = 1
        playerWaypointIdx = 0
        playerCheckpointsPassed = 0
        playerPosition = 4
        lastResult = null

        val fwdX = sin(track.startHeadingRad)
        val fwdZ = cos(track.startHeadingRad)
        val rightX = -cos(track.startHeadingRad)
        val rightZ = sin(track.startHeadingRad)

        // Staggered 2x2 starting grid; player starts P4 at back-right for immediate overtakes!
        physics.resetCar()
        physics.posX = track.startX + rightX * 3.0f - fwdX * 7f
        physics.posZ = track.startZ + rightZ * 3.0f - fwdZ * 7f
        physics.posY = CityLayout.bridgeDeckY(physics.posX, physics.posZ)
        physics.heading = track.startHeadingRad

        aiRacers[0].placeAt(track.startX - rightX * 3.0f + fwdX * 5f, track.startZ - rightZ * 3.0f + fwdZ * 5f, track.startHeadingRad)
        aiRacers[1].placeAt(track.startX + rightX * 3.0f + fwdX * 1f, track.startZ + rightZ * 3.0f + fwdZ * 1f, track.startHeadingRad)
        aiRacers[2].placeAt(track.startX - rightX * 3.0f - fwdX * 4f, track.startZ - rightZ * 3.0f - fwdZ * 4f, track.startHeadingRad)
    }

    fun exitToFreeRoam() {
        activeTrack = null
        raceActive = false
        raceFinished = false
        countdownTimer = 0f
        raceTimerSec = 0f
        lastResult = null
    }

    fun isLaunchLocked(): Boolean = raceActive && !raceFinished && countdownTimer > 0f

    fun activeCheckpoint(): RaceWaypoint? {
        val t = activeTrack ?: return null
        if (!raceActive || raceFinished) return null
        return t.waypoints.getOrNull(playerWaypointIdx)
    }

    /** Advances race timers (unscaled realDt so slow-motion never breaks race clock!), AI, and checkpoints. */
    fun update(realDt: Float, physics: PhysicsEngine, onRaceFinished: (RaceResultRecord) -> Unit = {}) {
        val track = activeTrack ?: return
        if (!raceActive || raceFinished) return

        val dt = realDt.coerceIn(0f, 0.05f)
        if (countdownTimer > 0f) {
            countdownTimer = max(0f, countdownTimer - dt)
            return
        }

        raceTimerSec += dt
        val playerProg = playerProgressMetric(track, physics)

        for (ai in aiRacers) {
            ai.step(dt, track, canMove = true, raceElapsedSec = raceTimerSec, playerProgress = playerProg)
        }

        // Player checkpoint progression (ordered gates prevent lap cutting)
        val wp = track.waypoints[playerWaypointIdx]
        val dx = wp.x - physics.posX
        val dz = wp.z - physics.posZ
        if (dx * dx + dz * dz <= wp.radius * wp.radius) {
            playerCheckpointsPassed++
            if (track.isClosedLoop) {
                playerWaypointIdx = (playerWaypointIdx + 1) % track.waypoints.size
                if (playerWaypointIdx == 0) {
                    val lapTime = raceTimerSec - currentLapStartSec
                    currentLapStartSec = raceTimerSec
                    if (lapTime > 1f && (bestLapSec <= 0f || lapTime < bestLapSec)) bestLapSec = lapTime
                    if (playerLap >= track.laps) {
                        finishRace(track, physics, onRaceFinished)
                    } else {
                        playerLap++
                    }
                }
            } else {
                if (playerWaypointIdx >= track.waypoints.lastIndex) {
                    bestLapSec = raceTimerSec
                    finishRace(track, physics, onRaceFinished)
                } else {
                    playerWaypointIdx++
                }
            }
        }

        // Compute live standings (1..4)
        var ahead = 0
        val updatedPlayerProg = playerProgressMetric(track, physics)
        for (ai in aiRacers) {
            if (ai.progressMetric(track) > updatedPlayerProg) ahead++
        }
        playerPosition = 1 + ahead
    }

    private fun finishRace(track: RaceTrackDef, physics: PhysicsEngine, onRaceFinished: (RaceResultRecord) -> Unit) {
        val finalProg = playerProgressMetric(track, physics)
        var ahead = 0
        for (ai in aiRacers) {
            if (ai.finished && ai.finishTimeSec <= raceTimerSec) ahead++
            else if (!ai.finished && ai.progressMetric(track) > finalProg) ahead++
        }
        playerPosition = 1 + ahead
        raceFinished = true

        val posMult = when (playerPosition) {
            1 -> 1.0f
            2 -> 0.72f
            3 -> 0.50f
            else -> 0.30f
        }
        val cr = (track.mode.baseRewardCr * posMult).toInt().coerceAtLeast(150)
        val xp = (track.mode.baseRewardXp * posMult).toInt().coerceAtLeast(40)
        val rec = RaceResultRecord(
            mode = track.mode,
            location = track.location,
            position = playerPosition,
            totalRacers = 4,
            totalTimeSec = raceTimerSec,
            bestLapSec = if (bestLapSec > 0f) bestLapSec else raceTimerSec,
            creditsEarned = cr,
            xpEarned = xp,
            carName = physics.activeCar.displayName,
        )
        lastResult = rec
        onRaceFinished(rec)
    }

    fun playerProgressMetric(track: RaceTrackDef, physics: PhysicsEngine): Float {
        if (raceFinished) return 1_000_000f - raceTimerSec * 100f
        val wp = track.waypoints[playerWaypointIdx.coerceIn(0, track.waypoints.lastIndex)]
        val dist = sqrt((wp.x - physics.posX) * (wp.x - physics.posX) + (wp.z - physics.posZ) * (wp.z - physics.posZ))
        return playerCheckpointsPassed * 1000f - dist
    }

    fun countdownDisplay(): Int = if (countdownTimer > 0f) kotlin.math.ceil(countdownTimer.toDouble()).toInt().coerceIn(1, 3) else 0
}
