package com.example.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RaceDirectorTest {
    @Test
    fun streetCircuitCreatesPlayableOpponentGridAndRoute() {
        val race = RaceDirector(RaceMode.STREET_CIRCUIT, WorldRegion.DUBAI)
        assertEquals(3, race.opponents.size)
        assertEquals(12, race.session.checkpoints.size)
        assertEquals(RaceStatus.READY, race.session.status)
    }

    @Test
    fun raceStartsAndAiOpponentsMoveUnderTheirOwnDrivingModel() {
        val race = RaceDirector(RaceMode.DRAG, WorldRegion.DUBAI)
        race.start()
        val before = race.opponents.map { it.z }
        repeat(60) { race.update(1f / 60f, 6f, -28f, 0f, 0f) }
        assertEquals(RaceStatus.RACING, race.session.status)
        assertTrue(race.opponents.indices.any { race.opponents[it].z != before[it] })
    }

    @Test
    fun closeOpponentContactTriggersTemporarySlowMotionAndReplayCapture() {
        val race = RaceDirector(RaceMode.DRAG, WorldRegion.DUBAI)
        race.start()
        race.update(1f / 60f, -5.2f, -30f, 0f, 18f)
        assertTrue(race.simulationScale < 1f)
        assertTrue(race.lastCollisionStrength > 0f)
        assertEquals(1, race.replaySnapshot.size)
    }

    @Test
    fun replayBufferIsBoundedToRecentSixSecondsAtSixtyFramesPerSecond() {
        val race = RaceDirector(RaceMode.DRAG, WorldRegion.DUBAI)
        repeat(400) { race.update(1f / 60f, 6f, -28f, 0f, 0f) }
        assertEquals(360, race.replaySnapshot.size)
    }
}