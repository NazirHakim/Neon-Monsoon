package com.example.game

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

enum class CameraView(val label: String) {
    CHASE("BEHIND"),
    HOOD("HOOD"),
    COCKPIT("INSIDE"),
    CINEMA("MOVIE");

    fun next(): CameraView {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}

enum class ReplayCamera(val label: String) {
    CHASE("CHASE"),
    FRONT("FRONT"),
    SIDE("SIDE"),
    WIDE("WIDE"),
    IMPACT("IMPACT");

    fun next(): ReplayCamera {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}

enum class TimeOfDay(val label: String) {
    DAY("DAY"),
    NIGHT("NIGHT"),
    AUTO("AUTO");

    fun next(): TimeOfDay {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}

enum class VehicleCategory(val label: String) {
    TUNER("JAPANESE TUNER"),
    EXOTIC("EXOTIC SUPERCAR"),
    BRITISH_GT("BRITISH MID-ENGINE"),
    HYPERCAR("HYPERCAR"),
    LUXURY_SUV("LUXURY OFF-ROAD SUV"),
    FORMULA("FORMULA F1");
}

enum class GameMode(
    val label: String,
    val shortLabel: String,
    val defaultLaps: Int,
    val baseRewardCr: Int,
    val baseRewardXp: Int,
    val isRace: Boolean,
) {
    FREE_ROAM("FREE ROAM", "ROAM", 0, 0, 0, false),
    DRAG("DRAG RACE", "DRAG", 1, 600, 120, true),
    OVAL("OVAL RACE", "OVAL", 3, 950, 180, true),
    ROAD_RACE("ROAD RACE", "ROAD", 2, 1150, 220, true),
    STREET_CIRCUIT("STREET CIRCUIT", "STREET", 2, 1400, 280, true),
    FORMULA("FORMULA GP", "F1 GP", 3, 2000, 400, true);
}

enum class WorldLocation(
    val displayName: String,
    val shortLabel: String,
    val tagline: String,
    val stagePriority: Int,
    val fullCustomMapBuilt: Boolean,
    val accentR: Float, val accentG: Float, val accentB: Float,
    val daySkyR: Float, val daySkyG: Float, val daySkyB: Float,
    val nightFogR: Float, val nightFogG: Float, val nightFogB: Float,
    val landmarkLabel: String,
) {
    DUBAI("Dubai", "DUBAI", "Marina & Skyline Circuit", 1, true, 0.0f, 0.90f, 1.0f, 0.42f, 0.68f, 0.96f, 0.06f, 0.10f, 0.22f, "SKYLINE TOWER"),
    TOKYO("Tokyo", "TOKYO", "Shuto Neon Express (Stage 2)", 2, false, 1.0f, 0.18f, 0.58f, 0.38f, 0.62f, 0.92f, 0.12f, 0.05f, 0.22f, "MIDNIGHT EXPRESSWAY"),
    LONDON("London", "LONDON", "Thames Rain Loop (Stage 3)", 3, false, 0.28f, 0.72f, 1.0f, 0.46f, 0.56f, 0.72f, 0.04f, 0.08f, 0.16f, "RIVER BRIDGE"),
    NEW_YORK("New York", "NYC", "Manhattan Grid Run (Stage 4)", 4, false, 1.0f, 0.72f, 0.16f, 0.40f, 0.64f, 0.92f, 0.10f, 0.08f, 0.18f, "AVENUE CANYON"),
    TORONTO("Toronto", "TORONTO", "Harbourfront Sprint (Stage 5)", 5, false, 0.92f, 0.22f, 0.32f, 0.36f, 0.66f, 0.94f, 0.05f, 0.10f, 0.20f, "BAYFRONT TOWER"),
    MUMBAI("Mumbai", "MUMBAI", "Coastal Monsoon Drive (Stage 6)", 6, false, 1.0f, 0.54f, 0.14f, 0.52f, 0.66f, 0.86f, 0.11f, 0.07f, 0.16f, "SEA LINK"),
    SHANGHAI("Shanghai", "SHANGHAI", "Pudong Cyber Ring (Stage 7)", 7, false, 0.18f, 0.96f, 0.62f, 0.40f, 0.60f, 0.88f, 0.04f, 0.12f, 0.20f, "PEARL WATERFRONT"),
    PARIS("Paris", "PARIS", "Boulevard Nocturne (Stage 8)", 8, false, 0.82f, 0.46f, 1.0f, 0.44f, 0.66f, 0.94f, 0.10f, 0.07f, 0.22f, "GRAND BOULEVARD");
}

/** 6 original logo-free vehicles spanning all requested automotive categories. */
enum class CarSpec(
    val displayName: String,
    val tagline: String,
    val category: VehicleCategory,
    val bodyR: Float,
    val bodyG: Float,
    val bodyB: Float,
    val accentR: Float,
    val accentG: Float,
    val accentB: Float,
    val topSpeedMs: Float,
    val accelForce: Float,
    val gripScale: Float,
    val enginePitchMult: Float,
    val speedRating: Float,
    val accelRating: Float,
    val gripRating: Float,
    val unlockCostCr: Int,
    val unlockedByDefault: Boolean,
    val massKg: Float,
    val cockpitEyeY: Float,
    val cockpitEyeFwd: Float,
    val cockpitDriverX: Float,
    val dashAccentR: Float,
    val dashAccentG: Float,
    val dashAccentB: Float,
    val rideHeight: Float = 0f,
) {
    KAZE_GTX(
        displayName = "Kaze GT-X",
        tagline = "Balanced Street Icon",
        category = VehicleCategory.TUNER,
        bodyR = 0.06f, bodyG = 0.20f, bodyB = 0.46f,
        accentR = 0.0f, accentG = 0.94f, accentB = 1.0f,
        topSpeedMs = 74f, accelForce = 14800f, gripScale = 1.00f, enginePitchMult = 1.00f,
        speedRating = 0.80f, accelRating = 0.78f, gripRating = 0.82f,
        unlockCostCr = 0, unlockedByDefault = true, massKg = 1420f,
        cockpitEyeY = 0.90f, cockpitEyeFwd = -0.08f, cockpitDriverX = -0.385f,
        dashAccentR = 0.0f, dashAccentG = 0.92f, dashAccentB = 1.0f,
    ),
    VALKYR_RS(
        displayName = "Valkyr RS",
        tagline = "Exotic V12 Wedge",
        category = VehicleCategory.EXOTIC,
        bodyR = 0.68f, bodyG = 0.07f, bodyB = 0.14f,
        accentR = 1.0f, accentG = 0.70f, accentB = 0.12f,
        topSpeedMs = 80f, accelForce = 16200f, gripScale = 1.14f, enginePitchMult = 1.16f,
        speedRating = 0.92f, accelRating = 0.88f, gripRating = 0.90f,
        unlockCostCr = 0, unlockedByDefault = true, massKg = 1360f,
        cockpitEyeY = 0.84f, cockpitEyeFwd = -0.05f, cockpitDriverX = -0.37f,
        dashAccentR = 1.0f, dashAccentG = 0.66f, dashAccentB = 0.12f,
    ),
    SORA_DRIFT(
        displayName = "Sora GT",
        tagline = "British Mid-Engine Coupe",
        category = VehicleCategory.BRITISH_GT,
        bodyR = 0.74f, bodyG = 0.80f, bodyB = 0.90f,
        accentR = 1.0f, accentG = 0.18f, accentB = 0.56f,
        topSpeedMs = 76f, accelForce = 15200f, gripScale = 0.90f, enginePitchMult = 0.96f,
        speedRating = 0.82f, accelRating = 0.82f, gripRating = 0.78f,
        unlockCostCr = 0, unlockedByDefault = true, massKg = 1390f,
        cockpitEyeY = 0.88f, cockpitEyeFwd = -0.07f, cockpitDriverX = 0.37f, // Right-hand drive!
        dashAccentR = 1.0f, dashAccentG = 0.24f, dashAccentB = 0.58f,
    ),
    VOLT_APEX(
        displayName = "Volt Apex",
        tagline = "Electric Hypercar Torque",
        category = VehicleCategory.HYPERCAR,
        bodyR = 0.05f, bodyG = 0.44f, bodyB = 0.28f,
        accentR = 0.20f, accentG = 1.0f, accentB = 0.58f,
        topSpeedMs = 84f, accelForce = 18000f, gripScale = 1.12f, enginePitchMult = 0.88f,
        speedRating = 0.96f, accelRating = 0.98f, gripRating = 0.92f,
        unlockCostCr = 0, unlockedByDefault = true, massKg = 1310f,
        cockpitEyeY = 0.82f, cockpitEyeFwd = -0.02f, cockpitDriverX = -0.36f,
        dashAccentR = 0.18f, dashAccentG = 1.0f, dashAccentB = 0.62f,
    ),
    APEX_LUX_SUV(
        displayName = "Titan X-SUV",
        tagline = "Luxury Off-Road Command",
        category = VehicleCategory.LUXURY_SUV,
        bodyR = 0.22f, bodyG = 0.24f, bodyB = 0.30f,
        accentR = 0.98f, accentG = 0.76f, accentB = 0.32f,
        topSpeedMs = 66f, accelForce = 16400f, gripScale = 1.08f, enginePitchMult = 0.76f,
        speedRating = 0.70f, accelRating = 0.84f, gripRating = 0.88f,
        unlockCostCr = 1200, unlockedByDefault = false, massKg = 2180f,
        cockpitEyeY = 1.38f, cockpitEyeFwd = -0.10f, cockpitDriverX = -0.44f,
        dashAccentR = 1.0f, dashAccentG = 0.78f, dashAccentB = 0.36f,
        rideHeight = 0.16f,
    ),
    ZERO_F1(
        displayName = "Apex Zero F1",
        tagline = "Open-Wheel Grand Prix",
        category = VehicleCategory.FORMULA,
        bodyR = 0.08f, bodyG = 0.10f, bodyB = 0.16f,
        accentR = 1.0f, accentG = 0.14f, accentB = 0.24f,
        topSpeedMs = 92f, accelForce = 20500f, gripScale = 1.48f, enginePitchMult = 1.34f,
        speedRating = 1.00f, accelRating = 1.00f, gripRating = 1.00f,
        unlockCostCr = 3000, unlockedByDefault = false, massKg = 798f,
        cockpitEyeY = 0.74f, cockpitEyeFwd = -0.12f, cockpitDriverX = 0.0f, // Center monocoque!
        dashAccentR = 0.0f, dashAccentG = 0.96f, dashAccentB = 0.72f,
    );
}

/** Per-car garage upgrade levels (0..3). */
data class CarUpgrades(
    val engine: Int = 0,
    val turbo: Int = 0,
    val grip: Int = 0,
    val nitro: Int = 0,
) {
    fun topSpeedMult(): Float = 1f + engine * 0.04f + turbo * 0.025f
    fun accelMult(): Float = 1f + engine * 0.06f + turbo * 0.05f
    fun gripMult(): Float = 1f + grip * 0.06f
    fun nitroDrainMult(): Float = (1f - nitro * 0.12f).coerceAtLeast(0.58f)
    fun nitroBoostMult(): Float = 1f + nitro * 0.06f
}

/** Weather presets switchable from the start menu or live HUD. */
enum class WeatherMode(val label: String, val fixedRain: Float?) {
    DYNAMIC("AUTO", null),
    LIGHT("LIGHT", 0.25f),
    HEAVY("HEAVY", 0.78f),
    STORM("STORM", 1.00f);

    fun next(): WeatherMode {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}

/** Scalable Android OpenGL ES 2.0 graphics tiers prioritizing smooth gameplay on Low. */
enum class GraphicsQuality(
    val label: String,
    val shortLabel: String,
    val level: Float,            // 0 = Low, 1 = Medium, 2 = High, 3 = Ultra
    val usePostProcess: Boolean,
    val useMotionBlur: Boolean,
    val useSkyDome: Boolean,
    val useShadows: Boolean,
    val useShadowMap: Boolean,   // 512x512 RGBA-packed depth shadow FBO (Ultra only)
    val usePlanarRefl: Boolean,  // Offscreen mirrored-camera reflection FBO (High/Ultra)
    val reflDivisor: Int,        // 4 = quarter-res (High), 2 = half-res (Ultra)
    val maxRainStreaks: Int,
) {
    LOW("LOW", "LOW", 0f, false, false, false, false, false, false, 4, 220),
    MEDIUM("MEDIUM", "MED", 1f, true, false, true, true, false, false, 4, 380),
    HIGH("HIGH", "HIGH", 2f, true, true, true, true, false, true, 4, 640),
    ULTRA("ULTRA", "ULTRA", 3f, true, true, true, true, true, true, 2, 900);

    fun next(): GraphicsQuality {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}

/** Shared lock-free input state written by UI/Keyboard and read by the 120 Hz physics loop. */
class CarInput {
    @Volatile var throttle: Float = 0f
    @Volatile var brake: Float = 0f
    @Volatile var steer: Float = 0f      // -1 = left, +1 = right
    @Volatile var handbrake: Boolean = false
    @Volatile var nitro: Boolean = false

    fun clear() {
        throttle = 0f
        brake = 0f
        steer = 0f
        handbrake = false
        nitro = false
    }
}

data class TrafficBlip(val x: Float, val z: Float, val isRacer: Boolean = false)

data class RaceResultRecord(
    val mode: GameMode,
    val location: WorldLocation,
    val position: Int,
    val totalRacers: Int,
    val totalTimeSec: Float,
    val bestLapSec: Float,
    val creditsEarned: Int,
    val xpEarned: Int,
    val carName: String,
)

data class HudSnapshot(
    val speedKmh: Int = 0,
    val rpmNorm: Float = 0.08f,
    val gear: String = "1",
    val nitroNorm: Float = 1f,
    val nitroActive: Boolean = false,
    val isDrifting: Boolean = false,
    val isBraking: Boolean = false,
    val driftAngleDeg: Int = 0,
    val liveDriftPoints: Int = 0,
    val driftMultiplier: Float = 1f,
    val totalDriftScore: Int = 0,
    val bestDriftScore: Int = 0,
    val lastBankedToast: Int = 0,
    val damageNorm: Float = 0f,
    val slowMoActive: Boolean = false,
    val districtName: String = "GLASSCORE DOWNTOWN",
    val cameraView: CameraView = CameraView.CHASE,
    val selectedCar: CarSpec = CarSpec.KAZE_GTX,
    val gameMode: GameMode = GameMode.FREE_ROAM,
    val location: WorldLocation = WorldLocation.DUBAI,
    val timeOfDay: TimeOfDay = TimeOfDay.AUTO,
    val weatherMode: WeatherMode = WeatherMode.DYNAMIC,
    val tourActive: Boolean = false,
    val tourLandmark: String = "",
    val replayActive: Boolean = false,
    val replayCamera: ReplayCamera = ReplayCamera.CHASE,
    val replayProgress: Float = 0f,
    val replayAvailable: Boolean = false,
    val raceActive: Boolean = false,
    val raceCountdownSec: Int = 0,
    val racePosition: Int = 1,
    val raceTotalRacers: Int = 4,
    val raceLap: Int = 1,
    val raceTotalLaps: Int = 1,
    val raceCheckpoint: Int = 0,
    val raceTotalCheckpoints: Int = 0,
    val raceTimerSec: Float = 0f,
    val raceFinished: Boolean = false,
    val raceResult: RaceResultRecord? = null,
    val credits: Int = 1500,
    val playerXp: Int = 0,
    val playerLevel: Int = 1,
    val playerX: Float = 6f,
    val playerZ: Float = -20f,
    val playerHeadingRad: Float = 0f,
    val fps: Int = 60,
    val physicsHz: Int = 120,
    val rainIntensity: Float = 0.55f,
    val rainLabel: String = "STEADY",
    val skyPhaseLabel: String = "DUSK",
    val graphicsQuality: GraphicsQuality = GraphicsQuality.ULTRA,
    val ultraGraphics: Boolean = true,
    val trafficBlips: List<TrafficBlip> = emptyList(),
)

/** Shared deterministic 1,600 m x 1,600 m city layout. */
object CityLayout {
    const val WORLD_HALF = 800f
    val MAIN_X = floatArrayOf(-400f, 0f, 400f)
    val MAIN_Z = floatArrayOf(-520f, -100f, 240f, 560f)
    const val MAIN_HALF_W = 12f
    const val SIDEWALK_OUTER = 17f

    val SIDE_X = floatArrayOf(-200f, 200f)
    val SIDE_Z = floatArrayOf(70f, 400f)
    const val SIDE_HALF_W = 5f

    const val CANAL_Z_SOUTH = -360f
    const val CANAL_Z_NORTH = -180f
    const val WATER_EDGE_SOUTH = -680f

    const val BRIDGE_X = 0f
    const val BRIDGE2_X = 400f
    const val BRIDGE_HALF_W = 13.5f
    const val BRIDGE_MAX_Y = 11.5f

    const val WATERFALL_X = -82f
    const val WATERFALL_Z = 145f

    fun bridgeDeckY(x: Float, z: Float): Float {
        val onBridge = abs(x - BRIDGE_X) <= BRIDGE_HALF_W + 2.5f || abs(x - BRIDGE2_X) <= BRIDGE_HALF_W + 2.5f
        if (!onBridge) return 0f
        if (z in CANAL_Z_SOUTH..CANAL_Z_NORTH) {
            val t = (z - CANAL_Z_SOUTH) / (CANAL_Z_NORTH - CANAL_Z_SOUTH)
            return sin(t * PI).toFloat() * BRIDGE_MAX_Y
        }
        return 0f
    }

    fun isWater(x: Float, z: Float): Boolean {
        if (z < WATER_EDGE_SOUTH) return true
        if (z > CANAL_Z_SOUTH && z < CANAL_Z_NORTH) return true
        return false
    }

    fun isOnBridgeDeck(x: Float, z: Float): Boolean {
        return z in CANAL_Z_SOUTH..CANAL_Z_NORTH &&
            (abs(x - BRIDGE_X) <= BRIDGE_HALF_W || abs(x - BRIDGE2_X) <= BRIDGE_HALF_W)
    }

    fun isOnMainRoad(x: Float, z: Float): Boolean {
        if (isWater(x, z) && !isOnBridgeDeck(x, z)) return false
        for (mx in MAIN_X) if (abs(x - mx) <= MAIN_HALF_W && z in WATER_EDGE_SOUTH..740f) return true
        for (mz in MAIN_Z) if (abs(z - mz) <= MAIN_HALF_W && x in -700f..700f) return true
        return false
    }

    fun isOnSideStreet(x: Float, z: Float): Boolean {
        if (z <= CANAL_Z_NORTH || z > 580f) return false
        for (sx in SIDE_X) if (abs(x - sx) <= SIDE_HALF_W && z in -100f..560f) return true
        for (sz in SIDE_Z) if (abs(z - sz) <= SIDE_HALF_W && x in -400f..400f) return true
        return false
    }

    fun districtOf(x: Float, z: Float): String {
        if (z <= CANAL_Z_NORTH) return "HARBOR DOCKS"
        return if (x < 0f) "GLASSCORE DOWNTOWN" else "LANTERN MARKET"
    }
}
