package com.example.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhysicsEngineTest {

    @Test
    fun throttleAcceleratesVehicleForward() {
        val engine = PhysicsEngine()
        val input = CarInput().apply { throttle = 1f }

        repeat(120) { engine.update(PhysicsEngine.FIXED_DT, input) }

        assertTrue("Throttle should produce forward speed", engine.speedMs > 1f)
        assertTrue("Forward movement should increase +Z", engine.posZ > -28f)
    }

    @Test
    fun leftInputProducesLeftSteeringYaw() {
        val engine = PhysicsEngine()
        val input = CarInput().apply {
            throttle = 1f
            steer = -1f // Shared input contract: -1 is left.
        }

        repeat(120) { engine.update(PhysicsEngine.FIXED_DT, input) }

        assertTrue("Left input should produce positive left-yaw in the renderer coordinate system", engine.heading > 0f)
    }

    @Test
    fun nitroActivatesConsumesChargeAndIncreasesAcceleration() {
        val normalEngine = PhysicsEngine()
        val nitroEngine = PhysicsEngine()
        val normalInput = CarInput().apply { throttle = 1f }
        val nitroInput = CarInput().apply {
            throttle = 1f
            nitro = true
        }

        repeat(120) {
            normalEngine.update(PhysicsEngine.FIXED_DT, normalInput)
            nitroEngine.update(PhysicsEngine.FIXED_DT, nitroInput)
        }

        assertTrue("Nitro should activate while throttle is held", nitroEngine.nitroActive)
        assertTrue("Nitro should consume its charge", nitroEngine.nitroNorm < 1f)
        assertTrue("Nitro should increase acceleration", nitroEngine.speedMs > normalEngine.speedMs)
    }

    @Test
    fun noInputDoesNotCreateForwardAcceleration() {
        val engine = PhysicsEngine()
        val input = CarInput()

        repeat(120) { engine.update(PhysicsEngine.FIXED_DT, input) }

        assertEquals(0f, engine.speedMs, 0.001f)
        assertEquals(-28f, engine.posZ, 0.001f)
    }
}
