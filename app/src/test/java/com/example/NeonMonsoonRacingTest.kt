package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.game.CarInput
import com.example.game.CarSpec
import com.example.game.CarUpgrades
import com.example.game.CityAndCarMeshes
import com.example.game.CityLayout
import com.example.game.GameMode
import com.example.game.GlMesh
import com.example.game.GltfLoader
import com.example.game.LocalPrefs
import com.example.game.PhysicsEngine
import com.example.game.RaceManager
import com.example.game.RaceResultRecord
import com.example.game.ReplayCamera
import com.example.game.ReplaySystem
import com.example.game.TimeOfDay
import com.example.game.TrackCatalog
import com.example.game.VehicleCategory
import com.example.game.WorldLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NeonMonsoonRacingTest {

    @Test
    fun `nitro boost drains tank, increases speed, and upgrades scale performance`() {
        val dt = 1f / 60f
        val pStock = PhysicsEngine().apply {
            activeCar = CarSpec.KAZE_GTX
            activeUpgrades = CarUpgrades()
            posX = 40f // open clear strip away from lane traffic
        }
        val pUpgraded = PhysicsEngine().apply {
            activeCar = CarSpec.KAZE_GTX
            activeUpgrades = CarUpgrades(engine = 3, turbo = 3, grip = 3, nitro = 3)
            posX = 40f
        }
        val gas = CarInput().apply { throttle = 1f; nitro = true }
        for (i in 0 until 180) {
            pStock.update(dt, gas)
            pUpgraded.update(dt, gas)
        }
        assertTrue("Nitro must drain while active", pStock.nitroNorm < 0.9f)
        assertTrue("Upgraded nitro tank must drain slower (${pUpgraded.nitroNorm} vs ${pStock.nitroNorm})", pUpgraded.nitroNorm > pStock.nitroNorm)
        assertTrue("Upgraded engine/turbo must accelerate faster (${pUpgraded.speedMs} vs ${pStock.speedMs})", pUpgraded.speedMs > pStock.speedMs)

        // Coast without nitro to verify recharge
        val nitroAfterBoost = pStock.nitroNorm
        val coast = CarInput()
        for (i in 0 until 180) pStock.update(dt, coast)
        assertTrue("Nitro must recharge when inactive", pStock.nitroNorm > nitroAfterBoost)
    }

    @Test
    fun `vehicle-to-vehicle collision sparks, damages, separates, and triggers recoverable slow-mo`() {
        var sparkCalls = 0
        var lastSparkStrength = 0f
        val physics = PhysicsEngine(
            onCollisionSpark = { _, _, _, s ->
                sparkCalls++
                lastSparkStrength = s
            },
        )
        val raceManager = RaceManager()
        raceManager.startRace(GameMode.DRAG, WorldLocation.DUBAI, physics)

        // Place player right behind AI[0] moving fast toward it
        val ai = raceManager.aiRacers[0]
        physics.posX = ai.x
        physics.posZ = ai.z - 2.0f
        physics.heading = 0f
        physics.velX = 0f
        physics.velZ = 38f

        val gas = CarInput().apply { throttle = 1f }
        for (i in 0 until 15) {
            physics.update(1f / 60f, gas, launchLocked = false, aiRacers = raceManager.aiRacers)
        }

        assertTrue("High-speed collision must emit sparks", sparkCalls > 0)
        assertTrue("Spark strength must be positive", lastSparkStrength > 0f)
        assertTrue("Heavy impact must apply cosmetic damage", physics.damageNorm > 0f)
        assertTrue("Heavy impact must activate cinematic slow-mo", physics.slowMoTimer > 0f || physics.slowMoScale < 1f)

        // Wait enough real time for slow-mo to smoothly recover to normal speed (1.0f)
        val coast = CarInput()
        for (i in 0 until 180) {
            physics.update(1f / 60f, coast)
        }
        assertEquals("Slow-mo must recover cleanly to 0", 0f, physics.slowMoTimer, 0.01f)
        assertEquals("Slow-mo scale must return to 1.0x", 1f, physics.slowMoScale, 0.02f)
    }

    @Test
    fun `all 5 race modes start with 2x2 grid, countdown lock, AI racers, and unscaled race clock`() {
        val raceModes = GameMode.entries.filter { it.isRace }
        assertEquals(5, raceModes.size)

        for (mode in raceModes) {
            val physics = PhysicsEngine()
            val mgr = RaceManager()
            mgr.startRace(mode, WorldLocation.DUBAI, physics)

            assertTrue("$mode should be active", mgr.raceActive)
            assertFalse("$mode should not start finished", mgr.raceFinished)
            assertTrue("$mode must lock launch during countdown", mgr.isLaunchLocked())
            assertEquals(3, mgr.countdownDisplay())
            assertEquals(4, mgr.playerPosition)
            assertEquals(3, mgr.aiRacers.size)

            val track = TrackCatalog.buildTrack(mode, WorldLocation.DUBAI)
            assertTrue("$mode track needs waypoints", track.waypoints.size >= 3)

            // Verify race timer does NOT advance during countdown
            val gas = CarInput().apply { throttle = 1f }
            val startX = physics.posX
            val startZ = physics.posZ
            mgr.update(0.5f, physics)
            physics.update(0.5f, gas, launchLocked = mgr.isLaunchLocked(), aiRacers = mgr.aiRacers)
            assertEquals("Timer must stay 0 during countdown", 0f, mgr.raceTimerSec, 0.001f)
            assertEquals("Launch lock must hold car X", startX, physics.posX, 0.05f)
            assertEquals("Launch lock must hold car Z", startZ, physics.posZ, 0.05f)

            // Advance past countdown with slow-mo active — race clock must advance at REAL dt!
            for (i in 0 until 80) mgr.update(0.05f, physics)
            assertFalse("Countdown should finish after 4s", mgr.isLaunchLocked())

            physics.slowMoTimer = 1.0f
            physics.slowMoScale = 0.25f
            val tBefore = mgr.raceTimerSec
            mgr.update(0.05f, physics)
            assertEquals("Race clock must ignore slow-mo and advance by realDt", tBefore + 0.05f, mgr.raceTimerSec, 0.001f)
        }
    }

    @Test
    fun `drag race finishes cleanly with podium result, credits, and XP reward`() {
        val physics = PhysicsEngine()
        val mgr = RaceManager()
        var recorded: RaceResultRecord? = null
        mgr.startRace(GameMode.DRAG, WorldLocation.DUBAI, physics)

        // Advance past countdown
        for (i in 0 until 80) mgr.update(0.05f, physics) { recorded = it }
        assertFalse(mgr.raceFinished)

        // Drive player through every ordered waypoint to finish
        val track = mgr.activeTrack!!
        for (wp in track.waypoints) {
            physics.posX = wp.x
            physics.posZ = wp.z
            mgr.update(0.05f, physics) { recorded = it }
        }

        assertTrue("Race should be marked finished", mgr.raceFinished)
        val rec = requireNotNull(recorded) { "onRaceFinished callback must fire" }
        assertTrue("Credits reward must be positive", rec.creditsEarned >= 150)
        assertTrue("XP reward must be positive", rec.xpEarned >= 40)
        assertTrue("Position must be 1..4", rec.position in 1..4)
        assertTrue("Race time must be positive", rec.totalTimeSec > 0f)
    }

    @Test
    fun `replay system records circular frames, tracks peak impact, loops playback, and cycles 5 cameras`() {
        val physics = PhysicsEngine()
        val mgr = RaceManager()
        val replay = ReplaySystem(maxFrames = 60)

        assertFalse(replay.hasReplay())
        assertEquals(listOf("CHASE", "FRONT", "SIDE", "WIDE", "IMPACT"), ReplayCamera.entries.map { it.label })

        // Record 80 ticks (exceeding maxFrames = 60 to test circular trim)
        val gas = CarInput().apply { throttle = 1f }
        for (i in 0 until 80) {
            physics.update(1f / 30f, gas)
            val impact = if (i == 50) 0.9f else 0f
            replay.record(1f / 30f, physics, mgr, impact)
        }
        assertTrue("Buffer must cap at maxFrames", replay.frameCount() <= 60)
        assertTrue("Should be playable", replay.hasReplay())

        // Test cycling through all 5 cameras
        var cam = ReplayCamera.CHASE
        val seen = mutableSetOf(cam)
        repeat(5) {
            cam = replay.cycleCamera()
            seen.add(cam)
        }
        assertEquals(5, seen.size)

        // Playback loops cleanly without out-of-bounds
        replay.startPlayback(camera = ReplayCamera.IMPACT, focusImpact = true)
        assertTrue(replay.isPlaying)
        repeat(250) {
            val frame = replay.stepPlayback(1f / 30f)
            assertNotNull("Playback frame must never be null while playing", frame)
        }
        replay.stopPlayback()
        assertFalse(replay.isPlaying)
    }

    @Test
    fun `all 6 vehicles have distinct categories, interiors, RHD british GT, center F1, and valid extra meshes`() {
        assertEquals(6, CarSpec.entries.size)
        val cats = CarSpec.entries.map { it.category }.toSet()
        assertEquals(6, cats.size)
        assertTrue(VehicleCategory.LUXURY_SUV in cats)
        assertTrue(VehicleCategory.FORMULA in cats)

        // RHD British GT & center-seat Formula F1 cockpit offsets
        assertTrue("SORA_DRIFT must be right-hand drive (>0)", CarSpec.SORA_DRIFT.cockpitDriverX > 0.2f)
        assertEquals("ZERO_F1 must be center monocoque", 0f, CarSpec.ZERO_F1.cockpitDriverX, 0.001f)
        assertTrue("KAZE_GTX must be left-hand drive (<0)", CarSpec.KAZE_GTX.cockpitDriverX < -0.2f)
        assertTrue("SUV must sit taller than F1", CarSpec.APEX_LUX_SUV.cockpitEyeY > CarSpec.ZERO_F1.cockpitEyeY + 0.4f)

        // Extra meshes build cleanly with 11-float layout and no NaNs
        val flame = CityAndCarMeshes.buildNosFlameMesh()
        val gate = CityAndCarMeshes.buildCheckpointGateMesh()
        assertTrue(flame.vertexCount > 0)
        assertTrue(gate.vertexCount > 0)
        assertEquals(11, GlMesh.FLOATS_PER_VERTEX)
        for (mesh in listOf(flame, gate)) {
            val fb = mesh.vertexBuffer.duplicate()
            fb.position(0)
            for (i in 0 until mesh.vertexCount * GlMesh.FLOATS_PER_VERTEX) {
                val v = fb.get(i)
                assertFalse("NaN/Inf in mesh float $i", v.isNaN() || v.isInfinite())
            }
        }
    }

    @Test
    fun `gltf binary loader parses valid glb with positions, normals, indices, material and rejects corrupt header`() {
        // Construct minimal valid glTF 2.0 binary (.glb) triangle in memory
        val bin = ByteBuffer.allocate(3 * 12 + 3 * 2 + 2).order(ByteOrder.LITTLE_ENDIAN) // pad to 4 bytes
        // 3 vertices (vec3 float)
        bin.putFloat(0f); bin.putFloat(0f); bin.putFloat(0f)
        bin.putFloat(1f); bin.putFloat(0f); bin.putFloat(0f)
        bin.putFloat(0f); bin.putFloat(1f); bin.putFloat(0f)
        // 3 UNSIGNED_SHORT indices
        bin.putShort(0); bin.putShort(1); bin.putShort(2)
        val binBytes = bin.array()

        val jsonStr = """
            {
              "asset": { "version": "2.0" },
              "scene": 0,
              "scenes": [ { "nodes": [ 0 ] } ],
              "nodes": [ { "mesh": 0, "scale": [ 2.0, 2.0, 2.0 ] } ],
              "materials": [ { "pbrMetallicRoughness": { "baseColorFactor": [ 0.9, 0.2, 0.3, 1.0 ] } } ],
              "meshes": [ {
                "primitives": [ {
                  "attributes": { "POSITION": 0 },
                  "indices": 1,
                  "material": 0
                } ]
              } ],
              "bufferViews": [
                { "buffer": 0, "byteOffset": 0, "byteLength": 36 },
                { "buffer": 0, "byteOffset": 36, "byteLength": 6 }
              ],
              "accessors": [
                { "bufferView": 0, "componentType": 5126, "count": 3, "type": "VEC3" },
                { "bufferView": 1, "componentType": 5123, "count": 3, "type": "SCALAR" }
              ]
            }
        """.trimIndent()
        val jsonRaw = jsonStr.toByteArray(Charsets.UTF_8)
        val jsonPad = (4 - (jsonRaw.size % 4)) % 4
        val jsonBytes = jsonRaw + ByteArray(jsonPad) { 0x20 } // space-padded per spec

        val totalLen = 12 + 8 + jsonBytes.size + 8 + binBytes.size
        val glb = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN)
        glb.putInt(0x46546C67) // "glTF"
        glb.putInt(2)          // version 2
        glb.putInt(totalLen)
        glb.putInt(jsonBytes.size)
        glb.putInt(0x4E4F534A) // "JSON"
        glb.put(jsonBytes)
        glb.putInt(binBytes.size)
        glb.putInt(0x004E4942) // "BIN\0"
        glb.put(binBytes)

        val result = GltfLoader.loadGlb(glb.array(), scale = 1.5f)
        assertEquals(3, result.mesh.vertexCount)
        assertEquals(1, result.primitiveCount)
        assertEquals(1, result.nodeCount)
        assertEquals(1, result.materialCount)

        // Check scaled vertex 1 X: 1.0 * node scale 2.0 * loader scale 1.5 = 3.0
        val fb = result.mesh.vertexBuffer.duplicate()
        assertEquals(3.0f, fb.get(GlMesh.FLOATS_PER_VERTEX), 0.01f)

        // Corrupt magic header must fail loudly
        val bad = glb.array().copyOf()
        bad[0] = 0x00
        var threw = false
        try {
            GltfLoader.loadGlb(bad)
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Corrupt GLB header must throw IllegalArgumentException", threw)
    }

    @Test
    fun `progression, unlocks, upgrades, locations, time-of-day, and mode gates persist cleanly`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = LocalPrefs(ctx)

        // Free roam always unlocked; Street Circuit & Formula gate behind career milestones
        assertTrue(prefs.isModeUnlocked(GameMode.FREE_ROAM))
        assertTrue(prefs.isModeUnlocked(GameMode.DRAG))
        assertFalse(prefs.isModeUnlocked(GameMode.STREET_CIRCUIT))
        assertFalse(prefs.isModeUnlocked(GameMode.FORMULA))

        prefs.racesCompleted = 1
        assertTrue(prefs.isModeUnlocked(GameMode.STREET_CIRCUIT))
        prefs.racesWon = 1
        assertTrue(prefs.isModeUnlocked(GameMode.FORMULA))

        // Unlock SUV and persist upgrades
        assertFalse(prefs.isCarUnlocked(CarSpec.APEX_LUX_SUV))
        prefs.unlockCar(CarSpec.APEX_LUX_SUV)
        assertTrue(prefs.isCarUnlocked(CarSpec.APEX_LUX_SUV))

        val upg = CarUpgrades(engine = 2, turbo = 1, grip = 3, nitro = 2)
        prefs.saveUpgrades(CarSpec.APEX_LUX_SUV, upg)
        assertEquals(upg, prefs.getUpgrades(CarSpec.APEX_LUX_SUV))

        // All 8 world locations & Day/Night/Auto persist
        assertEquals(8, WorldLocation.entries.size)
        assertTrue(WorldLocation.DUBAI.fullCustomMapBuilt)
        for (loc in WorldLocation.entries) {
            prefs.savedLocation = loc
            assertEquals(loc, prefs.savedLocation)
        }
        for (tod in TimeOfDay.entries) {
            prefs.savedTimeOfDay = tod
            assertEquals(tod, prefs.savedTimeOfDay)
        }

        // Best lap & race history persistence
        prefs.recordBestLap(GameMode.DRAG, WorldLocation.DUBAI, 14.5f)
        prefs.recordBestLap(GameMode.DRAG, WorldLocation.DUBAI, 12.2f)
        prefs.recordBestLap(GameMode.DRAG, WorldLocation.DUBAI, 18.0f) // slower should NOT overwrite
        assertEquals(12.2f, prefs.bestLapSec(GameMode.DRAG, WorldLocation.DUBAI), 0.01f)

        val rec = RaceResultRecord(GameMode.DRAG, WorldLocation.DUBAI, 1, 4, 12.2f, 12.2f, 600, 120, "Kaze GT-X")
        prefs.appendRaceHistory(rec)
        val hist = prefs.getRaceHistoryRecords()
        assertEquals(1, hist.size)
        assertEquals(GameMode.DRAG, hist[0].mode)
        assertEquals(600, hist[0].creditsEarned)

        prefs.playerXp = 1250
        assertEquals(3, prefs.playerLevel())
        assertTrue(CityLayout.districtOf(0f, 0f).isNotBlank())
    }
}
