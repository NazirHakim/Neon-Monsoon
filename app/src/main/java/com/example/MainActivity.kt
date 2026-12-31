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
import androidx.compose.runtime.mutableIntStateOf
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
import com.example.game.CarUpgrades
import com.example.game.CityRenderer
import com.example.game.GameMode
import com.example.game.GraphicsQuality
import com.example.game.HudSnapshot
import com.example.game.LocalPrefs
import com.example.game.PhysicsEngine
import com.example.game.RaceResultRecord
import com.example.game.ReplayCamera
import com.example.game.SynthAudioEngine
import com.example.game.TimeOfDay
import com.example.game.WeatherMode
import com.example.game.WorldLocation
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
    private var unlockedCars by mutableStateOf<Set<CarSpec>>(setOf(CarSpec.KAZE_GTX))
    private var carUpgrades by mutableStateOf(CarUpgrades())
    private var gameMode by mutableStateOf(GameMode.FREE_ROAM)
    private var worldLocation by mutableStateOf(WorldLocation.DUBAI)
    private var timeOfDay by mutableStateOf(TimeOfDay.AUTO)
    private var weatherMode by mutableStateOf(WeatherMode.DYNAMIC)
    private var credits by mutableIntStateOf(1500)
    private var playerLevel by mutableIntStateOf(1)
    private var racesWon by mutableIntStateOf(0)
    private var racesCompleted by mutableIntStateOf(0)

    @Volatile private var cachedCredits = 1500
    @Volatile private var cachedXp = 0
    @Volatile private var cachedLevel = 1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        prefs = LocalPrefs(this)
        isMuted = prefs.isMuted
        val savedCar = prefs.savedCar
        selectedCar = if (prefs.isCarUnlocked(savedCar)) savedCar else CarSpec.KAZE_GTX
        unlockedCars = CarSpec.entries.filter { prefs.isCarUnlocked(it) }.toSet()
        carUpgrades = prefs.getUpgrades(selectedCar)
        worldLocation = prefs.savedLocation
        timeOfDay = prefs.savedTimeOfDay
        weatherMode = prefs.savedWeather
        credits = prefs.credits
        playerLevel = prefs.playerLevel()
        racesWon = prefs.racesWon
        racesCompleted = prefs.racesCompleted
        cachedCredits = credits
        cachedXp = prefs.playerXp
        cachedLevel = playerLevel

        audio = SynthAudioEngine().apply { muted = isMuted }
        carInput = CarInput()
        physics = PhysicsEngine(
            onImpact = { strength -> audio.triggerImpact(strength) },
            onCollisionSpark = { x, y, z, strength ->
                if (::renderer.isInitialized) renderer.spawnImpactSparks(x, y, z, strength)
            },
        ).apply {
            bestDriftScore = prefs.bestDriftScore
            activeCar = selectedCar
            activeUpgrades = carUpgrades
        }

        val initialCamera = prefs.savedCamera
        val initialQuality = prefs.savedGraphicsQuality
        hudFlow.value = HudSnapshot(
            bestDriftScore = prefs.bestDriftScore,
            cameraView = initialCamera,
            selectedCar = selectedCar,
            gameMode = gameMode,
            location = worldLocation,
            timeOfDay = timeOfDay,
            weatherMode = weatherMode,
            credits = credits,
            playerXp = prefs.playerXp,
            playerLevel = playerLevel,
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
                hudFlow.value = snapshot.copy(
                    credits = cachedCredits,
                    playerXp = cachedXp,
                    playerLevel = cachedLevel,
                )
            },
        ).apply {
            this.selectedCar = this@MainActivity.selectedCar
            this.gameMode = this@MainActivity.gameMode
            this.worldLocation = this@MainActivity.worldLocation
            this.timeOfDay = this@MainActivity.timeOfDay
            this.weatherMode = this@MainActivity.weatherMode
            this.graphicsQuality = initialQuality
            this.inMenu = true
            this.onRaceFinished = ::handleRaceFinished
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
                        val isCarUnlocked = selectedCar in unlockedCars
                        StartMenuOverlay(
                            selectedCar = selectedCar,
                            selectedCarUnlocked = isCarUnlocked,
                            unlockedCars = unlockedCars,
                            carUpgrades = carUpgrades,
                            gameMode = gameMode,
                            location = worldLocation,
                            timeOfDay = timeOfDay,
                            weatherMode = weatherMode,
                            credits = credits,
                            playerLevel = playerLevel,
                            bestDriftScore = maxOf(hud.bestDriftScore, prefs.bestDriftScore),
                            isMuted = isMuted,
                            isModeUnlocked = { mode ->
                                when (mode) {
                                    GameMode.FREE_ROAM, GameMode.DRAG, GameMode.OVAL, GameMode.ROAD_RACE -> true
                                    GameMode.STREET_CIRCUIT -> racesCompleted >= 1
                                    GameMode.FORMULA -> racesWon >= 1 || racesCompleted >= 3
                                }
                            },
                            onSelectCar = ::selectCar,
                            onUnlockCar = ::unlockCar,
                            onUpgradeStat = ::upgradeStat,
                            onSelectMode = ::selectMode,
                            onSelectLocation = ::selectLocation,
                            onCycleTimeOfDay = ::cycleTimeOfDay,
                            onSelectWeather = ::selectWeather,
                            onToggleMute = ::toggleMute,
                            onStartDrive = ::startDriving,
                            onStartTour = {
                                inMenu = false
                                renderer.inMenu = false
                                renderer.raceManager.exitToFreeRoam()
                                renderer.replaySystem.stopPlayback()
                                renderer.tourMode = true
                                hudFlow.value = hudFlow.value.copy(tourActive = true, raceActive = false)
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
                            onCycleTimeOfDay = ::cycleTimeOfDay,
                            onToggleGraphics = ::toggleGraphics,
                            onToggleTour = ::toggleTour,
                            onOpenMenu = ::openMenu,
                            onResetCar = ::resetCar,
                            onRestartRace = ::restartRace,
                            onStartReplay = ::startReplay,
                            onStopReplay = ::stopReplay,
                            onSelectReplayCamera = ::selectReplayCamera,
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
                when {
                    renderer.replaySystem.isPlaying -> stopReplay()
                    renderer.tourMode -> toggleTour()
                    showKeysDialog -> showKeysDialog = false
                    else -> openMenu()
                }
                return true
            }
            if (inMenu && (code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_SPACE) && event.repeatCount == 0) {
                startDriving()
                return true
            }
            if (!inMenu && !renderer.replaySystem.isPlaying && isDrivingKey(code)) {
                if (renderer.tourMode) toggleTour()
                heldKeys.add(code)
                syncMergedInput()
                return true
            }
            if (event.repeatCount == 0) {
                when (code) {
                    KeyEvent.KEYCODE_C -> {
                        if (renderer.replaySystem.isPlaying) {
                            selectReplayCamera(renderer.replaySystem.cycleCamera())
                        } else {
                            cycleCamera()
                        }
                        return true
                    }
                    KeyEvent.KEYCODE_N -> {
                        cycleTimeOfDay()
                        return true
                    }
                    KeyEvent.KEYCODE_P -> {
                        if (!inMenu) {
                            if (renderer.replaySystem.isPlaying) stopReplay() else startReplay()
                        }
                        return true
                    }
                    KeyEvent.KEYCODE_G -> {
                        toggleGraphics()
                        return true
                    }
                    KeyEvent.KEYCODE_R -> {
                        if (renderer.raceManager.raceActive) restartRace() else resetCar()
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

    private fun handleRaceFinished(result: RaceResultRecord) {
        runOnUiThread {
            prefs.credits += result.creditsEarned
            prefs.playerXp += result.xpEarned
            prefs.racesCompleted += 1
            if (result.position == 1) prefs.racesWon += 1
            prefs.recordBestLap(result.mode, result.location, result.bestLapSec)
            prefs.appendRaceHistory(result)

            credits = prefs.credits
            playerLevel = prefs.playerLevel()
            racesWon = prefs.racesWon
            racesCompleted = prefs.racesCompleted
            cachedCredits = credits
            cachedXp = prefs.playerXp
            cachedLevel = playerLevel
            hudFlow.value = hudFlow.value.copy(
                credits = credits,
                playerXp = cachedXp,
                playerLevel = playerLevel,
            )
        }
    }

    private fun selectCar(car: CarSpec) {
        selectedCar = car
        if (prefs.isCarUnlocked(car)) {
            prefs.savedCar = car
        }
        val upg = prefs.getUpgrades(car)
        carUpgrades = upg
        renderer.selectedCar = car
        physics.activeCar = car
        physics.activeUpgrades = upg
        hudFlow.value = hudFlow.value.copy(selectedCar = car)
    }

    private fun unlockCar(car: CarSpec) {
        if (prefs.isCarUnlocked(car)) return
        if (prefs.credits < car.unlockCostCr) return
        prefs.credits -= car.unlockCostCr
        prefs.unlockCar(car)
        prefs.savedCar = car
        credits = prefs.credits
        cachedCredits = credits
        unlockedCars = CarSpec.entries.filter { prefs.isCarUnlocked(it) }.toSet()
        selectedCar = car
        val upg = prefs.getUpgrades(car)
        carUpgrades = upg
        renderer.selectedCar = car
        physics.activeCar = car
        physics.activeUpgrades = upg
        hudFlow.value = hudFlow.value.copy(selectedCar = car, credits = credits)
    }

    private fun upgradeStat(stat: String) {
        if (!prefs.isCarUnlocked(selectedCar)) return
        val cur = prefs.getUpgrades(selectedCar)
        val level = when (stat) {
            "engine" -> cur.engine
            "turbo" -> cur.turbo
            "grip" -> cur.grip
            "nitro" -> cur.nitro
            else -> return
        }
        val cost = (level + 1) * 400
        if (level >= 3 || prefs.credits < cost) return

        val next = when (stat) {
            "engine" -> cur.copy(engine = level + 1)
            "turbo" -> cur.copy(turbo = level + 1)
            "grip" -> cur.copy(grip = level + 1)
            "nitro" -> cur.copy(nitro = level + 1)
            else -> cur
        }
        prefs.credits -= cost
        prefs.saveUpgrades(selectedCar, next)
        credits = prefs.credits
        cachedCredits = credits
        carUpgrades = next
        physics.activeUpgrades = next
        hudFlow.value = hudFlow.value.copy(credits = credits)
    }

    private fun selectMode(mode: GameMode) {
        if (!prefs.isModeUnlocked(mode)) return
        gameMode = mode
        renderer.gameMode = mode
        hudFlow.value = hudFlow.value.copy(gameMode = mode)
    }

    private fun selectLocation(location: WorldLocation) {
        worldLocation = location
        prefs.savedLocation = location
        renderer.worldLocation = location
        hudFlow.value = hudFlow.value.copy(location = location)
    }

    private fun cycleTimeOfDay() {
        val next = timeOfDay.next()
        timeOfDay = next
        prefs.savedTimeOfDay = next
        renderer.timeOfDay = next
        hudFlow.value = hudFlow.value.copy(timeOfDay = next)
    }

    private fun selectWeather(mode: WeatherMode) {
        weatherMode = mode
        prefs.savedWeather = mode
        renderer.weatherMode = mode
        hudFlow.value = hudFlow.value.copy(weatherMode = mode)
    }

    private fun startDriving() {
        if (!prefs.isCarUnlocked(selectedCar)) return
        heldKeys.clear()
        touchDrive = TouchDriveState()
        carInput.clear()
        renderer.replaySystem.stopPlayback()
        renderer.replaySystem.clear()
        physics.activeCar = selectedCar
        physics.activeUpgrades = prefs.getUpgrades(selectedCar)
        renderer.selectedCar = selectedCar
        renderer.gameMode = gameMode
        renderer.worldLocation = worldLocation

        if (gameMode.isRace) {
            renderer.raceManager.startRace(gameMode, worldLocation, physics)
        } else {
            renderer.raceManager.exitToFreeRoam()
        }

        inMenu = false
        renderer.inMenu = false
        renderer.tourMode = false
        hudFlow.value = hudFlow.value.copy(
            tourActive = false,
            replayActive = false,
            raceActive = renderer.raceManager.raceActive,
            raceFinished = false,
            raceResult = null,
        )
    }

    private fun openMenu() {
        heldKeys.clear()
        touchDrive = TouchDriveState()
        carInput.clear()
        showKeysDialog = false
        renderer.replaySystem.stopPlayback()
        renderer.raceManager.exitToFreeRoam()
        renderer.tourMode = false
        inMenu = true
        renderer.inMenu = true
        hudFlow.value = hudFlow.value.copy(
            tourActive = false,
            replayActive = false,
            raceActive = false,
            raceFinished = false,
            raceResult = null,
        )
    }

    private fun restartRace() {
        heldKeys.clear()
        touchDrive = TouchDriveState()
        carInput.clear()
        renderer.replaySystem.stopPlayback()
        renderer.replaySystem.clear()
        if (gameMode.isRace) {
            renderer.raceManager.startRace(gameMode, worldLocation, physics)
            hudFlow.value = hudFlow.value.copy(
                replayActive = false,
                raceActive = true,
                raceFinished = false,
                raceResult = null,
            )
        } else {
            renderer.resetRequested = true
        }
    }

    private fun startReplay() {
        if (!renderer.replaySystem.hasReplay()) return
        heldKeys.clear()
        touchDrive = TouchDriveState()
        carInput.clear()
        renderer.tourMode = false
        renderer.replaySystem.startPlayback(focusImpact = !renderer.raceManager.raceFinished)
        hudFlow.value = hudFlow.value.copy(
            replayActive = true,
            replayCamera = renderer.replaySystem.activeCamera,
            tourActive = false,
        )
    }

    private fun stopReplay() {
        renderer.replaySystem.stopPlayback()
        hudFlow.value = hudFlow.value.copy(replayActive = false)
    }

    private fun selectReplayCamera(cam: ReplayCamera) {
        renderer.replaySystem.activeCamera = cam
        hudFlow.value = hudFlow.value.copy(replayCamera = cam)
    }

    private fun toggleTour() {
        val next = !renderer.tourMode
        if (next && inMenu) {
            inMenu = false
            renderer.inMenu = false
            renderer.raceManager.exitToFreeRoam()
        }
        heldKeys.clear()
        touchDrive = TouchDriveState()
        carInput.clear()
        renderer.replaySystem.stopPlayback()
        renderer.tourMode = next
        hudFlow.value = hudFlow.value.copy(tourActive = next, replayActive = false)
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
