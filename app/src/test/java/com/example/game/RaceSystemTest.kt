package com.example.game

import org.junit.Assert.*
import org.junit.Test

class RaceSystemTest {
    private fun gates(mode: RaceMode) = (0 until mode.checkpointCount).map {
        RaceCheckpoint(it, x = it * 30f, z = 0f, radius = 5f)
    }

    @Test fun allRequestedRaceTypesAndWorldDestinationsAreCatalogued() {
        assertEquals(
            setOf(RaceMode.DRAG, RaceMode.OVAL, RaceMode.ROAD, RaceMode.STREET_CIRCUIT, RaceMode.FORMULA),
            RaceMode.entries.toSet(),
        )
        assertTrue(WorldRegion.entries.any { it.location == "Dubai" })
        assertTrue(WorldRegion.entries.any { it.location == "Tokyo" })
        assertTrue(WorldRegion.entries.any { it.location == "London" })
        assertTrue(WorldRegion.entries.any { it.location == "Mumbai" })
        assertTrue(WorldRegion.entries.any { it.location == "Paris" })
        assertEquals(8, WorldRegion.entries.size)
    }

    @Test fun raceRequiresOrderedCheckpointsAndFinishesAfterConfiguredLaps() {
        val mode = RaceMode.DRAG
        val race = RaceSession(mode, WorldRegion.DUBAI, gates(mode))
        race.start()
        assertEquals(RaceStatus.RACING, race.status)
        race.update(1f, 30f, 0f) // skipping gate 0 cannot advance
        assertEquals(0, race.nextCheckpointIndex)
        race.update(0.016f, 0f, 0f)
        race.update(0.016f, 30f, 0f)
        assertEquals(1, race.completedLaps)
        assertEquals(RaceStatus.FINISHED, race.status)
        assertTrue(race.result().finished)
    }

    @Test fun raceTimerDoesNotAdvanceWhenNotRacingAndFrameDeltaIsClamped() {
        val mode = RaceMode.OVAL
        val race = RaceSession(mode, WorldRegion.TOKYO, gates(mode))
        race.update(10f, 0f, 0f)
        assertEquals(0f, race.elapsedSeconds, 0.0001f)
        race.start()
        race.update(1f, -100f, -100f)
        assertEquals(0.1f, race.elapsedSeconds, 0.0001f)
    }

    @Test fun aiRacerSlowsForCornersAndNeverRequestsNegativeThrottleOrBrake() {
        val ai = AiRacerProfile("Rival 01", targetSpeedMs = 60f, aggression = 0.65f, consistency = 0.8f)
        val straightThrottle = ai.throttleFor(30f, 0f)
        val cornerThrottle = ai.throttleFor(30f, 1f)
        assertTrue(straightThrottle > cornerThrottle)
        assertTrue(ai.throttleFor(200f, 1f) >= 0f)
        assertTrue(ai.brakeFor(200f, 1f) >= 0f)
        assertTrue(ai.brakeFor(10f, 0f) == 0f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun raceRejectsTooFewCheckpoints() {
        RaceSession(RaceMode.FORMULA, WorldRegion.DUBAI, listOf(RaceCheckpoint(0, 0f, 0f)))
    }
}
