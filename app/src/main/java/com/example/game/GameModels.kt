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

/** 4 original logo-free sports cars selectable from the start menu. */
enum class CarSpec(
    val displayName: String,
    val tagline: String,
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
) {
    KAZE_GTX(
        displayName = "Kaze GT-X",
        tagline = "Balanced Street Icon",
        bodyR = 0.04f, bodyG = 0.14f, bodyB = 0.34f,
        accentR = 0.0f, accentG = 0.94f, accentB = 1.0f,
        topSpeedMs = 74f, accelForce = 14800f, gripScale = 1.00f, enginePitchMult = 1.00f,
        speedRating = 0.80f, accelRating = 0.78f, gripRating = 0.82f,
    ),
    VALKYR_RS(
        displayName = "Valkyr RS",
        tagline = "High-Speed Track Grip",
        bodyR = 0.56f, bodyG = 0.05f, bodyB = 0.12f,
        accentR = 1.0f, accentG = 0.70f, accentB = 0.12f,
        topSpeedMs = 80f, accelForce = 16200f, gripScale = 1.14f, enginePitchMult = 1.14f,
        speedRating = 0.96f, accelRating = 0.88f, gripRating = 0.95f,
    ),
    SORA_DRIFT(
        displayName = "Sora Drift",
        tagline = "Loose Tail Slide Spec",
        bodyR = 0.74f, bodyG = 0.80f, bodyB = 0.90f,
        accentR = 1.0f, accentG = 0.18f, accentB = 0.56f,
        topSpeedMs = 72f, accelForce = 14600f, gripScale = 0.84f, enginePitchMult = 0.94f,
        speedRating = 0.76f, accelRating = 0.76f, gripRating = 0.66f,
    ),
    VOLT_APEX(
        displayName = "Volt Apex",
        tagline = "Heavy Nitro Torque",
        bodyR = 0.04f, bodyG = 0.38f, bodyB = 0.24f,
        accentR = 0.20f, accentG = 1.0f, accentB = 0.58f,
        topSpeedMs = 76f, accelForce = 17600f, gripScale = 0.98f, enginePitchMult = 0.86f,
        speedRating = 0.86f, accelRating = 0.98f, gripRating = 0.80f,
    );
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

data class TrafficBlip(val x: Float, val z: Float)

data class HudSnapshot(
    val speedKmh: Int = 0,
    val rpmNorm: Float = 0.08f,
    val gear: String = "1",
    val nitroNorm: Float = 1f,
    val isDrifting: Boolean = false,
    val isBraking: Boolean = false,
    val driftAngleDeg: Int = 0,
    val liveDriftPoints: Int = 0,
    val driftMultiplier: Float = 1f,
    val totalDriftScore: Int = 0,
    val bestDriftScore: Int = 0,
    val lastBankedToast: Int = 0,
    val districtName: String = "GLASSCORE DOWNTOWN",
    val cameraView: CameraView = CameraView.CHASE,
    val selectedCar: CarSpec = CarSpec.KAZE_GTX,
    val weatherMode: WeatherMode = WeatherMode.DYNAMIC,
    val tourActive: Boolean = false,
    val tourLandmark: String = "",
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
    val raceStatus: String = "FREE ROAM",
    val racePosition: Int = 0,
    val raceLap: Int = 0,
    val raceLaps: Int = 0,
    val raceElapsedSeconds: Float = 0f,
    val raceRegion: String = "",
)

/** Shared deterministic 1,600 m x 1,600 m city layout matching the Python prototype. */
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
