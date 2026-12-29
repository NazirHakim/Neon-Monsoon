package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.game.CarInput
import com.example.game.CarSpec
import com.example.game.CityAndCarMeshes
import com.example.game.CityLayout
import com.example.game.LocalPrefs
import com.example.game.MovieTourPath
import com.example.game.PhysicsEngine
import com.example.game.SynthAudioEngine
import com.example.game.WeatherMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NeonMonsoonFullTest {

    private fun rms(samples: ShortArray): Double {
        var sumSq = 0.0
        for (s in samples) sumSq += s.toDouble() * s.toDouble()
        return sqrt(sumSq / samples.size)
    }

    private fun zeroCrossings(samples: ShortArray): Int {
        var zc = 0
        for (i in 1 until samples.size) {
            if ((samples[i - 1] < 0 && samples[i] >= 0) || (samples[i - 1] >= 0 && samples[i] < 0)) zc++
        }
        return zc
    }

    @Test
    fun `start menu persists all 4 cars and weather modes`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = LocalPrefs(ctx)

        assertEquals(4, CarSpec.entries.size)
        for (car in CarSpec.entries) {
            prefs.savedCar = car
            assertEquals(car, prefs.savedCar)
        }
        for (weather in WeatherMode.entries) {
            prefs.savedWeather = weather
            assertEquals(weather, prefs.savedWeather)
        }
        prefs.bestDriftScore = 4250
        assertEquals(4250, prefs.bestDriftScore)
    }

    @Test
    fun `code-only procedural audio responds to speed, drift, rain, traffic and city hum`() {
        val audio = SynthAudioEngine()
        val bufLow = ShortArray(2048)
        val bufHigh = ShortArray(2048)

        // 1. Engine pitch strictly rises as speed & RPM climb
        audio.synthesizeBlock(
            out = bufLow, state = SynthAudioEngine.DspState(),
            rpm = 0.14f, speedFraction = 0.05f, throttleIn = 0.1f,
            slip = 0f, rain = 0f, trafficProx = 0f, doppler = 0f, nitro = false, impact = 0f,
        )
        audio.synthesizeBlock(
            out = bufHigh, state = SynthAudioEngine.DspState(),
            rpm = 0.92f, speedFraction = 0.95f, throttleIn = 1.0f,
            slip = 0f, rain = 0f, trafficProx = 0f, doppler = 0f, nitro = false, impact = 0f,
        )
        assertTrue(
            "Expected higher engine frequency at high speed (${zeroCrossings(bufHigh)} vs ${zeroCrossings(bufLow)})",
            zeroCrossings(bufHigh) > zeroCrossings(bufLow) * 2,
        )

        // 2. Tire noise increases energy during a drift
        val noDrift = ShortArray(2048)
        val fullDrift = ShortArray(2048)
        audio.synthesizeBlock(noDrift, SynthAudioEngine.DspState(), 0.5f, 0.5f, 0.7f, 0.0f, 0.2f, 0f, 0f, false, 0f)
        audio.synthesizeBlock(fullDrift, SynthAudioEngine.DspState(), 0.5f, 0.5f, 0.7f, 0.9f, 0.2f, 0f, 0f, false, 0f)
        assertTrue("Drift tire noise must increase RMS", rms(fullDrift) > rms(noDrift) * 1.15)

        // 3. Rain scales from light drizzle to storm
        val lightRain = ShortArray(2048)
        val stormRain = ShortArray(2048)
        audio.synthesizeBlock(lightRain, SynthAudioEngine.DspState(), 0.1f, 0f, 0f, 0f, 0.25f, 0f, 0f, false, 0f, inMenu = true)
        audio.synthesizeBlock(stormRain, SynthAudioEngine.DspState(), 0.1f, 0f, 0f, 0f, 1.0f, 0f, 0f, false, 0f, inMenu = true)
        assertTrue("Storm rain must be louder than light drizzle", rms(stormRain) > rms(lightRain) * 1.1)

        // 4. Passing traffic Doppler whoosh boosts audio clearly
        val noTraffic = ShortArray(2048)
        val passingTraffic = ShortArray(2048)
        audio.synthesizeBlock(noTraffic, SynthAudioEngine.DspState(), 0.3f, 0.3f, 0.3f, 0f, 0.2f, 0.0f, 0f, false, 0f)
        audio.synthesizeBlock(passingTraffic, SynthAudioEngine.DspState(), 0.3f, 0.3f, 0.3f, 0f, 0.2f, 0.95f, 0.8f, false, 0f)
        assertTrue("Passing traffic whoosh must raise RMS", rms(passingTraffic) > rms(noTraffic) * 1.08)

        // 5. Low city hum is audible even parked in menu with quiet rain + zero clipping at max load
        assertTrue("Low city hum must be non-silent in menu", rms(lightRain) > 120.0)
        val extreme = ShortArray(2048)
        audio.synthesizeBlock(extreme, SynthAudioEngine.DspState(), 1.1f, 1.1f, 1f, 1f, 1f, 1f, 1f, true, 1f)
        for (s in extreme) {
            assertTrue("Sample clipped: $s", abs(s.toInt()) <= 32767)
        }
    }

    @Test
    fun `full 2-minute drive from menu through all 4 cars and drifts stays solid`() {
        val physics = PhysicsEngine()
        // Populate real city colliders so collision handling is tested too!
        CityAndCarMeshes.buildCityMesh(physics)
        assertTrue("City should populate building colliders", physics.colliders.size > 100)

        val input = CarInput()
        var maxSpeedKmh = 0f
        var sawReverse = false
        var sawHighGear = false
        var maxTrafficWhoosh = 0f
        var sawBridgeElevation = false

        // Simulate 120 full seconds @ 60 Hz outer ticks (= 14,400 fixed 120 Hz physics ticks!)
        val dt = 1f / 60f
        val totalFrames = 120 * 60
        for (f in 0 until totalFrames) {
            val sec = f / 60f

            // Cycle through all 4 cars mid-drive like switching from the menu
            physics.activeCar = when {
                sec < 30f -> CarSpec.KAZE_GTX
                sec < 60f -> CarSpec.VALKYR_RS
                sec < 90f -> CarSpec.SORA_DRIFT
                else -> CarSpec.VOLT_APEX
            }

            when {
                // Phase 1 (0-18s): Launch straight & hit Nitro up boulevard past traffic
                sec < 18f -> {
                    input.throttle = 1f; input.brake = 0f; input.steer = 0f
                    input.handbrake = false; input.nitro = sec in 6f..11f
                }
                // Phase 2 (18-48s): Wide aggressive drifting S-curves (score must accumulate & bank!)
                sec < 48f -> {
                    val wave = ((sec - 18f) / 4f).toInt() % 2
                    input.throttle = 1f; input.brake = 0f
                    input.steer = if (wave == 0) 1f else -1f
                    input.handbrake = ((sec * 2f).toInt() % 5 == 0)
                    input.nitro = false
                }
                // Phase 3 (48-56s): Full brake & reverse check
                sec < 56f -> {
                    input.throttle = 0f; input.brake = 1f; input.steer = 0f
                    input.handbrake = false; input.nitro = false
                }
                // Phase 4 (56-75s): Reset to boulevard & drive SOUTH across arched Neon Bay Bridge!
                sec < 75f -> {
                    if (f == 56 * 60) {
                        physics.resetCar()
                        physics.heading = Math.PI.toFloat() // face -Z toward Neon Bay Bridge!
                        physics.posX = 4f
                        physics.posZ = -120f
                    }
                    input.throttle = 1f; input.brake = 0f; input.steer = 0f
                    input.handbrake = false; input.nitro = false
                }
                // Phase 5 (75-120s): Free high-speed drifts & resets in Harbor / City
                else -> {
                    input.throttle = 1f; input.brake = 0f
                    input.steer = if (((sec / 3.5f).toInt() % 2) == 0) 0.85f else -0.85f
                    input.handbrake = (sec % 6f) < 1.2f
                    input.nitro = (sec % 12f) < 2.0f
                }
            }

            physics.update(dt, input)

            assertFalse("NaN posX at t=$sec", physics.posX.isNaN() || physics.posX.isInfinite())
            assertFalse("NaN posY at t=$sec", physics.posY.isNaN() || physics.posY.isInfinite())
            assertFalse("NaN posZ at t=$sec", physics.posZ.isNaN() || physics.posZ.isInfinite())
            assertFalse("NaN velX at t=$sec", physics.velX.isNaN() || physics.velX.isInfinite())
            assertFalse("NaN heading at t=$sec", physics.heading.isNaN() || physics.heading.isInfinite())
            assertFalse("NaN rpm at t=$sec", physics.rpmNorm.isNaN())
            assertTrue("posX escaped world: ${physics.posX}", abs(physics.posX) <= CityLayout.WORLD_HALF)
            assertTrue("posZ escaped world: ${physics.posZ}", physics.posZ in -CityLayout.WORLD_HALF..CityLayout.WORLD_HALF)

            // Verify car never falls into canal off a bridge deck
            if (physics.posZ > CityLayout.CANAL_Z_SOUTH + 2f && physics.posZ < CityLayout.CANAL_Z_NORTH - 2f) {
                assertTrue(
                    "Car entered canal water at (${physics.posX}, ${physics.posZ})",
                    CityLayout.isOnBridgeDeck(physics.posX, physics.posZ),
                )
            }

            if (physics.posY > 5.0f) sawBridgeElevation = true
            val kmh = physics.speedMs * 3.6f
            if (kmh > maxSpeedKmh) maxSpeedKmh = kmh
            if (physics.gear == "R") sawReverse = true
            if (physics.gear == "5" || physics.gear == "6") sawHighGear = true
            if (physics.trafficWhoosh > maxTrafficWhoosh) maxTrafficWhoosh = physics.trafficWhoosh
        }

        // Coast to bank final drift combo
        input.clear()
        for (i in 0 until 240) physics.update(dt, input)

        assertTrue("Expected high speed (>180 km/h), got $maxSpeedKmh", maxSpeedKmh > 180f)
        assertTrue("Expected automatic gearbox to reach 5th/6th gear", sawHighGear)
        assertTrue("Expected reverse gear 'R' when braking at stop", sawReverse)
        assertTrue("Expected drift score to bank positive points (total=${physics.totalDriftScore})", physics.totalDriftScore > 0)
        assertTrue("Expected passing traffic Doppler cue > 0 (got $maxTrafficWhoosh)", maxTrafficWhoosh > 0f)
        assertTrue("Expected car to climb arched Neon Bay Bridge (>5m)", sawBridgeElevation)

        // Reset restores spawn position cleanly
        physics.resetCar()
        assertEquals(6f, physics.posX, 0.01f)
        assertEquals(-28f, physics.posZ, 0.01f)
        assertEquals(0f, physics.speedMs, 0.01f)
    }

    @Test
    fun `movie tour path smoothly visits all landmarks with zero jumps`() {
        val landmarks = HashSet<String>()
        var prev = MovieTourPath.sample(0f)
        for (i in 1..270) {
            val t = i * 0.2f // full 54-second loop
            val cur = MovieTourPath.sample(t)
            assertFalse("NaN camX at $t", cur.camX.isNaN() || cur.camX.isInfinite())
            assertFalse("NaN camY at $t", cur.camY.isNaN() || cur.camY.isInfinite())
            assertFalse("NaN camZ at $t", cur.camZ.isNaN() || cur.camZ.isInfinite())
            val dx = cur.camX - prev.camX
            val dz = cur.camZ - prev.camZ
            val stepDist = sqrt(dx * dx + dz * dz)
            assertTrue("Tour camera jumped $stepDist m in 0.2s at t=$t", stepDist < 45f)
            landmarks.add(cur.landmark)
            prev = cur
        }
        assertTrue("Tour must visit Glasscore", landmarks.any { it.contains("GLASSCORE") })
        assertTrue("Tour must visit Waterfall Park", landmarks.any { it.contains("WATERFALL") })
        assertTrue("Tour must visit Lantern Market", landmarks.any { it.contains("LANTERN") })
        assertTrue("Tour must visit Neon Bay Bridge", landmarks.any { it.contains("BRIDGE") })
        assertTrue("Tour must visit Harbor Docks", landmarks.any { it.contains("HARBOR") })
    }
}
