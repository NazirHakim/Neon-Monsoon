package com.example.game

import kotlin.math.floor

data class ReplayAiPose(
    val x: Float,
    val y: Float,
    val z: Float,
    val yaw: Float,
    val steerVisual: Float,
    val wheelSpin: Float,
)

data class ReplayFrame(
    val posX: Float,
    val posY: Float,
    val posZ: Float,
    val heading: Float,
    val pitchVisual: Float,
    val rollVisual: Float,
    val steerVisual: Float,
    val wheelSpin: Float,
    val nitroActive: Boolean,
    val isBraking: Boolean,
    val speedMs: Float,
    val impactStrength: Float,
    val aiPoses: List<ReplayAiPose>,
)

/** Circular buffer replay recorder (~8 seconds @ 30 Hz) with true frame-by-frame playback! */
class ReplaySystem(private val maxFrames: Int = 240) {
    private val buffer = ArrayList<ReplayFrame>(maxFrames)
    private var sampleAccum = 0f

    var isPlaying: Boolean = false
        private set
    var playbackIndex: Float = 0f
        private set
    var playbackSpeed: Float = 0.85f
    var activeCamera: ReplayCamera = ReplayCamera.CHASE
    var peakImpactFrameIndex: Int = 0
        private set

    fun frameCount(): Int = buffer.size
    fun hasReplay(): Boolean = buffer.size >= 10
    fun progress(): Float = if (buffer.size <= 1) 0f else (playbackIndex / (buffer.size - 1)).coerceIn(0f, 1f)

    fun clear() {
        buffer.clear()
        sampleAccum = 0f
        isPlaying = false
        playbackIndex = 0f
        peakImpactFrameIndex = 0
    }

    fun record(dt: Float, physics: PhysicsEngine, raceManager: RaceManager, impactStrength: Float = 0f) {
        if (isPlaying) return
        sampleAccum += dt
        val interval = 1f / 30f
        if (sampleAccum < interval && impactStrength < 0.35f) return
        sampleAccum = 0f

        val aiPoses = if (raceManager.raceActive) {
            raceManager.aiRacers.map { ReplayAiPose(it.x, it.y, it.z, it.yaw, it.steerVisual, it.wheelSpin) }
        } else emptyList()

        val frame = ReplayFrame(
            posX = physics.posX,
            posY = physics.posY,
            posZ = physics.posZ,
            heading = physics.heading,
            pitchVisual = physics.pitchVisual,
            rollVisual = physics.rollVisual,
            steerVisual = physics.steerVisual,
            wheelSpin = physics.wheelSpin,
            nitroActive = physics.nitroActive,
            isBraking = physics.isBraking,
            speedMs = physics.speedMs,
            impactStrength = impactStrength,
            aiPoses = aiPoses,
        )
        if (buffer.size >= maxFrames) {
            buffer.removeAt(0)
            if (peakImpactFrameIndex > 0) peakImpactFrameIndex--
        }
        buffer.add(frame)
        if (impactStrength >= 0.45f) {
            peakImpactFrameIndex = buffer.lastIndex
        }
    }

    fun startPlayback(camera: ReplayCamera = activeCamera, focusImpact: Boolean = false) {
        if (!hasReplay()) return
        isPlaying = true
        activeCamera = camera
        playbackIndex = if (focusImpact && peakImpactFrameIndex > 20) {
            (peakImpactFrameIndex - 20).toFloat()
        } else 0f
    }

    fun stopPlayback() {
        isPlaying = false
    }

    fun cycleCamera(): ReplayCamera {
        activeCamera = activeCamera.next()
        return activeCamera
    }

    fun stepPlayback(dt: Float): ReplayFrame? {
        if (!isPlaying || buffer.isEmpty()) return null
        playbackIndex += dt * 30f * playbackSpeed
        if (playbackIndex >= buffer.lastIndex.toFloat()) {
            playbackIndex = 0f // loop smoothly until user exits replay
        }
        val idx = floor(playbackIndex).toInt().coerceIn(0, buffer.lastIndex)
        return buffer[idx]
    }

    fun frameAt(index: Int): ReplayFrame? = buffer.getOrNull(index.coerceIn(0, (buffer.size - 1).coerceAtLeast(0)))
}
