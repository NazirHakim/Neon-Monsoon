package com.example.game

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

data class Aabb2D(val minX: Float, val maxX: Float, val minZ: Float, val maxZ: Float)

class TrafficCar(
    val axis: Char,
    val laneCoord: Float,
    var posAlong: Float,
    val direction: Float,
    val speed: Float,
    val minLim: Float,
    val maxLim: Float,
    val r: Float,
    val g: Float,
    val b: Float,
) {
    var x: Float = 0f
    var y: Float = 0f
    var z: Float = 0f
    var yaw: Float = 0f

    init { updatePose() }

    fun step(dt: Float) {
        posAlong += direction * speed * dt
        if (posAlong > maxLim) posAlong = minLim
        else if (posAlong < minLim) posAlong = maxLim
        updatePose()
    }

    private fun updatePose() {
        if (axis == 'Z') {
            x = laneCoord
            z = posAlong
            y = CityLayout.bridgeDeckY(x, z)
            yaw = if (direction > 0f) 0f else Math.PI.toFloat()
        } else {
            x = posAlong
            z = laneCoord
            y = CityLayout.bridgeDeckY(x, z)
            yaw = if (direction > 0f) (Math.PI * 0.5).toFloat() else (-Math.PI * 0.5).toFloat()
        }
    }
}

class Pedestrian(
    val axis: Char,
    val sidewalkCoord: Float,
    var posAlong: Float,
    var direction: Float,
    val speed: Float,
    val minLim: Float,
    val maxLim: Float,
    val umbR: Float,
    val umbG: Float,
    val umbB: Float,
) {
    var x: Float = 0f
    var z: Float = 0f
    var yaw: Float = 0f

    init { updatePose() }

    fun step(dt: Float) {
        posAlong += direction * speed * dt
        if (posAlong > maxLim) { posAlong = maxLim; direction = -1f }
        else if (posAlong < minLim) { posAlong = minLim; direction = 1f }
        updatePose()
    }

    private fun updatePose() {
        if (axis == 'Z') {
            x = sidewalkCoord; z = posAlong
            yaw = if (direction > 0f) 0f else Math.PI.toFloat()
        } else {
            x = posAlong; z = sidewalkCoord
            yaw = if (direction > 0f) (Math.PI * 0.5).toFloat() else (-Math.PI * 0.5).toFloat()
        }
    }
}

/**
 * Heavy, tactile arcade-sim vehicle physics running at a strict 120 Hz fixed timestep.
 *
 * Features:
 * - Mass & rotational inertia (1,420 kg rear-biased GT sports car)
 * - Automatic 6-speed gearbox with torque curve & RPM sweep
 * - Front/rear lateral grip breakup under hard high-speed turns or handbrake so the rear kicks out!
 * - Smooth spring-damped body pitch (dive on brake, squat on accel) & body roll on turns
 * - Elevation following across the arched cable-stayed Neon Bay Bridge
 * - Sliding AABB wall collisions (never snags corners!) + drift combo banking
 */
class PhysicsEngine(
    private val onImpact: (Float) -> Unit = {},
    private val onCollisionSpark: (Float, Float, Float, Float) -> Unit = { _, _, _, _ -> },
) {
    companion object {
        const val FIXED_DT = 1f / 120f
        const val MASS = 1420f
        const val MAX_STEER_LOW = 0.56f   // ~32 deg low-speed
        const val MAX_STEER_HIGH = 0.25f  // ~14 deg high-speed
    }

    // Player car state (world Y-up: +Z forward at heading=0, +X right)
    var posX = 6f
    var posY = 0f
    var posZ = -28f
    var heading = 0f          // radians around Y (0 = facing +Z North toward Downtown & Waterfall)
    var velX = 0f
    var velZ = 0f
    var angularVel = 0f

    // Visual/feel secondary states
    var steerVisual = 0f      // smoothed front-wheel steering angle (rad)
    var wheelSpin = 0f        // rolling wheel rotation (rad)
    var pitchVisual = 0f      // dive forward on braking, squat back on throttle
    var rollVisual = 0f       // lean outward on hard turns
    var nitroNorm = 1f
    var rpmNorm = 0.08f
    var gear = "1"
    var speedMs = 0f
    var lateralSlip = 0f
    var isDrifting = false
    var isBraking = false
    var driftAngleDeg = 0
    var nitroActive = false

    // Active car spec & garage upgrades
    @Volatile var activeCar: CarSpec = CarSpec.KAZE_GTX
    @Volatile var activeUpgrades: CarUpgrades = CarUpgrades()

    // Cosmetic damage & cinematic impact slow-motion (never alters RaceManager realDt!)
    var damageNorm = 0f
    var slowMoTimer = 0f
    var slowMoScale = 1f
    var lastImpactStrength = 0f
    private var collisionCooldown = 0f

    // Passing traffic audio cues (Doppler whoosh when cars zip past)
    var trafficWhoosh = 0f
    var trafficDopplerShift = 0f

    // Drift score & combo banking
    var liveDriftPoints = 0
    var driftMultiplier = 1f
    var totalDriftScore = 0
    var bestDriftScore = 0
    var lastBankedToast = 0
    private var liveDriftAccum = 0f
    private var driftTime = 0f
    private var driftGrace = 0f
    private var toastTimer = 0f

    // Camera impact/nitro shake
    var shakeAmount = 0f

    private var accumulator = 0f
    private var prevForwardSpeed = 0f
    private var prevLatAccel = 0f

    val colliders = ArrayList<Aabb2D>(512)
    val traffic = ArrayList<TrafficCar>(96)
    val pedestrians = ArrayList<Pedestrian>(148)

    init {
        populateCityEntities()
    }

    fun resetCar() {
        posX = 6f
        posZ = -28f
        posY = CityLayout.bridgeDeckY(posX, posZ)
        heading = 0f
        velX = 0f
        velZ = 0f
        angularVel = 0f
        steerVisual = 0f
        pitchVisual = 0f
        rollVisual = 0f
        liveDriftAccum = 0f
        liveDriftPoints = 0
        driftMultiplier = 1f
        driftTime = 0f
        driftGrace = 0f
        isDrifting = false
        speedMs = 0f
        rpmNorm = 0.08f
        gear = "1"
        lateralSlip = 0f
        driftAngleDeg = 0
        isBraking = false
        nitroActive = false
        prevForwardSpeed = 0f
        prevLatAccel = 0f
        shakeAmount = 0f
        accumulator = 0f
        nitroNorm = 1f
        damageNorm = 0f
        slowMoTimer = 0f
        slowMoScale = 1f
        lastImpactStrength = 0f
        collisionCooldown = 0f
        trafficWhoosh = 0f
        trafficDopplerShift = 0f
    }

    fun addCollider(cx: Float, cz: Float, halfX: Float, halfZ: Float) {
        colliders.add(Aabb2D(cx - halfX, cx + halfX, cz - halfZ, cz + halfZ))
    }

    private fun populateCityEntities() {
        val rng = Random(42)
        val carColors = arrayOf(
            floatArrayOf(0.22f, 0.30f, 0.45f),
            floatArrayOf(0.65f, 0.16f, 0.28f),
            floatArrayOf(0.14f, 0.42f, 0.50f),
            floatArrayOf(0.58f, 0.46f, 0.18f),
            floatArrayOf(0.36f, 0.22f, 0.52f),
            floatArrayOf(0.70f, 0.74f, 0.80f),
        )
        // Lane-following cars along all 3 vertical main boulevards (including arched bridge!)
        for (mx in CityLayout.MAIN_X) {
            val minL = if (mx == -400f) -165f else -635f
            val maxL = 655f
            for (lane in 0..1) {
                val off = if (lane == 0) 6f else -6f
                val dir = if (lane == 0) 1f else -1f
                for (k in 0 until 7) {
                    var zStart = -600f + k * 185f + lane * 45f
                    if (mx == -400f && zStart in CityLayout.CANAL_Z_SOUTH..CityLayout.CANAL_Z_NORTH) {
                        zStart = -60f + k * 90f
                    }
                    // Keep clear of player spawn at (6, -28)
                    if (mx == 0f && lane == 0 && abs(zStart - (-28f)) < 32f) zStart += 48f
                    val col = carColors[rng.nextInt(carColors.size)]
                    traffic.add(
                        TrafficCar('Z', mx + off, zStart.coerceIn(minL, maxL), dir,
                            rng.nextFloat() * 8f + 13f, minL, maxL, col[0], col[1], col[2])
                    )
                }
            }
        }
        // Horizontal main boulevards
        for (mz in CityLayout.MAIN_Z) {
            for (lane in 0..1) {
                val off = if (lane == 0) -6f else 6f
                val dir = if (lane == 0) 1f else -1f
                for (k in 0 until 5) {
                    val xStart = -560f + k * 270f + lane * 65f
                    val col = carColors[rng.nextInt(carColors.size)]
                    traffic.add(
                        TrafficCar('X', mz + off, xStart, dir,
                            rng.nextFloat() * 7f + 13f, -650f, 650f, col[0], col[1], col[2])
                    )
                }
            }
        }

        // Sidewalk pedestrians with glowing neon umbrellas
        val umbs = arrayOf(
            floatArrayOf(0.0f, 0.88f, 1.0f),
            floatArrayOf(1.0f, 0.22f, 0.56f),
            floatArrayOf(1.0f, 0.72f, 0.14f),
            floatArrayOf(0.16f, 0.94f, 0.55f),
        )
        for (mx in CityLayout.MAIN_X) {
            for (side in floatArrayOf(-14.6f, 14.6f)) {
                val cnt = if (mx == 0f || mx == 400f) 15 else 10
                val minL = if (mx == -400f) -165f else -620f
                for (k in 0 until cnt) {
                    var zp = minL + rng.nextFloat() * (620f - minL)
                    if (zp in (CityLayout.CANAL_Z_SOUTH - 12f)..(CityLayout.CANAL_Z_NORTH + 12f)) {
                        zp = -80f + rng.nextFloat() * 520f
                    }
                    val u = umbs[rng.nextInt(umbs.size)]
                    pedestrians.add(
                        Pedestrian('Z', mx + side, zp, if (rng.nextBoolean()) 1f else -1f,
                            1.2f + rng.nextFloat() * 1.0f, minL, 620f, u[0], u[1], u[2])
                    )
                }
            }
        }
    }

    /** Advance physics with fixed 120 Hz sub-stepping; slow-mo scales only physics time, never RaceManager. */
    fun update(rawDt: Float, input: CarInput) = update(rawDt, input, launchLocked = false, aiRacers = emptyList())

    fun update(
        rawDt: Float,
        input: CarInput,
        launchLocked: Boolean,
        aiRacers: List<AiRacer>,
    ) {
        val realClamped = rawDt.coerceIn(0f, 0.05f)
        // Step slow-motion envelope on real time so it always smoothly recovers
        if (slowMoTimer > 0f) {
            slowMoTimer = max(0f, slowMoTimer - realClamped)
            val targetScale = if (slowMoTimer > 0.35f) 0.28f else 0.28f + (1f - 0.28f) * ((0.35f - slowMoTimer) / 0.35f)
            slowMoScale += (targetScale - slowMoScale) * min(1f, 12f * realClamped)
        } else {
            slowMoScale += (1f - slowMoScale) * min(1f, 6f * realClamped)
            if (slowMoScale > 0.995f) slowMoScale = 1f
        }
        if (collisionCooldown > 0f) collisionCooldown = max(0f, collisionCooldown - realClamped)
        lastImpactStrength *= (1f - min(1f, 4f * realClamped))

        val simDt = realClamped * slowMoScale
        accumulator += simDt
        var steps = 0
        val effectiveInput = if (launchLocked) {
            CarInput().apply {
                throttle = 0f
                brake = 1f
                steer = input.steer
                handbrake = true
                nitro = false
            }
        } else input

        while (accumulator >= FIXED_DT && steps < 10) {
            stepCar(FIXED_DT, effectiveInput, launchLocked, aiRacers)
            for (i in traffic.indices) traffic[i].step(FIXED_DT)
            for (i in pedestrians.indices) pedestrians[i].step(FIXED_DT)
            accumulator -= FIXED_DT
            steps++
        }
        updateTrafficAudioCue()
    }

    private fun updateTrafficAudioCue() {
        var bestProx = 0f
        var bestDoppler = 0f
        for (i in traffic.indices) {
            val c = traffic[i]
            val dx = c.x - posX
            val dz = c.z - posZ
            val distSq = dx * dx + dz * dz
            if (distSq > 30f * 30f) continue
            val dist = sqrt(distSq).coerceAtLeast(1.0f)
            val prox = ((30f - dist) / 26f).coerceIn(0f, 1f)
            if (prox > bestProx) {
                bestProx = prox
                // Approaching = positive Doppler pitch shift, receding = negative
                val cVx = sin(c.yaw) * c.speed
                val cVz = cos(c.yaw) * c.speed
                val relVx = cVx - velX
                val relVz = cVz - velZ
                val closing = -(dx * relVx + dz * relVz) / dist
                bestDoppler = (closing / 42f).coerceIn(-1f, 1f)
            }
        }
        trafficWhoosh += (bestProx - trafficWhoosh) * 0.28f
        trafficDopplerShift = bestDoppler
    }

    private fun stepCar(dt: Float, input: CarInput, launchLocked: Boolean = false, aiRacers: List<AiRacer> = emptyList()) {
        val fwdX = sin(heading)
        val fwdZ = cos(heading)
        // True right-handed Y-up screen-right vector: fwd x up = (-cos(heading), 0, sin(heading))
        val rightX = -cos(heading)
        val rightZ = sin(heading)

        // Decompose velocity into car-local forward and lateral (sideways) components
        var vFwd = velX * fwdX + velZ * fwdZ
        var vLat = velX * rightX + velZ * rightZ
        val absSpeed = abs(vFwd)

        // Speed-sensitive steering (planted at high speed, agile when slow).
        // OpenGL +Y rotation is CCW from above: +steerVisual turns LEFT, -steerVisual turns RIGHT.
        val speedFactor = (absSpeed / 58f).coerceIn(0f, 1f)
        val maxSteer = MAX_STEER_LOW + (MAX_STEER_HIGH - MAX_STEER_LOW) * speedFactor
        val targetSteer = -input.steer.coerceIn(-1f, 1f) * maxSteer
        val steerRate = if (abs(targetSteer) > abs(steerVisual)) 5.8f else 8.2f
        steerVisual += (targetSteer - steerVisual) * min(1f, steerRate * dt)

        // Engine torque & 6-speed automatic gearbox tuned per CarSpec + garage upgrades
        val speedKmh = absSpeed * 3.6f
        val car = activeCar
        val upg = activeUpgrades
        val carMass = car.massKg.coerceAtLeast(700f)
        val topSpeedMs = car.topSpeedMs * upg.topSpeedMult()
        nitroActive = !launchLocked && input.nitro && nitroNorm > 0.04f && input.throttle > 0.1f
        if (nitroActive) {
            nitroNorm = max(0f, nitroNorm - 0.22f * upg.nitroDrainMult() * dt)
            shakeAmount = max(shakeAmount, 0.16f)
        } else {
            val refill = if (isDrifting) 0.16f else 0.028f
            nitroNorm = min(1f, nitroNorm + refill * dt)
        }

        val engineForce = if (!launchLocked && input.throttle > 0.01f) {
            val curve = (1.15f - 0.62f * (absSpeed / topSpeedMs)).coerceIn(0.28f, 1.15f)
            val nitroMult = if (nitroActive) 1.72f * upg.nitroBoostMult() else 1.0f
            input.throttle * car.accelForce * upg.accelMult() * curve * nitroMult
        } else 0f

        isBraking = !launchLocked && input.brake > 0.05f && vFwd > 0.8f
        val brakeForce = if (input.brake > 0.01f) {
            if (vFwd > 0.6f) -input.brake * 21500f * (carMass / MASS).coerceIn(0.85f, 1.45f)
            else if (!launchLocked) -input.brake * 8200f else 0f // reverse gear
        } else 0f

        // Aerodynamic drag + rolling resistance (gives real heavy momentum feel)
        val drag = -vFwd * abs(vFwd) * 0.42f
        val rolling = -vFwd * 165f
        val netFwdForce = engineForce + brakeForce + drag + rolling

        vFwd += (netFwdForce / carMass) * dt
        vFwd = if (launchLocked) 0f else vFwd.coerceIn(-22f, if (nitroActive) topSpeedMs + 14f else topSpeedMs)

        // Determine rear tire breakaway & heavy drift slide!
        val turningHardAtSpeed = abs(steerVisual) > 0.14f && absSpeed > 15f
        val handbrakeSlide = input.handbrake && absSpeed > 6f
        val slipRatio = if (absSpeed > 2f) abs(vLat) / max(absSpeed, 4f) else 0f

        // Rear lateral grip drops dynamically on wet neon asphalt when turning hard at speed or pulling handbrake
        val baseGrip = when {
            handbrakeSlide -> 2.1f
            turningHardAtSpeed && abs(vLat) > 3.2f -> 3.05f
            turningHardAtSpeed -> 4.35f
            else -> 6.8f
        }
        // Extra weight transfer kick-out on sudden brake + steer
        val trailBrakeBonus = if (isBraking && abs(steerVisual) > 0.1f) 0.72f else 1.0f
        val effectiveGrip = baseGrip * trailBrakeBonus * car.gripScale * upg.gripMult()

        // Yaw torque from steering + natural rear tail swing during drift
        val dirSign = if (vFwd >= -0.2f) 1f else -1f
        val speedTurnAuthority = (absSpeed / 9.5f).coerceIn(0f, 1.05f)
        val driftYawBoost = if (handbrakeSlide) 1.55f else if (turningHardAtSpeed) 1.24f else 1.0f
        val targetAngVel = steerVisual * (2.65f * speedTurnAuthority * driftYawBoost) * dirSign

        // Heavy rotational inertia: smooth damped angular velocity (tail swings with real weight!)
        val yawResponse = if (handbrakeSlide) 4.4f else 5.2f
        angularVel += (targetAngVel - angularVel) * min(1f, yawResponse * dt)
        // Slight rear oversteer self-alignment when counter-steering
        if (abs(input.steer) < 0.05f) {
            angularVel *= (1f - 3.6f * dt).coerceIn(0f, 1f)
        }
        heading += angularVel * dt

        // Centrifugal sideways slide force kicks the back out toward the outside of the turn!
        val centrifugal = vFwd * angularVel
        vLat += centrifugal * 0.78f * dt
        // Apply tire lateral friction resisting sideways slide
        val latDamp = min(1f, effectiveGrip * dt)
        vLat *= (1f - latDamp)

        // Subtle power-slide extra push when on throttle in a drift (feels like RWD/AWD tuner!)
        if (isDrifting && input.throttle > 0.25f) {
            vLat += (if (angularVel > 0f) 1f else -1f) * 1.9f * dt
            vFwd *= (1f - 0.14f * dt)
        }

        // Convert back to world velocity
        val newFwdX = sin(heading)
        val newFwdZ = cos(heading)
        val newRightX = -cos(heading)
        val newRightZ = sin(heading)
        velX = newFwdX * vFwd + newRightX * vLat
        velZ = newFwdZ * vFwd + newRightZ * vLat

        // Integrate position
        posX += velX * dt
        posZ += velZ * dt

        // World boundary & water canal guardrails (keep car on land or arched bridge!)
        val bound = CityLayout.WORLD_HALF - 40f
        if (posX < -bound) { posX = -bound; velX = abs(velX) * 0.35f; bump(0.4f) }
        if (posX > bound) { posX = bound; velX = -abs(velX) * 0.35f; bump(0.4f) }
        if (posZ > 720f) { posZ = 720f; velZ = -abs(velZ) * 0.35f; bump(0.4f) }
        if (posZ < CityLayout.WATER_EDGE_SOUTH + 10f) {
            posZ = CityLayout.WATER_EDGE_SOUTH + 10f
            velZ = abs(velZ) * 0.35f
            bump(0.5f)
        }
        // Canal seawall unless crossing either bridge!
        if (posZ > CityLayout.CANAL_Z_SOUTH && posZ < CityLayout.CANAL_Z_NORTH) {
            if (!CityLayout.isOnBridgeDeck(posX, posZ)) {
                val dNorth = abs(posZ - CityLayout.CANAL_Z_NORTH)
                val dSouth = abs(posZ - CityLayout.CANAL_Z_SOUTH)
                if (dNorth < dSouth) {
                    posZ = CityLayout.CANAL_Z_NORTH + 1.0f
                    velZ = max(velZ, 2f)
                } else {
                    posZ = CityLayout.CANAL_Z_SOUTH - 1.0f
                    velZ = min(velZ, -2f)
                }
                bump(0.45f)
            } else {
                // Bridge side guardrails
                val bridgeCx = if (abs(posX - CityLayout.BRIDGE_X) < 200f) CityLayout.BRIDGE_X else CityLayout.BRIDGE2_X
                val maxRail = CityLayout.BRIDGE_HALF_W - 1.15f
                if (posX < bridgeCx - maxRail) {
                    posX = bridgeCx - maxRail; velX = abs(velX) * 0.25f; bump(0.28f)
                } else if (posX > bridgeCx + maxRail) {
                    posX = bridgeCx + maxRail; velX = -abs(velX) * 0.25f; bump(0.28f)
                }
            }
        }

        // Building AABB sliding collision (never snags corners!)
        val carR = if (car.category == VehicleCategory.LUXURY_SUV) 1.85f else 1.65f
        for (i in colliders.indices) {
            val box = colliders[i]
            val closestX = posX.coerceIn(box.minX, box.maxX)
            val closestZ = posZ.coerceIn(box.minZ, box.maxZ)
            val dx = posX - closestX
            val dz = posZ - closestZ
            val distSq = dx * dx + dz * dz
            if (distSq < carR * carR) {
                val dist = sqrt(distSq)
                val nx: Float
                val nz: Float
                val pen: Float
                if (dist > 0.001f) {
                    nx = dx / dist; nz = dz / dist; pen = carR - dist
                } else {
                    nx = 0f; nz = 1f; pen = carR
                }
                posX += nx * pen
                posZ += nz * pen
                val vn = velX * nx + velZ * nz
                if (vn < 0f) {
                    velX -= nx * vn * 1.25f
                    velZ -= nz * vn * 1.25f
                    velX *= 0.88f
                    velZ *= 0.88f
                    if (abs(vn) > 3f) {
                        val s = (abs(vn) / 30f).coerceIn(0.15f, 0.95f)
                        bump(s, closestX, posY + 0.6f, closestZ)
                    }
                }
            }
        }

        // Real vehicle-to-vehicle collisions against AI racers and ambient traffic
        resolveVehicleCollisions(aiRacers, carR)

        // Follow smooth bridge arch elevation
        val targetY = CityLayout.bridgeDeckY(posX, posZ)
        posY += (targetY - posY) * min(1f, 18f * dt)

        // Update derived gauges
        speedMs = sqrt(velX * velX + velZ * velZ)
        wheelSpin += (vFwd / 0.35f) * dt
        val fwdAccel = (vFwd - prevForwardSpeed) / dt
        prevForwardSpeed = vFwd
        val latAccel = centrifugal
        prevLatAccel += (latAccel - prevLatAccel) * min(1f, 10f * dt)

        // Weight-transfer body pitch & roll springs
        val targetPitch = (-fwdAccel * 0.0042f).coerceIn(-0.075f, 0.055f)
        val targetRoll = (prevLatAccel * 0.0045f).coerceIn(-0.095f, 0.095f)
        pitchVisual += (targetPitch - pitchVisual) * min(1f, 9f * dt)
        rollVisual += (targetRoll - rollVisual) * min(1f, 9f * dt)

        // Gear & RPM curve
        gear = when {
            vFwd < -0.5f -> "R"
            speedKmh < 42f -> "1"
            speedKmh < 82f -> "2"
            speedKmh < 126f -> "3"
            speedKmh < 174f -> "4"
            speedKmh < 224f -> "5"
            else -> "6"
        }
        val gearBase = when (gear) {
            "1" -> 0f; "2" -> 36f; "3" -> 76f; "4" -> 118f; "5" -> 166f; "6" -> 212f; else -> 0f
        }
        val gearSpan = when (gear) {
            "1" -> 45f; "2" -> 48f; "3" -> 52f; "4" -> 58f; "5" -> 60f; "6" -> 90f; else -> 45f
        }
        val targetRpm = if (gear == "R") (abs(vFwd) / 18f).coerceIn(0.12f, 0.9f)
        else (0.14f + ((speedKmh - gearBase) / gearSpan) * 0.84f).coerceIn(0.12f, 1.0f)
        rpmNorm += (targetRpm - rpmNorm) * min(1f, 12f * dt)

        // Drift detection & scoring
        lateralSlip = (slipRatio * 2.2f).coerceIn(0f, 1f)
        val moveAngle = if (speedMs > 2.5f) atan2(velX, velZ) else heading
        var dAng = moveAngle - heading
        while (dAng > Math.PI) dAng -= (2.0 * Math.PI).toFloat()
        while (dAng < -Math.PI) dAng += (2.0 * Math.PI).toFloat()
        driftAngleDeg = (abs(Math.toDegrees(dAng.toDouble())).toInt()).coerceIn(0, 90)

        val activelySliding = speedKmh > 26f && driftAngleDeg >= 10
        if (activelySliding) {
            isDrifting = true
            driftGrace = 0.65f
            driftTime += dt
            driftMultiplier = (1f + (driftTime / 2.2f)).coerceAtMost(5.0f)
            val rate = (driftAngleDeg * 2.2f + speedKmh * 0.9f) * driftMultiplier
            // Accumulate as Float so 120 Hz sub-ticks never round down to 0!
            liveDriftAccum += rate * dt
            liveDriftPoints = liveDriftAccum.toInt()
        } else {
            isDrifting = false
            if (driftGrace > 0f) {
                driftGrace -= dt
            } else if (liveDriftPoints > 0) {
                // Bank completed drift combo!
                totalDriftScore += liveDriftPoints
                if (liveDriftPoints > bestDriftScore) bestDriftScore = liveDriftPoints
                lastBankedToast = liveDriftPoints
                toastTimer = 1.9f
                liveDriftAccum = 0f
                liveDriftPoints = 0
                driftMultiplier = 1f
                driftTime = 0f
            }
        }
        if (toastTimer > 0f) {
            toastTimer -= dt
            if (toastTimer <= 0f) lastBankedToast = 0
        }

        shakeAmount *= (1f - 7.5f * dt).coerceIn(0f, 1f)
    }

    private fun resolveVehicleCollisions(aiRacers: List<AiRacer>, playerR: Float) {
        val otherR = 1.55f
        val minDist = playerR + otherR
        val minDistSq = minDist * minDist

        // 1. Player vs TrafficCars
        for (i in traffic.indices) {
            val c = traffic[i]
            val dx = posX - c.x
            val dz = posZ - c.z
            val dSq = dx * dx + dz * dz
            if (dSq >= minDistSq || dSq < 0.0001f) continue
            val d = sqrt(dSq)
            val nx = dx / d
            val nz = dz / d
            val pen = minDist - d
            posX += nx * pen
            posZ += nz * pen
            val cVx = sin(c.yaw) * c.speed
            val cVz = cos(c.yaw) * c.speed
            val relVx = velX - cVx
            val relVz = velZ - cVz
            val relVn = relVx * nx + relVz * nz
            if (relVn < 0f) {
                val impulse = -1.32f * relVn
                velX += nx * impulse * 0.65f
                velZ += nz * impulse * 0.65f
                velX *= 0.90f
                velZ *= 0.90f
                val strength = (abs(relVn) / 28f).coerceIn(0.18f, 1.0f)
                bump(strength, (posX + c.x) * 0.5f, posY + 0.65f, (posZ + c.z) * 0.5f)
            }
        }

        // 2. Player vs AI Racers (two-way separation & momentum exchange)
        for (i in aiRacers.indices) {
            val ai = aiRacers[i]
            val dx = posX - ai.x
            val dz = posZ - ai.z
            val dSq = dx * dx + dz * dz
            if (dSq >= minDistSq || dSq < 0.0001f) continue
            val d = sqrt(dSq)
            val nx = dx / d
            val nz = dz / d
            val pen = minDist - d
            posX += nx * pen * 0.55f
            posZ += nz * pen * 0.55f
            ai.x -= nx * pen * 0.45f
            ai.z -= nz * pen * 0.45f
            val relVx = velX - ai.velX
            val relVz = velZ - ai.velZ
            val relVn = relVx * nx + relVz * nz
            if (relVn < 0f) {
                val j = -1.25f * relVn * 0.5f
                velX += nx * j
                velZ += nz * j
                ai.velX -= nx * j
                ai.velZ -= nz * j
                val strength = (abs(relVn) / 26f).coerceIn(0.18f, 1.0f)
                bump(strength, (posX + ai.x) * 0.5f, posY + 0.65f, (posZ + ai.z) * 0.5f)
            }
        }
    }

    private fun bump(
        strength: Float,
        hitX: Float = posX,
        hitY: Float = posY + 0.6f,
        hitZ: Float = posZ,
    ) {
        val clamped = strength.coerceIn(0f, 1f)
        shakeAmount = max(shakeAmount, clamped * 0.42f)
        if (collisionCooldown <= 0f) {
            damageNorm = (damageNorm + clamped * 0.14f).coerceIn(0f, 1f)
            lastImpactStrength = max(lastImpactStrength, clamped)
            onCollisionSpark(hitX, hitY, hitZ, clamped)
            onImpact(clamped)
            collisionCooldown = 0.18f
            // Heavy hits trigger crisp cinematic slow-motion (never breaks race clock!)
            if (clamped >= 0.55f && slowMoTimer <= 0.1f) {
                slowMoTimer = 1.05f
            }
        }
    }
}
