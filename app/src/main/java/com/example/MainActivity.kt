package com.example

import android.opengl.GLSurfaceView
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.game.CarInput
import com.example.game.CarSpec
import com.example.game.CityRenderer
import com.example.game.GraphicsQuality
import com.example.game.HudSnapshot
import com.example.game.LocalPrefs
import com.example.game.PhysicsEngine
import com.example.game.RaceMode
import com.example.game.WorldRegion
import com.example.game.SynthAudioEngine
import com.example.game.WeatherMode
import com.example.ui.GameHud
import com.example.ui.StartMenuOverlay
import com.example.ui.TouchControl
import com.example.ui.TouchDriveState
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private lateinit var prefs: LocalPrefs
    private lateinit var audio: SynthAudioEngine
    private lateinit var carInput: CarInput
    private lateinit var physics: PhysicsEngine
    private lateinit var renderer: CityRenderer
    private var glView: GLSurfaceView? = null

    private val hudFlow = MutableStateFlow(HudSnapshot())
    private val heldKeys = HashSet<Int>()

    private var touchDrive by mutableStateOf(TouchDriveState())
    private var isMuted by mutableStateOf(false)
    private var showKeysDialog by mutableStateOf(false)
    private var inMenu by mutableStateOf(true)
    private var selectedCar by mutableStateOf(CarSpec.KAZE_GTX)
    private var weatherMode by mutableStateOf(WeatherMode.DYNAMIC)
    private var selectedRaceMode by mutableStateOf(RaceMode.STREET_CIRCUIT)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        prefs = LocalPrefs(this)
        isMuted = prefs.isMuted
        selectedCar = prefs.savedCar
        weatherMode = prefs.savedWeather

        audio = SynthAudioEngine().apply { muted = isMuted }
        carInput = CarInput()
        physics = PhysicsEngine(onImpact = { strength -> audio.triggerImpact(strength) }).apply {
            bestDriftScore = prefs.bestDriftScore
            activeCar = selectedCar
        }

        val initialCamera = prefs.savedCamera
        val initialQuality = prefs.savedGraphicsQuality
        hudFlow.value = HudSnapshot(
            bestDriftScore = prefs.bestDriftScore,
            cameraView = initialCamera,
            selectedCar = selectedCar,
            weatherMode = weatherMode,
            graphicsQuality = initialQuality,
            ultraGraphics = initialQuality != GraphicsQuality.LOW,
        )

        renderer = CityRenderer(
            physics = physics,
            input = carInput,
            audio = audio,
            initialCamera = initialCamera,
            onHudUpdate = { snapshot ->
                if (snapshot.bestDriftScore > prefs.bestDriftScore) {
                    prefs.bestDriftScore = snapshot.bestDriftScore
                }
                hudFlow.value = snapshot
            },
        ).apply {
            this.selectedCar = this@MainActivity.selectedCar
            this.weatherMode = this@MainActivity.weatherMode
            this.graphicsQuality = initialQuality
            this.inMenu = true
            startPrebuild()
        }

        setContent {
            MyApplicationTheme {
                val hud by hudFlow.collectAsStateWithLifecycle()
                Box(modifier = Modifier.fillMaxSize()) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            GLSurfaceView(ctx).apply {
                                setEGLContextClientVersion(2)
                                preserveEGLContextOnPause = true
                                isFocusable = true
                                isFocusableInTouchMode = true
                                setRenderer(renderer)
                                renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                                glView = this
                            }
                        },
                    )

                    if (inMenu) {
                        StartMenuOverlay(
                            selectedCar = selectedCar,
                            weatherMode = weatherMode,
                            bestDriftScore = maxOf(hud.bestDriftScore, prefs.bestDriftScore),
                            isMuted = isMuted,
                            selectedRaceMode = selectedRaceMode,
                            onCycleRaceMode = ::cycleRaceMode,
                            onSelectCar = ::selectCar,
                            onSelectWeather = ::selectWeather,
                            onToggleMute = ::toggleMute,
                            onStartDrive = ::startDriving,
                            onStartRace = ::startStreetRace,
                            onStartTour = {
                                inMenu = false
                                renderer.inMenu = false
                                renderer.tourMode = true
                                hudFlow.value = hudFlow.value.copy(tourActive = true)
                            },
                        )
                    } else {
                        GameHud(
                            hud = hud,
                            isMuted = isMuted,
                            showKeysDialog = showKeysDialog,
                            touchState = touchDrive,
                            onTouchControl = { control, pressed ->
                                touchDrive = when (control) {
                                    TouchControl.LEFT -> touchDrive.copy(left = pressed)
                                    TouchControl.RIGHT -> touchDrive.copy(right = pressed)
                                    TouchControl.GAS -> touchDrive.copy(gas = pressed)
                                    TouchControl.BRAKE -> touchDrive.copy(brake = pressed)
                                    TouchControl.HANDBRAKE -> touchDrive.copy(handbrake = pressed)
                                    TouchControl.NITRO -> touchDrive.copy(nitro = pressed)
                                }
                                syncMergedInput()
                            },
                            onCycleCamera = ::cycleCamera,
                            onToggleGraphics = ::toggleGraphics,
                            onToggleTour = ::toggleTour,
                            onOpenMenu = ::openMenu,
                            onResetCar = ::resetCar,
                            onToggleMute = ::toggleMute,
                            onToggleKeysDialog = { showKeysDialog = it },
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        glView?.onResume()
        audio.start()
    }

    override fun onPause() {
        super.onPause()
        heldKeys.clear()
        touchDrive = TouchDriveState()
        carInput.clear()
        glView?.onPause()
        audio.stop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (code == KeyEvent.KEYCODE_T && event.repeatCount == 0) {
                toggleTour()
                return true
            }
            if (code == KeyEvent.KEYCODE_ESCAPE && event.repeatCount == 0) {
                if (renderer.tourMode) {
                    toggleTour()
                } else if (showKeysDialog) {
                    showKeysDialog = false
                } else {
                    openMenu()
                }
                return true
            }
            if (inMenu && (code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_SPACE) && event.repeatCount == 0) {
                startDriving()
                return true
            }
            if (!inMenu && isDrivingKey(code)) {
                if (renderer.tourMode) toggleTour()
                heldKeys.add(code)
                syncMergedInput()
                return true
            }
            if (event.repeatCount == 0) {
                when (code) {
                    KeyEvent.KEYCODE_C -> {
                        cycleCamera()
                        return true
                    }
                    KeyEvent.KEYCODE_G -> {
                        toggleGraphics()
                        return true
                    }
                    KeyEvent.KEYCODE_R -> {
                        resetCar()
                        return true
                    }
                    KeyEvent.KEYCODE_M -> {
                        toggleMute()
                        return true
                    }
                    KeyEvent.KEYCODE_H -> {
                        if (!inMenu) showKeysDialog = !showKeysDialog
                        return true
                    }
                }
            }
        } else if (event.action == KeyEvent.ACTION_UP) {
            if (isDrivingKey(code)) {
                heldKeys.remove(code)
                syncMergedInput()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun isDrivingKey(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_W,
        KeyEvent.KEYCODE_DPAD_UP,
        KeyEvent.KEYCODE_S,
        KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_A,
        KeyEvent.KEYCODE_DPAD_LEFT,
        KeyEvent.KEYCODE_D,
        KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_SPACE,
        KeyEvent.KEYCODE_SHIFT_LEFT,
        KeyEvent.KEYCODE_SHIFT_RIGHT,
        -> true
        else -> false
    }

    private fun syncMergedInput() {
        val keyGas = KeyEvent.KEYCODE_W in heldKeys || KeyEvent.KEYCODE_DPAD_UP in heldKeys
        val keyBrake = KeyEvent.KEYCODE_S in heldKeys || KeyEvent.KEYCODE_DPAD_DOWN in heldKeys
        val keyLeft = KeyEvent.KEYCODE_A in heldKeys || KeyEvent.KEYCODE_DPAD_LEFT in heldKeys
        val keyRight = KeyEvent.KEYCODE_D in heldKeys || KeyEvent.KEYCODE_DPAD_RIGHT in heldKeys
        val keyDrift = KeyEvent.KEYCODE_SPACE in heldKeys
        val keyNitro = KeyEvent.KEYCODE_SHIFT_LEFT in heldKeys || KeyEvent.KEYCODE_SHIFT_RIGHT in heldKeys

        val gas = keyGas || touchDrive.gas
        val brake = keyBrake || touchDrive.brake
        val left = keyLeft || touchDrive.left
        val right = keyRight || touchDrive.right

        carInput.throttle = if (gas) 1f else 0f
        carInput.brake = if (brake) 1f else 0f
        carInput.steer = when {
            left && !right -> -1f
            right && !left -> 1f
            else -> 0f
        }
        carInput.handbrake = keyDrift || touchDrive.handbrake
        carInput.nitro = keyNitro || touchDrive.nitro
    }

    private fun selectCar(car: CarSpec) {
        selectedCar = car
        prefs.savedCar = car
        renderer.selectedCar = car
        physics.activeCar = car
        hudFlow.value = hudFlow.value.copy(selectedCar = car)
    }

    private fun selectWeather(mode: WeatherMode) {
        weatherMode = mode
        prefs.savedWeather = mode
        renderer.weatherMode = mode
        hudFlow.value = hudFlow.value.copy(weatherMode = mode)
    }

    private fun startDriving() {
        renderer.stopRace()
        inMenu = false
        renderer.inMenu = false
        renderer.tourMode = false
        hudFlow.value = hudFlow.value.copy(tourActive = false)
    }

    private fun cycleRaceMode() {
        val modes = RaceMode.entries
        selectedRaceMode = modes[(modes.indexOf(selectedRaceMode) + 1) % modes.size]
    }

    private fun startStreetRace() {
        renderer.startRace(selectedRaceMode, WorldRegion.DUBAI)
        inMenu = false
        renderer.inMenu = false
        renderer.tourMode = false
        hudFlow.value = hudFlow.value.copy(tourActive = false)
    }

    private fun openMenu() {
        renderer.stopRace()
        heldKeys.clear()
        touchDrive = TouchDriveState()
        carInput.clear()
        showKeysDialog = false
        renderer.tourMode = false
        inMenu = true
        renderer.inMenu = true
        hudFlow.value = hudFlow.value.copy(tourActive = false)
    }

    private fun toggleTour() {
        val next = !renderer.tourMode
        if (next && inMenu) {
            inMenu = false
            renderer.inMenu = false
        }
        heldKeys.clear()
        touchDrive = TouchDriveState()
        carInput.clear()
        renderer.tourMode = next
        hudFlow.value = hudFlow.value.copy(tourActive = next)
    }

    private fun cycleCamera() {
        val next = renderer.cameraView.next()
        renderer.cameraView = next
        prefs.savedCamera = next
        hudFlow.value = hudFlow.value.copy(cameraView = next)
    }

    private fun toggleGraphics() {
        val next = renderer.graphicsQuality.next()
        renderer.graphicsQuality = next
        prefs.savedGraphicsQuality = next
        hudFlow.value = hudFlow.value.copy(
            graphicsQuality = next,
            ultraGraphics = next != GraphicsQuality.LOW,
        )
    }

    private fun resetCar() {
        renderer.resetRequested = true
    }

    private fun toggleMute() {
        val next = !isMuted
        isMuted = next
        audio.muted = next
        prefs.isMuted = next
    }

    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}
