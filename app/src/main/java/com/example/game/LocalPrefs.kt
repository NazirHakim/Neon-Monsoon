package com.example.game

import android.content.Context

class LocalPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("neon_monsoon_prefs", Context.MODE_PRIVATE)

    var bestDriftScore: Int
        get() = prefs.getInt("best_drift_score", 0)
        set(value) { prefs.edit().putInt("best_drift_score", value).apply() }

    var credits: Int
        get() = prefs.getInt("credits", 1500)
        set(value) { prefs.edit().putInt("credits", value.coerceAtLeast(0)).apply() }

    var playerXp: Int
        get() = prefs.getInt("player_xp", 0)
        set(value) { prefs.edit().putInt("player_xp", value.coerceAtLeast(0)).apply() }

    var racesWon: Int
        get() = prefs.getInt("races_won", 0)
        set(value) { prefs.edit().putInt("races_won", value.coerceAtLeast(0)).apply() }

    var racesCompleted: Int
        get() = prefs.getInt("races_completed", 0)
        set(value) { prefs.edit().putInt("races_completed", value.coerceAtLeast(0)).apply() }

    var isMuted: Boolean
        get() = prefs.getBoolean("is_muted", false)
        set(value) { prefs.edit().putBoolean("is_muted", value).apply() }

    var savedCamera: CameraView
        get() {
            val name = prefs.getString("camera_view", CameraView.CHASE.name)
            return CameraView.entries.firstOrNull { it.name == name } ?: CameraView.CHASE
        }
        set(value) { prefs.edit().putString("camera_view", value.name).apply() }

    var savedCar: CarSpec
        get() {
            val name = prefs.getString("selected_car", CarSpec.KAZE_GTX.name)
            return CarSpec.entries.firstOrNull { it.name == name } ?: CarSpec.KAZE_GTX
        }
        set(value) { prefs.edit().putString("selected_car", value.name).apply() }

    var savedWeather: WeatherMode
        get() {
            val name = prefs.getString("weather_mode", WeatherMode.DYNAMIC.name)
            return WeatherMode.entries.firstOrNull { it.name == name } ?: WeatherMode.DYNAMIC
        }
        set(value) { prefs.edit().putString("weather_mode", value.name).apply() }

    var savedTimeOfDay: TimeOfDay
        get() {
            val name = prefs.getString("time_of_day", TimeOfDay.AUTO.name)
            return TimeOfDay.entries.firstOrNull { it.name == name } ?: TimeOfDay.AUTO
        }
        set(value) { prefs.edit().putString("time_of_day", value.name).apply() }

    var savedLocation: WorldLocation
        get() {
            val name = prefs.getString("world_location", WorldLocation.DUBAI.name)
            return WorldLocation.entries.firstOrNull { it.name == name } ?: WorldLocation.DUBAI
        }
        set(value) { prefs.edit().putString("world_location", value.name).apply() }

    var savedGraphicsQuality: GraphicsQuality
        get() {
            val name = prefs.getString("graphics_quality", GraphicsQuality.ULTRA.name)
            return GraphicsQuality.entries.firstOrNull { it.name == name } ?: GraphicsQuality.ULTRA
        }
        set(value) { prefs.edit().putString("graphics_quality", value.name).apply() }

    fun isCarUnlocked(car: CarSpec): Boolean {
        if (car.unlockedByDefault) return true
        val saved = prefs.getStringSet("unlocked_cars", emptySet()) ?: emptySet()
        return car.name in saved
    }

    fun unlockCar(car: CarSpec) {
        val current = (prefs.getStringSet("unlocked_cars", emptySet()) ?: emptySet()).toMutableSet()
        current.add(car.name)
        prefs.edit().putStringSet("unlocked_cars", current).apply()
    }

    fun getUpgrades(car: CarSpec): CarUpgrades {
        val p = "upg_${car.name}_"
        return CarUpgrades(
            engine = prefs.getInt("${p}eng", 0).coerceIn(0, 3),
            turbo = prefs.getInt("${p}trb", 0).coerceIn(0, 3),
            grip = prefs.getInt("${p}grp", 0).coerceIn(0, 3),
            nitro = prefs.getInt("${p}nos", 0).coerceIn(0, 3),
        )
    }

    fun saveUpgrades(car: CarSpec, upg: CarUpgrades) {
        val p = "upg_${car.name}_"
        prefs.edit()
            .putInt("${p}eng", upg.engine.coerceIn(0, 3))
            .putInt("${p}trb", upg.turbo.coerceIn(0, 3))
            .putInt("${p}grp", upg.grip.coerceIn(0, 3))
            .putInt("${p}nos", upg.nitro.coerceIn(0, 3))
            .apply()
    }

    fun bestLapSec(mode: GameMode, location: WorldLocation): Float {
        return prefs.getFloat("bestlap_${location.name}_${mode.name}", 0f)
    }

    fun recordBestLap(mode: GameMode, location: WorldLocation, lapSec: Float) {
        if (lapSec <= 0.1f) return
        val prev = bestLapSec(mode, location)
        if (prev <= 0f || lapSec < prev) {
            prefs.edit().putFloat("bestlap_${location.name}_${mode.name}", lapSec).apply()
        }
    }

    fun appendRaceHistory(result: RaceResultRecord) {
        val existing = getRaceHistory().toMutableList()
        val entry = listOf(
            result.mode.name,
            result.location.name,
            result.position,
            result.totalRacers,
            result.totalTimeSec,
            result.bestLapSec,
            result.creditsEarned,
            result.xpEarned,
            result.carName.replace("|", "/"),
        ).joinToString("|")
        existing.add(0, entry)
        val trimmed = existing.take(10)
        prefs.edit().putString("race_history_v1", trimmed.joinToString("\n")).apply()
    }

    fun getRaceHistory(): List<String> {
        val raw = prefs.getString("race_history_v1", "") ?: ""
        return if (raw.isBlank()) emptyList() else raw.lines().filter { it.isNotBlank() }
    }

    fun getRaceHistoryRecords(): List<RaceResultRecord> = getRaceHistory().mapNotNull { line ->
        val parts = line.split("|")
        if (parts.size < 9) return@mapNotNull null
        val mode = GameMode.entries.firstOrNull { it.name == parts[0] } ?: return@mapNotNull null
        val loc = WorldLocation.entries.firstOrNull { it.name == parts[1] } ?: return@mapNotNull null
        RaceResultRecord(
            mode = mode,
            location = loc,
            position = parts[2].toIntOrNull() ?: 1,
            totalRacers = parts[3].toIntOrNull() ?: 4,
            totalTimeSec = parts[4].toFloatOrNull() ?: 0f,
            bestLapSec = parts[5].toFloatOrNull() ?: 0f,
            creditsEarned = parts[6].toIntOrNull() ?: 0,
            xpEarned = parts[7].toIntOrNull() ?: 0,
            carName = parts[8],
        )
    }

    fun isModeUnlocked(mode: GameMode): Boolean = when (mode) {
        GameMode.FREE_ROAM, GameMode.DRAG, GameMode.OVAL, GameMode.ROAD_RACE -> true
        GameMode.STREET_CIRCUIT -> racesCompleted >= 1
        GameMode.FORMULA -> racesWon >= 1 || racesCompleted >= 3
    }

    fun playerLevel(): Int = 1 + (playerXp / 500)
}
