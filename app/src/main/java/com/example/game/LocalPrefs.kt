package com.example.game

import android.content.Context

class LocalPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("neon_monsoon_prefs", Context.MODE_PRIVATE)

    var bestDriftScore: Int
        get() = prefs.getInt("best_drift_score", 0)
        set(value) { prefs.edit().putInt("best_drift_score", value).apply() }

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

    var savedGraphicsQuality: GraphicsQuality
        get() {
            val name = prefs.getString("graphics_quality", GraphicsQuality.ULTRA.name)
            return GraphicsQuality.entries.firstOrNull { it.name == name } ?: GraphicsQuality.ULTRA
        }
        set(value) { prefs.edit().putString("graphics_quality", value.name).apply() }
}
