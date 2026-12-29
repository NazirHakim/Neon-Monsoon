package com.example.game

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan
import kotlin.random.Random

/**
 * OpenGL ES 2.0 AAA-style real-time 3D renderer for Neon Monsoon.
 *
 * Designed to stay well above 50–60 FPS on normal laptops/GPUs using:
 * - Procedural evolving sky dome + 3-layer scrolling storm clouds + occasional lightning
 * - Analytical wet-road shader reflecting neon signs, glowing skyscrapers & player tail/head lights
 * - Layered street-canyon height fog drifting between buildings
 * - Dynamic rainstorm scaling smoothly from light drizzle (220 streaks) to heavy storm (900 streaks)
 * - Soft contact shadows under the player car & traffic vehicles + curb ambient occlusion
 * - Half-resolution separable bloom pass (glow on EVERY light!) + radial high-speed motion blur
 *   + ACES filmic tone mapping (with live ULTRA / CLASSIC toggle and safe FBO fallback).
 */
class CityRenderer(
    private val physics: PhysicsEngine,
    private val input: CarInput,
    private val audio: SynthAudioEngine,
    initialCamera: CameraView,
    private val onHudUpdate: (HudSnapshot) -> Unit,
) : GLSurfaceView.Renderer {

    @Volatile var cameraView: CameraView = initialCamera
    @Volatile var resetRequested: Boolean = false
    @Volatile var ultraGraphics: Boolean = true
    @Volatile var selectedCar: CarSpec = CarSpec.KAZE_GTX
    @Volatile var weatherMode: WeatherMode = WeatherMode.DYNAMIC
    @Volatile var inMenu: Boolean = true
    @Volatile var tourMode: Boolean = false

    private var builtCar: CarSpec = CarSpec.KAZE_GTX
    private var tourTime: Float = 0f
    private var tourLandmark: String = "GLASSCORE DOWNTOWN"
    private var menuOrbitAngle: Float = 0.65f

    private var meshProgram = 0
    private var groundProgram = 0
    private var lineProgram = 0
    private var skyProgram = 0
    private var shadowProgram = 0
    private var brightBlurProgram = 0
    private var blurProgram = 0
    private var postProgram = 0

    // Offscreen FBOs for half-res bloom + full-res motion blur composite
    private var sceneFbo = 0
    private var sceneTex = 0
    private var sceneDepthRb = 0
    private var bloomFboA = 0
    private var bloomTexA = 0
    private var bloomFboB = 0
    private var bloomTexB = 0
    private var fboReady = false
    private var bloomW = 640
    private var bloomH = 360

    private class GpuMesh(val vboId: Int, val vertexCount: Int, val fallback: GlMesh)

    private class PrebuiltAssets(
        val carSpec: CarSpec,
        val colliders: List<Aabb2D>,
        val cityMesh: GlMesh,
        val carBodyMesh: GlMesh,
        val wheelMesh: GlMesh,
        val steeringWheelMesh: GlMesh,
        val trafficMesh: GlMesh,
        val pedMesh: GlMesh,
        val groundBuf: FloatBuffer,
    )

    @Volatile private var prebuilt: PrebuiltAssets? = null
    @Volatile private var prebuildStarted = false
    private var initStage = 0
    private var sceneAssetsUploaded = false
    private var pendingCarBuild: CarSpec? = null
    @Volatile private var rebuiltCarReady: Pair<CarSpec, GlMesh>? = null

    private var cityGpu: GpuMesh? = null
    private var carBodyGpu: GpuMesh? = null
    private var wheelGpu: GpuMesh? = null
    private var steeringWheelGpu: GpuMesh? = null
    private var trafficGpu: GpuMesh? = null
    private var pedGpu: GpuMesh? = null
    private var groundBuf: FloatBuffer? = null
    private var screenQuadBuf: FloatBuffer? = null
    private var shadowQuadBuf: FloatBuffer? = null

    // Cached mesh program locations to avoid per-draw JNI string lookups
    private var mLocMvp = -1
    private var mLocModel = -1
    private var mLocPos = -1
    private var mLocNrm = -1
    private var mLocCol = -1
    private var mLocEm = -1
    private var mLocFogColor = -1
    private var mLocCamPos = -1
    private var mLocBrakeBoost = -1
    private var mLocTime = -1
    private var mLocRain = -1
    private var mLocUltra = -1
    private var mLocSkyZen = -1

    private val projM = FloatArray(16)
    private val viewM = FloatArray(16)
    private val vpM = FloatArray(16)
    private val modelM = FloatArray(16)
    private val mvpM = FloatArray(16)
    private val tmpM = FloatArray(16)

    // Smooth camera state
    private var camX = 6f
    private var camY = 3.6f
    private var camZ = -37f
    private var lookX = 6f
    private var lookY = 1.2f
    private var lookZ = -18f
    private var camFov = 58f
    private var cinemaAngle = 0f

    // Camera basis for procedural sky dome ray direction
    private val camFwd = FloatArray(3)
    private val camRight = FloatArray(3)
    private val camUp = FloatArray(3)

    // Dynamic atmosphere state (rain: light <-> heavy, sky: night <-> dusk <-> dawn)
    private var rainIntensity = 0.58f
    private var lightningFlash = 0f
    private var nextLightningTimer = 11f
    private val fogRgb = FloatArray(3)
    private val zenithRgb = FloatArray(3)
    private val horizonRgb = FloatArray(3)
    private val cloudBounceRgb = FloatArray(3)

    // Multi-layer dynamic rain streaks (up to 900 streaks) + drift sparks (110 lines)
    private val maxRainCount = 900
    private val rainSeeds = FloatArray(maxRainCount * 4) // x, y, z, depthLayer(0=near,1=far)
    private val rainVerts = FloatArray(maxRainCount * 2 * 7)
    private val rainBuf: FloatBuffer =
        ByteBuffer.allocateDirect(rainVerts.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private var activeRainCount = 520

    private val sparkCount = 110
    private val sparkPos = FloatArray(sparkCount * 3)
    private val sparkVel = FloatArray(sparkCount * 3)
    private val sparkLife = FloatArray(sparkCount)
    private val sparkVerts = FloatArray(sparkCount * 2 * 7)
    private val sparkBuf: FloatBuffer =
        ByteBuffer.allocateDirect(sparkVerts.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val rng = Random(99)

    private var surfaceWidth = 1280
    private var surfaceHeight = 720
    private var lastFrameNs = 0L
    private var elapsedTime = 0f
    private var hudAccum = 0f
    private var fpsAccum = 0f
    private var fpsFrames = 0
    private var measuredFps = 60

    /** Kick off CPU-only city & car mesh generation immediately on a daemon thread. */
    fun startPrebuild() {
        if (prebuildStarted) return
        prebuildStarted = true
        val targetCar = selectedCar
        Thread({
            val tempPhysics = PhysicsEngine()
            val city = CityAndCarMeshes.buildCityMesh(tempPhysics)
            val body = CityAndCarMeshes.buildPlayerCarBody(targetCar)
            val wheel = CityAndCarMeshes.buildWheelMesh()
            val steering = CityAndCarMeshes.buildSteeringWheelWithHands()
            val traffic = CityAndCarMeshes.buildTrafficCarMesh()
            val ped = CityAndCarMeshes.buildPedestrianMesh()
            val ground = CityAndCarMeshes.buildGroundQuad()
            prebuilt = PrebuiltAssets(
                carSpec = targetCar,
                colliders = tempPhysics.colliders.toList(),
                cityMesh = city,
                carBodyMesh = body,
                wheelMesh = wheel,
                steeringWheelMesh = steering,
                trafficMesh = traffic,
                pedMesh = ped,
                groundBuf = ground,
            )
        }, "NeonMeshPrebuild").apply {
            isDaemon = true
            start()
        }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.024f, 0.042f, 0.095f, 1f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        // Reset GL state on fresh/restored EGL context; heavy shaders & meshes run after Frame 1!
        initStage = 0
        sceneAssetsUploaded = false
        fboReady = false
        sceneFbo = 0; sceneTex = 0; sceneDepthRb = 0
        bloomFboA = 0; bloomTexA = 0; bloomFboB = 0; bloomTexB = 0
        meshProgram = 0; groundProgram = 0; lineProgram = 0
        skyProgram = 0; shadowProgram = 0; brightBlurProgram = 0
        blurProgram = 0; postProgram = 0
        cityGpu = null; carBodyGpu = null; wheelGpu = null
        steeringWheelGpu = null; trafficGpu = null; pedGpu = null
        pendingCarBuild = null; rebuiltCarReady = null

        val quad = floatArrayOf(
            -1f, -1f, 0f, 0f,
            1f, -1f, 1f, 0f,
            -1f, 1f, 0f, 1f,
            -1f, 1f, 0f, 1f,
            1f, -1f, 1f, 0f,
            1f, 1f, 1f, 1f,
        )
        screenQuadBuf = ByteBuffer.allocateDirect(quad.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(quad)
            position(0)
        }

        // Unit ground-plane quad for soft radial contact shadows (x, z, u, v)
        val sq = floatArrayOf(
            -1f, -1f, -1f, -1f,
            1f, -1f, 1f, -1f,
            -1f, 1f, -1f, 1f,
            -1f, 1f, -1f, 1f,
            1f, -1f, 1f, -1f,
            1f, 1f, 1f, 1f,
        )
        shadowQuadBuf = ByteBuffer.allocateDirect(sq.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(sq)
            position(0)
        }

        for (i in 0 until maxRainCount) {
            val isFar = i % 3 != 0
            val spread = if (isFar) 95f else 48f
            rainSeeds[i * 4] = (rng.nextFloat() - 0.5f) * spread
            rainSeeds[i * 4 + 1] = rng.nextFloat() * 34f
            rainSeeds[i * 4 + 2] = (rng.nextFloat() - 0.5f) * spread
            rainSeeds[i * 4 + 3] = if (isFar) 1f else 0f
        }

        // Ensure background CPU mesh generation is already running
        startPrebuild()
        lastFrameNs = System.nanoTime()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceWidth = maxOf(1, width)
        surfaceHeight = maxOf(1, height)
        GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
        val aspect = surfaceWidth.toFloat() / surfaceHeight
        Matrix.perspectiveM(projM, 0, camFov, aspect, 0.15f, 520f)
        // Defer offscreen FBO creation until staged init after Frame 1 completes
        if (initStage >= 3) {
            createPostFbos(surfaceWidth, surfaceHeight)
        }
    }

    private fun uploadMesh(mesh: GlMesh): GpuMesh {
        val ids = IntArray(1)
        GLES20.glGenBuffers(1, ids, 0)
        val vbo = ids[0]
        if (vbo != 0) {
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo)
            mesh.vertexBuffer.position(0)
            GLES20.glBufferData(
                GLES20.GL_ARRAY_BUFFER,
                mesh.vertexCount * 40,
                mesh.vertexBuffer,
                GLES20.GL_STATIC_DRAW,
            )
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        }
        return GpuMesh(vbo, mesh.vertexCount, mesh)
    }

    private fun deleteGpuMesh(mesh: GpuMesh?) {
        if (mesh != null && mesh.vboId != 0) {
            GLES20.glDeleteBuffers(1, intArrayOf(mesh.vboId), 0)
        }
    }

    private fun advanceStagedInit() {
        when (initStage) {
            // Stage 0 completes Frame 1 immediately (clear only) so SurfaceSyncGroup marks ready in <10ms!
            0 -> initStage = 1
            1 -> {
                meshProgram = createProgram(MESH_VERT, MESH_FRAG)
                groundProgram = createProgram(GROUND_VERT, GROUND_FRAG)
                lineProgram = createProgram(LINE_VERT, LINE_FRAG)
                shadowProgram = createProgram(SHADOW_VERT, SHADOW_FRAG)
                cacheMeshLocations()
                initStage = 2
            }
            2 -> {
                skyProgram = createProgram(SKY_VERT, SKY_FRAG)
                brightBlurProgram = createProgram(POST_VERT, BRIGHT_PASS_FRAG)
                blurProgram = createProgram(POST_VERT, BLUR_FRAG)
                postProgram = createProgram(POST_VERT, POST_FRAG)
                createPostFbos(surfaceWidth, surfaceHeight)
                initStage = 3
            }
        }
    }

    private fun cacheMeshLocations() {
        mLocMvp = GLES20.glGetUniformLocation(meshProgram, "uMVP")
        mLocModel = GLES20.glGetUniformLocation(meshProgram, "uModel")
        mLocPos = GLES20.glGetAttribLocation(meshProgram, "aPos")
        mLocNrm = GLES20.glGetAttribLocation(meshProgram, "aNrm")
        mLocCol = GLES20.glGetAttribLocation(meshProgram, "aCol")
        mLocEm = GLES20.glGetAttribLocation(meshProgram, "aEm")
        mLocFogColor = GLES20.glGetUniformLocation(meshProgram, "uFogColor")
        mLocCamPos = GLES20.glGetUniformLocation(meshProgram, "uCamPos")
        mLocBrakeBoost = GLES20.glGetUniformLocation(meshProgram, "uBrakeBoost")
        mLocTime = GLES20.glGetUniformLocation(meshProgram, "uTime")
        mLocRain = GLES20.glGetUniformLocation(meshProgram, "uRainIntensity")
        mLocUltra = GLES20.glGetUniformLocation(meshProgram, "uUltra")
        mLocSkyZen = GLES20.glGetUniformLocation(meshProgram, "uSkyZenith")
    }

    private fun tryUploadPrebuiltAssets() {
        if (sceneAssetsUploaded) return
        val assets = prebuilt ?: return
        physics.colliders.clear()
        physics.colliders.addAll(assets.colliders)
        cityGpu = uploadMesh(assets.cityMesh)
        carBodyGpu = uploadMesh(assets.carBodyMesh)
        builtCar = assets.carSpec
        wheelGpu = uploadMesh(assets.wheelMesh)
        steeringWheelGpu = uploadMesh(assets.steeringWheelMesh)
        trafficGpu = uploadMesh(assets.trafficMesh)
        pedGpu = uploadMesh(assets.pedMesh)
        groundBuf = assets.groundBuf
        sceneAssetsUploaded = true
    }

    private fun requestCarBodyRebuild(desiredCar: CarSpec) {
        if (pendingCarBuild == desiredCar) return
        pendingCarBuild = desiredCar
        Thread({
            val mesh = CityAndCarMeshes.buildPlayerCarBody(desiredCar)
            rebuiltCarReady = desiredCar to mesh
        }, "NeonCarRebuild").apply {
            isDaemon = true
            start()
        }
    }

    private fun releasePostFbos() {
        val fbos = intArrayOf(sceneFbo, bloomFboA, bloomFboB)
        val texs = intArrayOf(sceneTex, bloomTexA, bloomTexB)
        val rbs = intArrayOf(sceneDepthRb)
        GLES20.glDeleteFramebuffers(fbos.size, fbos, 0)
        GLES20.glDeleteTextures(texs.size, texs, 0)
        GLES20.glDeleteRenderbuffers(rbs.size, rbs, 0)
        sceneFbo = 0; sceneTex = 0; sceneDepthRb = 0
        bloomFboA = 0; bloomTexA = 0; bloomFboB = 0; bloomTexB = 0
        fboReady = false
    }

    private fun createColorTex(w: Int, h: Int): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val id = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        // NPOT-safe parameters required by OpenGL ES 2.0
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return id
    }

    private fun createPostFbos(w: Int, h: Int) {
        releasePostFbos()
        bloomW = maxOf(64, w / 2)
        bloomH = maxOf(64, h / 2)

        val fboIds = IntArray(3)
        GLES20.glGenFramebuffers(3, fboIds, 0)
        sceneFbo = fboIds[0]
        bloomFboA = fboIds[1]
        bloomFboB = fboIds[2]

        // Full-res scene color + depth buffer
        sceneTex = createColorTex(w, h)
        val rbIds = IntArray(1)
        GLES20.glGenRenderbuffers(1, rbIds, 0)
        sceneDepthRb = rbIds[0]
        GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, sceneDepthRb)
        GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER, GLES20.GL_DEPTH_COMPONENT16, w, h)

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, sceneFbo)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, sceneTex, 0)
        GLES20.glFramebufferRenderbuffer(GLES20.GL_FRAMEBUFFER, GLES20.GL_DEPTH_ATTACHMENT, GLES20.GL_RENDERBUFFER, sceneDepthRb)
        val okScene = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE

        // Half-res bloom ping-pong FBOs (fast bandwidth for >60 FPS on normal laptops!)
        bloomTexA = createColorTex(bloomW, bloomH)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bloomFboA)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, bloomTexA, 0)
        val okA = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE

        bloomTexB = createColorTex(bloomW, bloomH)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bloomFboB)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, bloomTexB, 0)
        val okB = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        fboReady = okScene && okA && okB
    }

    private fun updateAtmosphere(dt: Float) {
        val fixed = weatherMode.fixedRain
        val targetRain = fixed ?: (0.58f + 0.36f * sin(elapsedTime * 0.14f) + 0.08f * sin(elapsedTime * 0.37f)).coerceIn(0.20f, 1.0f)
        rainIntensity += (targetRain - rainIntensity) * min(1f, 1.8f * dt)

        // Subtle distant lightning pulse during heavy rain / storm
        lightningFlash = (lightningFlash - dt * 2.8f).coerceAtLeast(0f)
        nextLightningTimer -= dt
        if (nextLightningTimer <= 0f) {
            if (rainIntensity > 0.72f) {
                lightningFlash = 0.65f + rng.nextFloat() * 0.35f
            }
            nextLightningTimer = if (weatherMode == WeatherMode.STORM) 4.5f + rng.nextFloat() * 6f else 8f + rng.nextFloat() * 14f
        }

        // Smooth 96-second changing sky cycle starting in electric violet-cyan Dusk!
        val skyCycle = ((elapsedTime / 96f) + 0.15f) % 1.0f
        // 3 keyframes: 0=Night Indigo, 0.33=Cyber Dusk (magenta/violet), 0.66=Pre-Dawn Mist (slate/amber)
        val wNight: Float
        val wDusk: Float
        val wDawn: Float
        when {
            skyCycle < 0.333f -> {
                val t = skyCycle / 0.333f
                val s = t * t * (3f - 2f * t)
                wNight = 1f - s; wDusk = s; wDawn = 0f
            }
            skyCycle < 0.666f -> {
                val t = (skyCycle - 0.333f) / 0.333f
                val s = t * t * (3f - 2f * t)
                wNight = 0f; wDusk = 1f - s; wDawn = s
            }
            else -> {
                val t = (skyCycle - 0.666f) / 0.334f
                val s = t * t * (3f - 2f * t)
                wNight = s; wDusk = 0f; wDawn = 1f - s
            }
        }

        val flash = lightningFlash * 0.30f
        zenithRgb[0] = 0.012f * wNight + 0.055f * wDusk + 0.032f * wDawn + flash * 0.6f
        zenithRgb[1] = 0.022f * wNight + 0.032f * wDusk + 0.058f * wDawn + flash * 0.78f
        zenithRgb[2] = 0.072f * wNight + 0.145f * wDusk + 0.145f * wDawn + flash

        horizonRgb[0] = 0.030f * wNight + 0.215f * wDusk + 0.135f * wDawn + flash * 0.65f
        horizonRgb[1] = 0.078f * wNight + 0.072f * wDusk + 0.142f * wDawn + flash * 0.85f
        horizonRgb[2] = 0.175f * wNight + 0.220f * wDusk + 0.215f * wDawn + flash

        cloudBounceRgb[0] = 0.06f * wNight + 0.38f * wDusk + 0.18f * wDawn + flash
        cloudBounceRgb[1] = 0.18f * wNight + 0.12f * wDusk + 0.22f * wDawn + flash
        cloudBounceRgb[2] = 0.32f * wNight + 0.36f * wDusk + 0.28f * wDawn + flash

        // Fog tinted gently by sky horizon + storm density
        val stormDark = 1f - rainIntensity * 0.22f
        fogRgb[0] = horizonRgb[0] * stormDark
        fogRgb[1] = horizonRgb[1] * stormDark
        fogRgb[2] = horizonRgb[2] * stormDark
    }

    private fun currentRainLabel(): String = when {
        rainIntensity < 0.38f -> "LIGHT"
        rainIntensity < 0.64f -> "STEADY"
        rainIntensity < 0.84f -> "HEAVY"
        else -> "STORM"
    }

    private fun currentSkyPhaseLabel(): String {
        val c = ((elapsedTime / 96f) + 0.15f) % 1.0f
        return when {
            c < 0.18f || c >= 0.86f -> "NIGHT"
            c < 0.54f -> "DUSK"
            else -> "DAWN"
        }
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        val rawDt = ((now - lastFrameNs) / 1_000_000_000.0).toFloat().coerceIn(0.001f, 0.05f)
        lastFrameNs = now
        elapsedTime += rawDt

        fpsAccum += rawDt
        fpsFrames++
        if (fpsAccum >= 0.45f) {
            measuredFps = (fpsFrames / fpsAccum).toInt().coerceIn(1, 144)
            fpsAccum = 0f
            fpsFrames = 0
        }

        if (resetRequested) {
            resetRequested = false
            physics.resetCar()
        }

        // Stage shader compilation & FBO creation across early frames so Frame 1 returns instantly!
        if (initStage < 3) {
            updateAtmosphere(rawDt)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
            GLES20.glClearColor(0.024f, 0.042f, 0.095f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            advanceStagedInit()
            return
        }

        tryUploadPrebuiltAssets()
        if (!sceneAssetsUploaded) {
            updateAtmosphere(rawDt)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
            if (ultraGraphics && skyProgram != 0) {
                val aspect = surfaceWidth.toFloat() / surfaceHeight
                Matrix.setLookAtM(viewM, 0, camX, camY, camZ, lookX, lookY, lookZ, 0f, 1f, 0f)
                computeCameraBasis(camX, camY, camZ)
                drawSkyDome(aspect)
            } else {
                GLES20.glClearColor(0.024f, 0.042f, 0.095f, 1f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            }
            return
        }

        // Swap in asynchronously rebuilt car body mesh when user switches cars in menu
        val desiredCar = selectedCar
        val readyCar = rebuiltCarReady
        if (readyCar != null) {
            rebuiltCarReady = null
            if (readyCar.first == desiredCar) {
                deleteGpuMesh(carBodyGpu)
                carBodyGpu = uploadMesh(readyCar.second)
                builtCar = readyCar.first
                pendingCarBuild = null
            }
        }
        if (desiredCar != builtCar) {
            requestCarBodyRebuild(desiredCar)
        }
        physics.activeCar = desiredCar

        updateAtmosphere(rawDt)

        // Keep city traffic & pedestrians alive during menu/tour, pause player driving while in menu/tour
        val simInput = if (inMenu || tourMode) CarInput() else input
        physics.update(rawDt, simInput)
        audio.updateTelemetry(
            rpm = physics.rpmNorm,
            throttleIn = simInput.throttle,
            driftSlip = physics.lateralSlip,
            nitro = physics.nitroActive,
            rainIntensity = rainIntensity,
            speedMs = physics.speedMs,
            trafficProx = physics.trafficWhoosh,
            trafficDopplerShift = physics.trafficDopplerShift,
            enginePitchMultiplier = desiredCar.enginePitchMult,
            isInMenu = inMenu || tourMode,
        )

        updateCamera(rawDt)
        updateParticles(rawDt)

        // Update projection FOV dynamically for speed sensation & camera mode
        val speedNorm = (physics.speedMs / 75f).coerceIn(0f, 1f)
        val targetFov = when {
            tourMode -> 50f
            inMenu -> 52f
            cameraView == CameraView.CHASE -> 56f + speedNorm * 14f + (if (physics.nitroActive) 7f else 0f)
            cameraView == CameraView.HOOD -> 66f + speedNorm * 12f
            cameraView == CameraView.COCKPIT -> 74f + speedNorm * 6f
            else -> 48f
        }
        camFov += (targetFov - camFov) * min(1f, 6f * rawDt)
        val aspect = surfaceWidth.toFloat() / surfaceHeight
        Matrix.perspectiveM(projM, 0, camFov, aspect, if (cameraView == CameraView.COCKPIT && !inMenu && !tourMode) 0.08f else 0.18f, 520f)

        val sx = if (physics.shakeAmount > 0.005f) (rng.nextFloat() - 0.5f) * physics.shakeAmount * 0.4f else 0f
        val sy = if (physics.shakeAmount > 0.005f) (rng.nextFloat() - 0.5f) * physics.shakeAmount * 0.3f else 0f
        val eyeX = camX + sx
        val eyeY = camY + sy
        val eyeZ = camZ
        Matrix.setLookAtM(viewM, 0, eyeX, eyeY, eyeZ, lookX, lookY, lookZ, 0f, 1f, 0f)
        Matrix.multiplyMM(vpM, 0, projM, 0, viewM, 0)
        computeCameraBasis(eyeX, eyeY, eyeZ)

        val usePost = ultraGraphics && fboReady
        if (usePost) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, sceneFbo)
            GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
        } else {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
        }

        if (ultraGraphics) {
            GLES20.glClearColor(fogRgb[0], fogRgb[1], fogRgb[2], 1f)
        } else {
            GLES20.glClearColor(0.025f, 0.042f, 0.095f, 1f)
        }
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        // 0. Dynamic changing sky + moving storm clouds behind everything
        if (ultraGraphics) {
            drawSkyDome(aspect)
        }

        // 1. Wet reflective roads, neon sign pools, car tail-light & headlight reflections, bay water
        drawGround(eyeX, eyeY, eyeZ)

        // 1b. Soft ambient contact shadows under player car & nearby traffic cars
        if (ultraGraphics) {
            drawSoftShadows()
        }

        // 2. City (12 reusable building pieces + bridge + waterfall + trees + lamps)
        GLES20.glUseProgram(meshProgram)
        if (ultraGraphics) {
            GLES20.glUniform3f(mLocFogColor, fogRgb[0], fogRgb[1], fogRgb[2])
            GLES20.glUniform3f(mLocSkyZen, zenithRgb[0], zenithRgb[1], zenithRgb[2])
        } else {
            GLES20.glUniform3f(mLocFogColor, 0.032f, 0.056f, 0.125f)
            GLES20.glUniform3f(mLocSkyZen, 0.025f, 0.042f, 0.095f)
        }
        GLES20.glUniform3f(mLocCamPos, eyeX, eyeY, eyeZ)
        GLES20.glUniform1f(mLocBrakeBoost, 0f)
        GLES20.glUniform1f(mLocTime, elapsedTime)
        GLES20.glUniform1f(mLocRain, if (ultraGraphics) rainIntensity else 0.3f)
        GLES20.glUniform1f(mLocUltra, if (ultraGraphics) 1f else 0f)

        Matrix.setIdentityM(modelM, 0)
        cityGpu?.let { drawMesh(it, modelM) }

        // 3. Lane-following Traffic Cars (cull beyond 280 m)
        trafficGpu?.let { tm ->
            for (i in physics.traffic.indices) {
                val c = physics.traffic[i]
                val dx = c.x - eyeX; val dz = c.z - eyeZ
                if (dx * dx + dz * dz > 280f * 280f) continue
                Matrix.setIdentityM(modelM, 0)
                Matrix.translateM(modelM, 0, c.x, c.y, c.z)
                Matrix.rotateM(modelM, 0, Math.toDegrees(c.yaw.toDouble()).toFloat(), 0f, 1f, 0f)
                drawMesh(tm, modelM)
            }
        }

        // 4. Sidewalk Pedestrians with glowing umbrellas (cull beyond 200 m)
        pedGpu?.let { pm ->
            for (i in physics.pedestrians.indices) {
                val p = physics.pedestrians[i]
                val dx = p.x - eyeX; val dz = p.z - eyeZ
                if (dx * dx + dz * dz > 200f * 200f) continue
                Matrix.setIdentityM(modelM, 0)
                Matrix.translateM(modelM, 0, p.x, 0f, p.z)
                Matrix.rotateM(modelM, 0, Math.toDegrees(p.yaw.toDouble()).toFloat(), 0f, 1f, 0f)
                drawMesh(pm, modelM)
            }
        }

        // 5. Player Car with live pitch/roll suspension, turning wheels & cockpit hands
        GLES20.glUniform1f(mLocBrakeBoost, if (physics.isBraking) 1.0f else 0.0f)
        Matrix.setIdentityM(tmpM, 0)
        Matrix.translateM(tmpM, 0, physics.posX, physics.posY, physics.posZ)
        Matrix.rotateM(tmpM, 0, Math.toDegrees(physics.heading.toDouble()).toFloat(), 0f, 1f, 0f)
        Matrix.rotateM(tmpM, 0, Math.toDegrees(physics.pitchVisual.toDouble()).toFloat(), 1f, 0f, 0f)
        Matrix.rotateM(tmpM, 0, Math.toDegrees(physics.rollVisual.toDouble()).toFloat(), 0f, 0f, 1f)

        carBodyGpu?.let { drawMesh(it, tmpM) }

        steeringWheelGpu?.let { sw ->
            System.arraycopy(tmpM, 0, modelM, 0, 16)
            Matrix.translateM(modelM, 0, -0.385f, 0.675f, 0.305f)
            Matrix.rotateM(modelM, 0, -19f, 1f, 0f, 0f)
            Matrix.rotateM(modelM, 0, Math.toDegrees((-physics.steerVisual * 2.4f).toDouble()).toFloat(), 0f, 0f, 1f)
            drawMesh(sw, modelM)
        }

        wheelGpu?.let { wm ->
            val wheelConfigs = arrayOf(
                floatArrayOf(-0.88f, 0.35f, 1.36f, 1f),
                floatArrayOf(0.88f, 0.35f, 1.36f, 1f),
                floatArrayOf(-0.90f, 0.36f, -1.34f, 0f),
                floatArrayOf(0.90f, 0.36f, -1.34f, 0f),
            )
            val steerDeg = Math.toDegrees(physics.steerVisual.toDouble()).toFloat()
            val spinDeg = Math.toDegrees(physics.wheelSpin.toDouble()).toFloat()
            for (wc in wheelConfigs) {
                System.arraycopy(tmpM, 0, modelM, 0, 16)
                Matrix.translateM(modelM, 0, wc[0], wc[1], wc[2])
                if (wc[3] > 0.5f) Matrix.rotateM(modelM, 0, steerDeg, 0f, 1f, 0f)
                Matrix.rotateM(modelM, 0, spinDeg, 1f, 0f, 0f)
                drawMesh(wm, modelM)
            }
        }

        // 6. Multi-layer dynamic rain streaks & drift tire sparks
        drawLines(rainBuf, activeRainCount * 2, if (ultraGraphics) 1.5f + rainIntensity * 1.1f else 1.8f)
        drawLines(sparkBuf, sparkCount * 2, 2.4f)

        // 7. Post-processing: Half-res Bloom + Radial High-Speed Motion Blur + Filmic ACES Grading
        if (usePost) {
            runPostProcess(speedNorm)
        }

        // Push throttled HUD snapshot (~25 Hz) to Compose
        hudAccum += rawDt
        if (hudAccum >= 0.04f) {
            hudAccum = 0f
            val blips = ArrayList<TrafficBlip>(physics.traffic.size)
            for (i in physics.traffic.indices) {
                val t = physics.traffic[i]
                val dx = t.x - physics.posX; val dz = t.z - physics.posZ
                if (dx * dx + dz * dz < 260f * 260f) blips.add(TrafficBlip(t.x, t.z))
            }
            onHudUpdate(
                HudSnapshot(
                    speedKmh = (physics.speedMs * 3.6f).toInt(),
                    rpmNorm = physics.rpmNorm,
                    gear = physics.gear,
                    nitroNorm = physics.nitroNorm,
                    isDrifting = physics.isDrifting,
                    isBraking = physics.isBraking,
                    driftAngleDeg = physics.driftAngleDeg,
                    liveDriftPoints = physics.liveDriftPoints,
                    driftMultiplier = physics.driftMultiplier,
                    totalDriftScore = physics.totalDriftScore,
                    bestDriftScore = physics.bestDriftScore,
                    lastBankedToast = physics.lastBankedToast,
                    districtName = CityLayout.districtOf(physics.posX, physics.posZ),
                    cameraView = cameraView,
                    selectedCar = desiredCar,
                    weatherMode = weatherMode,
                    tourActive = tourMode,
                    tourLandmark = tourLandmark,
                    playerX = physics.posX,
                    playerZ = physics.posZ,
                    playerHeadingRad = physics.heading,
                    fps = measuredFps,
                    physicsHz = 120,
                    rainIntensity = rainIntensity,
                    rainLabel = currentRainLabel(),
                    skyPhaseLabel = currentSkyPhaseLabel(),
                    ultraGraphics = ultraGraphics,
                    trafficBlips = blips,
                )
            )
        }
    }

    private fun computeCameraBasis(ex: Float, ey: Float, ez: Float) {
        var fx = lookX - ex; var fy = lookY - ey; var fz = lookZ - ez
        val fl = kotlin.math.sqrt(fx * fx + fy * fy + fz * fz).coerceAtLeast(1e-5f)
        fx /= fl; fy /= fl; fz /= fl
        camFwd[0] = fx; camFwd[1] = fy; camFwd[2] = fz

        // right = normalize(fwd x worldUp(0,1,0)) = (-fz, 0, fx)
        var rx = -fz; var ry = 0f; var rz = fx
        val rl = kotlin.math.sqrt(rx * rx + rz * rz).coerceAtLeast(1e-5f)
        rx /= rl; rz /= rl
        camRight[0] = rx; camRight[1] = ry; camRight[2] = rz

        // up = right x fwd
        camUp[0] = ry * fz - rz * fy
        camUp[1] = rz * fx - rx * fz
        camUp[2] = rx * fy - ry * fx
    }

    private fun drawSkyDome(aspect: Float) {
        val qb = screenQuadBuf ?: return
        GLES20.glDepthMask(false)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glUseProgram(skyProgram)
        GLES20.glUniform3f(GLES20.glGetUniformLocation(skyProgram, "uCamFwd"), camFwd[0], camFwd[1], camFwd[2])
        GLES20.glUniform3f(GLES20.glGetUniformLocation(skyProgram, "uCamRight"), camRight[0], camRight[1], camRight[2])
        GLES20.glUniform3f(GLES20.glGetUniformLocation(skyProgram, "uCamUp"), camUp[0], camUp[1], camUp[2])
        val tanHalf = tan(Math.toRadians(camFov * 0.5)).toFloat()
        GLES20.glUniform1f(GLES20.glGetUniformLocation(skyProgram, "uTanHalfFov"), tanHalf)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(skyProgram, "uAspect"), aspect)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(skyProgram, "uTime"), elapsedTime)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(skyProgram, "uRain"), rainIntensity)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(skyProgram, "uLightning"), lightningFlash)
        GLES20.glUniform3f(GLES20.glGetUniformLocation(skyProgram, "uZenith"), zenithRgb[0], zenithRgb[1], zenithRgb[2])
        GLES20.glUniform3f(GLES20.glGetUniformLocation(skyProgram, "uHorizon"), horizonRgb[0], horizonRgb[1], horizonRgb[2])
        GLES20.glUniform3f(GLES20.glGetUniformLocation(skyProgram, "uCloudBounce"), cloudBounceRgb[0], cloudBounceRgb[1], cloudBounceRgb[2])

        val aPos = GLES20.glGetAttribLocation(skyProgram, "aPos")
        qb.position(0)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, qb)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)
        GLES20.glDisableVertexAttribArray(aPos)

        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(true)
    }

    private fun drawSoftShadows() {
        val sb = shadowQuadBuf ?: return
        GLES20.glDepthMask(false)
        GLES20.glUseProgram(shadowProgram)
        val uMvp = GLES20.glGetUniformLocation(shadowProgram, "uMVP")
        val uAlpha = GLES20.glGetUniformLocation(shadowProgram, "uAlpha")
        val aPos = GLES20.glGetAttribLocation(shadowProgram, "aPos")
        val aUv = GLES20.glGetAttribLocation(shadowProgram, "aUv")
        sb.position(0); GLES20.glEnableVertexAttribArray(aPos); GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, sb)
        sb.position(2); GLES20.glEnableVertexAttribArray(aUv); GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 16, sb)

        // Player car soft ambient + directional ground shadow
        Matrix.setIdentityM(modelM, 0)
        Matrix.translateM(modelM, 0, physics.posX + 0.35f, physics.posY + 0.04f, physics.posZ - 0.18f)
        Matrix.rotateM(modelM, 0, Math.toDegrees(physics.heading.toDouble()).toFloat(), 0f, 1f, 0f)
        Matrix.scaleM(modelM, 0, 1.55f, 1f, 2.75f)
        Matrix.multiplyMM(mvpM, 0, vpM, 0, modelM, 0)
        GLES20.glUniformMatrix4fv(uMvp, 1, false, mvpM, 0)
        GLES20.glUniform1f(uAlpha, 0.72f)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)

        // Traffic cars soft contact shadows within 130 m
        GLES20.glUniform1f(uAlpha, 0.56f)
        for (i in physics.traffic.indices) {
            val c = physics.traffic[i]
            val dx = c.x - camX; val dz = c.z - camZ
            if (dx * dx + dz * dz > 130f * 130f) continue
            Matrix.setIdentityM(modelM, 0)
            Matrix.translateM(modelM, 0, c.x + 0.25f, c.y + 0.04f, c.z - 0.12f)
            Matrix.rotateM(modelM, 0, Math.toDegrees(c.yaw.toDouble()).toFloat(), 0f, 1f, 0f)
            Matrix.scaleM(modelM, 0, 1.45f, 1f, 2.65f)
            Matrix.multiplyMM(mvpM, 0, vpM, 0, modelM, 0)
            GLES20.glUniformMatrix4fv(uMvp, 1, false, mvpM, 0)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)
        }

        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aUv)
        GLES20.glDepthMask(true)
    }

    private fun runPostProcess(speedNorm: Float) {
        val qb = screenQuadBuf ?: return
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_BLEND)

        // Pass 1: Bright-pass extract + horizontal blur into half-res bloomFboA
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bloomFboA)
        GLES20.glViewport(0, 0, bloomW, bloomH)
        GLES20.glUseProgram(brightBlurProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sceneTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(brightBlurProgram, "uTex"), 0)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(brightBlurProgram, "uTexel"), 1.6f / bloomW, 0f)
        drawScreenQuad(brightBlurProgram, qb)

        // Pass 2: Vertical Gaussian blur into half-res bloomFboB
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bloomFboB)
        GLES20.glViewport(0, 0, bloomW, bloomH)
        GLES20.glUseProgram(blurProgram)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bloomTexA)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(blurProgram, "uTex"), 0)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(blurProgram, "uTexel"), 0f, 1.8f / bloomH)
        drawScreenQuad(blurProgram, qb)

        // Pass 3: Final composite to screen — glow bloom + high-speed radial blur + ACES tone map
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
        GLES20.glUseProgram(postProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sceneTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(postProgram, "uScene"), 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bloomTexB)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(postProgram, "uBloom"), 1)

        val speedBlur = ((physics.speedMs * 3.6f - 85f) / 180f).coerceIn(0f, 0.72f) *
            (if (cameraView == CameraView.CINEMA) 0.35f else 1.0f) +
            (if (physics.nitroActive) 0.25f else 0f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(postProgram, "uSpeedBlur"), speedBlur.coerceIn(0f, 0.9f))
        GLES20.glUniform1f(GLES20.glGetUniformLocation(postProgram, "uNitro"), if (physics.nitroActive) 1f else 0f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(postProgram, "uBloomStrength"), 0.44f + rainIntensity * 0.16f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(postProgram, "uRain"), rainIntensity)
        drawScreenQuad(postProgram, qb)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    private fun drawScreenQuad(prog: Int, qb: FloatBuffer) {
        val aPos = GLES20.glGetAttribLocation(prog, "aPos")
        val aUv = GLES20.glGetAttribLocation(prog, "aUv")
        qb.position(0); GLES20.glEnableVertexAttribArray(aPos); GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, qb)
        qb.position(2); GLES20.glEnableVertexAttribArray(aUv); GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 16, qb)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aUv)
    }

    private fun updateCamera(dt: Float) {
        if (tourMode) {
            tourTime += dt
            val pose = MovieTourPath.sample(tourTime)
            val follow = min(1f, 3.2f * dt)
            camX += (pose.camX - camX) * follow
            camY += (pose.camY - camY) * follow
            camZ += (pose.camZ - camZ) * follow
            lookX += (pose.lookX - lookX) * follow
            lookY += (pose.lookY - lookY) * follow
            lookZ += (pose.lookZ - lookZ) * follow
            tourLandmark = pose.landmark
            return
        }

        if (inMenu) {
            menuOrbitAngle += dt * 0.24f
            val dist = 6.9f
            val tx = physics.posX + sin(menuOrbitAngle) * dist
            val tz = physics.posZ + cos(menuOrbitAngle) * dist
            val ty = physics.posY + 2.1f + sin(menuOrbitAngle * 0.6f) * 0.35f
            val follow = min(1f, 4.0f * dt)
            camX += (tx - camX) * follow
            camY += (ty - camY) * follow
            camZ += (tz - camZ) * follow
            lookX = physics.posX
            lookY = physics.posY + 0.78f
            lookZ = physics.posZ
            return
        }

        val fwdX = sin(physics.heading)
        val fwdZ = cos(physics.heading)
        val rightX = cos(physics.heading)
        val rightZ = -sin(physics.heading)

        when (cameraView) {
            CameraView.CHASE -> {
                val tx = physics.posX - fwdX * 7.8f + rightX * (physics.rollVisual * 3.2f)
                val ty = physics.posY + 3.05f
                val tz = physics.posZ - fwdZ * 7.8f + rightZ * (physics.rollVisual * 3.2f)
                val follow = min(1f, 8.2f * dt)
                camX += (tx - camX) * follow
                camY += (ty - camY) * follow
                camZ += (tz - camZ) * follow
                lookX = physics.posX + fwdX * 5.5f
                lookY = physics.posY + 1.05f
                lookZ = physics.posZ + fwdZ * 5.5f
            }
            CameraView.HOOD -> {
                camX = physics.posX + fwdX * 0.65f
                camY = physics.posY + 0.96f
                camZ = physics.posZ + fwdZ * 0.65f
                lookX = physics.posX + fwdX * 26f
                lookY = physics.posY + 0.85f
                lookZ = physics.posZ + fwdZ * 26f
            }
            CameraView.COCKPIT -> {
                val driverOff = -0.385f
                camX = physics.posX + rightX * driverOff - fwdX * 0.08f
                camY = physics.posY + 0.90f
                camZ = physics.posZ + rightZ * driverOff - fwdZ * 0.08f
                lookX = physics.posX + rightX * (driverOff + 0.06f) + fwdX * 2.8f
                lookY = physics.posY + 0.72f
                lookZ = physics.posZ + rightZ * (driverOff + 0.06f) + fwdZ * 2.8f
            }
            CameraView.CINEMA -> {
                cinemaAngle += dt * 0.28f
                val dist = 16.5f
                val tx = physics.posX + sin(physics.heading + 0.65f + cinemaAngle * 0.35f) * dist
                val tz = physics.posZ + cos(physics.heading + 0.65f + cinemaAngle * 0.35f) * dist
                val ty = physics.posY + 4.4f + sin(cinemaAngle) * 1.4f
                val follow = min(1f, 3.8f * dt)
                camX += (tx - camX) * follow
                camY += (ty - camY) * follow
                camZ += (tz - camZ) * follow
                lookX = physics.posX
                lookY = physics.posY + 0.9f
                lookZ = physics.posZ
            }
        }
    }

    private fun updateParticles(dt: Float) {
        // Dynamically scale rain density from light drizzle (~220) to heavy storm (900)
        val targetCount = if (ultraGraphics) (220 + (rainIntensity * 680f).toInt()).coerceIn(220, maxRainCount) else 420
        activeRainCount = targetCount
        val fallSpeed = 24f + rainIntensity * 22f
        val slantX = 0.14f + rainIntensity * 0.26f
        val slantZ = 0.06f + rainIntensity * 0.12f
        val streakLen = 0.85f + rainIntensity * 1.35f
        val alphaBase = 0.16f + rainIntensity * 0.26f
        val rainCenterX = if (tourMode) camX else physics.posX
        val rainCenterY = if (tourMode) (camY - 12f).coerceAtLeast(0f) else physics.posY
        val rainCenterZ = if (tourMode) camZ else physics.posZ

        for (i in 0 until activeRainCount) {
            val rx = rainSeeds[i * 4]
            var ry = rainSeeds[i * 4 + 1] - fallSpeed * dt * (if (rainSeeds[i * 4 + 3] > 0.5f) 0.78f else 1.15f)
            val rz = rainSeeds[i * 4 + 2]
            if (ry < 0f) ry += 34f
            rainSeeds[i * 4 + 1] = ry

            val wx = rainCenterX + rx
            val wz = rainCenterZ + rz
            val layerScale = if (rainSeeds[i * 4 + 3] > 0.5f) 0.72f else 1.15f
            val bi = i * 14
            val rCol = 0.56f + horizonRgb[0] * 0.5f
            val gCol = 0.84f + horizonRgb[1] * 0.3f
            val bCol = 1.0f
            rainVerts[bi] = wx; rainVerts[bi + 1] = rainCenterY + ry; rainVerts[bi + 2] = wz
            rainVerts[bi + 3] = rCol; rainVerts[bi + 4] = gCol; rainVerts[bi + 5] = bCol; rainVerts[bi + 6] = alphaBase * layerScale
            rainVerts[bi + 7] = wx + slantX * streakLen; rainVerts[bi + 8] = rainCenterY + ry - streakLen * layerScale; rainVerts[bi + 9] = wz + slantZ * streakLen
            rainVerts[bi + 10] = rCol * 0.6f; rainVerts[bi + 11] = gCol * 0.8f; rainVerts[bi + 12] = bCol; rainVerts[bi + 13] = 0.03f
        }
        rainBuf.clear(); rainBuf.put(rainVerts, 0, activeRainCount * 14); rainBuf.position(0)

        // Drift sparks & wet tire spray from rear tires
        val fwdX = sin(physics.heading); val fwdZ = cos(physics.heading)
        val rightX = cos(physics.heading); val rightZ = -sin(physics.heading)
        for (i in 0 until sparkCount) {
            var life = sparkLife[i] - dt * 2.3f
            if (life <= 0f) {
                if (physics.isDrifting || physics.nitroActive) {
                    val side = if (i % 2 == 0) -0.92f else 0.92f
                    sparkPos[i * 3] = physics.posX - fwdX * 1.65f + rightX * side
                    sparkPos[i * 3 + 1] = physics.posY + 0.16f
                    sparkPos[i * 3 + 2] = physics.posZ - fwdZ * 1.65f + rightZ * side
                    sparkVel[i * 3] = -fwdX * 9f + (rng.nextFloat() - 0.5f) * 6.5f
                    sparkVel[i * 3 + 1] = 1.4f + rng.nextFloat() * 3.6f
                    sparkVel[i * 3 + 2] = -fwdZ * 9f + (rng.nextFloat() - 0.5f) * 6.5f
                    life = 0.45f + rng.nextFloat() * 0.55f
                } else {
                    life = 0f
                }
            }
            sparkLife[i] = life
            val bi = i * 14
            if (life > 0f) {
                sparkPos[i * 3] += sparkVel[i * 3] * dt
                sparkPos[i * 3 + 1] += sparkVel[i * 3 + 1] * dt
                sparkPos[i * 3 + 2] += sparkVel[i * 3 + 2] * dt
                sparkVel[i * 3 + 1] -= 7.5f * dt
                val x = sparkPos[i * 3]; val y = sparkPos[i * 3 + 1]; val z = sparkPos[i * 3 + 2]
                val isNitro = physics.nitroActive
                val sr = if (isNitro) 0.35f else 1.0f
                val sg = if (isNitro) 0.95f else 0.65f
                val sb = if (isNitro) 1.0f else 0.20f
                sparkVerts[bi] = x; sparkVerts[bi + 1] = y; sparkVerts[bi + 2] = z
                sparkVerts[bi + 3] = sr; sparkVerts[bi + 4] = sg; sparkVerts[bi + 5] = sb; sparkVerts[bi + 6] = life
                sparkVerts[bi + 7] = x - sparkVel[i * 3] * 0.05f
                sparkVerts[bi + 8] = y - sparkVel[i * 3 + 1] * 0.05f
                sparkVerts[bi + 9] = z - sparkVel[i * 3 + 2] * 0.05f
                sparkVerts[bi + 10] = sr; sparkVerts[bi + 11] = sg; sparkVerts[bi + 12] = sb; sparkVerts[bi + 13] = 0f
            } else {
                sparkVerts[bi + 6] = 0f; sparkVerts[bi + 13] = 0f
            }
        }
        sparkBuf.clear(); sparkBuf.put(sparkVerts); sparkBuf.position(0)
    }

    private fun drawGround(eyeX: Float, eyeY: Float, eyeZ: Float) {
        val gb = groundBuf ?: return
        val fwdX = sin(physics.heading); val fwdZ = cos(physics.heading)
        val rightX = cos(physics.heading); val rightZ = -sin(physics.heading)

        GLES20.glUseProgram(groundProgram)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(groundProgram, "uMVP"), 1, false, vpM, 0)
        GLES20.glUniform3f(GLES20.glGetUniformLocation(groundProgram, "uCamPos"), eyeX, eyeY, eyeZ)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(groundProgram, "uTime"), elapsedTime)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(groundProgram, "uRain"), rainIntensity)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(groundProgram, "uUltra"), if (ultraGraphics) 1f else 0f)
        GLES20.glUniform3f(GLES20.glGetUniformLocation(groundProgram, "uFogColor"), if (ultraGraphics) fogRgb[0] else 0.032f, if (ultraGraphics) fogRgb[1] else 0.056f, if (ultraGraphics) fogRgb[2] else 0.125f)
        GLES20.glUniform3f(GLES20.glGetUniformLocation(groundProgram, "uHorizon"), horizonRgb[0], horizonRgb[1], horizonRgb[2])
        GLES20.glUniform3f(GLES20.glGetUniformLocation(groundProgram, "uCarPos"), physics.posX, physics.posY, physics.posZ)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(groundProgram, "uCarFwd"), fwdX, fwdZ)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(groundProgram, "uCarRight"), rightX, rightZ)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(groundProgram, "uBrakeBoost"), if (physics.isBraking) 1.0f else 0.0f)

        val aPos = GLES20.glGetAttribLocation(groundProgram, "aPos")
        gb.position(0)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 12, gb)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)
        GLES20.glDisableVertexAttribArray(aPos)
    }

    private fun drawMesh(mesh: GpuMesh, model: FloatArray) {
        Matrix.multiplyMM(mvpM, 0, vpM, 0, model, 0)
        GLES20.glUniformMatrix4fv(mLocMvp, 1, false, mvpM, 0)
        GLES20.glUniformMatrix4fv(mLocModel, 1, false, model, 0)

        val stride = 40
        GLES20.glEnableVertexAttribArray(mLocPos)
        GLES20.glEnableVertexAttribArray(mLocNrm)
        GLES20.glEnableVertexAttribArray(mLocCol)
        GLES20.glEnableVertexAttribArray(mLocEm)

        if (mesh.vboId != 0) {
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, mesh.vboId)
            GLES20.glVertexAttribPointer(mLocPos, 3, GLES20.GL_FLOAT, false, stride, 0)
            GLES20.glVertexAttribPointer(mLocNrm, 3, GLES20.GL_FLOAT, false, stride, 12)
            GLES20.glVertexAttribPointer(mLocCol, 3, GLES20.GL_FLOAT, false, stride, 24)
            GLES20.glVertexAttribPointer(mLocEm, 1, GLES20.GL_FLOAT, false, stride, 36)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, mesh.vertexCount)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        } else {
            val fb = mesh.fallback.vertexBuffer
            fb.position(0); GLES20.glVertexAttribPointer(mLocPos, 3, GLES20.GL_FLOAT, false, stride, fb)
            fb.position(3); GLES20.glVertexAttribPointer(mLocNrm, 3, GLES20.GL_FLOAT, false, stride, fb)
            fb.position(6); GLES20.glVertexAttribPointer(mLocCol, 3, GLES20.GL_FLOAT, false, stride, fb)
            fb.position(9); GLES20.glVertexAttribPointer(mLocEm, 1, GLES20.GL_FLOAT, false, stride, fb)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, mesh.vertexCount)
        }

        GLES20.glDisableVertexAttribArray(mLocPos)
        GLES20.glDisableVertexAttribArray(mLocNrm)
        GLES20.glDisableVertexAttribArray(mLocCol)
        GLES20.glDisableVertexAttribArray(mLocEm)
    }

    private fun drawLines(buf: FloatBuffer, count: Int, widthPx: Float) {
        GLES20.glUseProgram(lineProgram)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(lineProgram, "uMVP"), 1, false, vpM, 0)
        GLES20.glLineWidth(widthPx)
        val aPos = GLES20.glGetAttribLocation(lineProgram, "aPos")
        val aCol = GLES20.glGetAttribLocation(lineProgram, "aCol")
        buf.position(0); GLES20.glEnableVertexAttribArray(aPos); GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 28, buf)
        buf.position(3); GLES20.glEnableVertexAttribArray(aCol); GLES20.glVertexAttribPointer(aCol, 4, GLES20.GL_FLOAT, false, 28, buf)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, count)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aCol)
    }

    private fun compileShader(type: Int, src: String): Int {
        val sh = GLES20.glCreateShader(type)
        GLES20.glShaderSource(sh, src)
        GLES20.glCompileShader(sh)
        return sh
    }

    private fun createProgram(vs: String, fs: String): Int {
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, compileShader(GLES20.GL_VERTEX_SHADER, vs))
        GLES20.glAttachShader(prog, compileShader(GLES20.GL_FRAGMENT_SHADER, fs))
        GLES20.glLinkProgram(prog)
        return prog
    }

    companion object {
        // ── Procedural Evolving Sky Dome + 3-Layer Moving Storm Clouds + Lightning ──
        private const val SKY_VERT = """
            attribute vec2 aPos;
            varying vec2 vNdc;
            void main() {
                vNdc = aPos;
                gl_Position = vec4(aPos, 0.999, 1.0);
            }
        """

        private const val SKY_FRAG = """
            precision mediump float;
            uniform vec3 uCamFwd;
            uniform vec3 uCamRight;
            uniform vec3 uCamUp;
            uniform float uTanHalfFov;
            uniform float uAspect;
            uniform float uTime;
            uniform float uRain;
            uniform float uLightning;
            uniform vec3 uZenith;
            uniform vec3 uHorizon;
            uniform vec3 uCloudBounce;
            varying vec2 vNdc;

            float hash(vec2 p) {
                return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
            }

            float vnoise(vec2 p) {
                vec2 i = floor(p);
                vec2 f = fract(p);
                vec2 u = f * f * (3.0 - 2.0 * f);
                return mix(
                    mix(hash(i), hash(i + vec2(1.0, 0.0)), u.x),
                    mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), u.x),
                    u.y
                );
            }

            float fbm(vec2 p) {
                float v = 0.0;
                float a = 0.52;
                v += a * vnoise(p); p *= 2.03; a *= 0.5;
                v += a * vnoise(p); p *= 2.01; a *= 0.5;
                v += a * vnoise(p);
                return v;
            }

            void main() {
                vec3 dir = normalize(uCamFwd + uCamRight * (vNdc.x * uAspect * uTanHalfFov) + uCamUp * (vNdc.y * uTanHalfFov));
                float elev = clamp(dir.y, 0.0, 1.0);

                // Smooth changing sky zenith -> horizon gradient
                vec3 col = mix(uHorizon, uZenith, pow(elev, 0.58));

                // Subtle stars visible in light rain breaks high overhead
                if (elev > 0.15 && uRain < 0.72) {
                    vec2 st = floor(dir.xz / max(0.08, dir.y) * 58.0);
                    float sh = hash(st);
                    if (sh > 0.992) {
                        float tw = 0.65 + 0.35 * sin(uTime * 2.4 + sh * 100.0);
                        col += vec3(0.65, 0.80, 1.0) * tw * (0.72 - uRain) * 0.75 * elev;
                    }
                }

                // Multi-layer moving volumetric-feel clouds lit from below by city neon bounce
                if (dir.y > 0.015) {
                    vec2 uv = dir.xz / (dir.y + 0.22);
                    vec2 wind1 = vec2(uTime * 0.032, uTime * 0.014);
                    vec2 wind2 = vec2(uTime * 0.056, -uTime * 0.018);
                    float c1 = fbm(uv * 1.15 + wind1);
                    float c2 = fbm(uv * 2.35 + wind2 + vec2(3.7, 1.2));
                    float cloud = smoothstep(0.46 - uRain * 0.14, 0.84, c1 * 0.70 + c2 * 0.35);
                    float edge = smoothstep(0.28, 0.55, c1) * (1.0 - smoothstep(0.55, 0.88, c1));

                    vec3 darkCloud = uZenith * 0.55 + vec3(0.015, 0.020, 0.040);
                    vec3 litUnder = uCloudBounce * (0.45 + 0.45 * (1.0 - elev)) + vec3(0.22, 0.34, 0.52) * edge * 0.35;
                    vec3 cloudCol = mix(darkCloud, litUnder, (0.35 + 0.55 * (1.0 - elev)) * (1.0 - 0.3 * c2));

                    // Distant sheet lightning glow inside heavy storm clouds
                    cloudCol += vec3(0.62, 0.82, 1.0) * uLightning * cloud * smoothstep(0.3, 0.85, c2) * 0.75;

                    float horizonFade = smoothstep(0.015, 0.22, dir.y);
                    col = mix(col, cloudCol, cloud * horizonFade * (0.62 + uRain * 0.30));
                }

                // Distant city horizon glow band
                col += uCloudBounce * exp(-elev * 9.5) * 0.42;
                gl_FragColor = vec4(col, 1.0);
            }
        """

        // ── Soft Ground Contact Shadow Decal ──
        private const val SHADOW_VERT = """
            uniform mat4 uMVP;
            attribute vec2 aPos;
            attribute vec2 aUv;
            varying vec2 vUv;
            void main() {
                vUv = aUv;
                gl_Position = uMVP * vec4(aPos.x, 0.0, aPos.y, 1.0);
            }
        """

        private const val SHADOW_FRAG = """
            precision mediump float;
            uniform float uAlpha;
            varying vec2 vUv;
            void main() {
                float d = length(vUv);
                float soft = smoothstep(1.0, 0.22, d);
                gl_FragColor = vec4(0.0, 0.0, 0.02, soft * uAlpha);
            }
        """

        // ── City / Car / Traffic / Pedestrians Shader with Height Fog & Wet Clearcoat ──
        private const val MESH_VERT = """
            uniform mat4 uMVP;
            uniform mat4 uModel;
            attribute vec3 aPos;
            attribute vec3 aNrm;
            attribute vec3 aCol;
            attribute float aEm;
            varying vec3 vWorldPos;
            varying vec3 vNrm;
            varying vec3 vCol;
            varying float vEm;
            void main() {
                vec4 wp = uModel * vec4(aPos, 1.0);
                vWorldPos = wp.xyz;
                vNrm = normalize(mat3(uModel[0].xyz, uModel[1].xyz, uModel[2].xyz) * aNrm);
                vCol = aCol;
                vEm = aEm;
                gl_Position = uMVP * vec4(aPos, 1.0);
            }
        """

        private const val MESH_FRAG = """
            precision mediump float;
            uniform vec3 uFogColor;
            uniform vec3 uSkyZenith;
            uniform vec3 uCamPos;
            uniform float uBrakeBoost;
            uniform float uTime;
            uniform float uRainIntensity;
            uniform float uUltra;
            varying vec3 vWorldPos;
            varying vec3 vNrm;
            varying vec3 vCol;
            varying float vEm;
            void main() {
                vec3 n = normalize(vNrm);
                vec3 v = normalize(uCamPos - vWorldPos);
                vec3 l1 = normalize(vec3(0.42, 0.80, 0.40));
                vec3 l2 = normalize(vec3(-0.62, 0.38, -0.58));
                float d1 = abs(dot(n, l1));
                float d2 = abs(dot(n, l2));
                vec3 h = normalize(l1 + v);
                float specPow = mix(28.0, 44.0, uUltra);
                float spec = pow(max(0.0, dot(n, h)), specPow) * mix(0.42, 0.72, uUltra);
                float fres = pow(1.0 - max(0.0, abs(dot(n, v))), 3.2);

                // Soft street-level ambient occlusion grounding tall buildings & cars
                float ao = mix(1.0, mix(0.62, 1.0, smoothstep(0.0, 5.5, vWorldPos.y)), uUltra);

                // Sky-tinted hemisphere ambient + subtle wet clearcoat sheen
                vec3 hemi = mix(vec3(0.08, 0.10, 0.16), uSkyZenith * 2.2 + vec3(0.14, 0.18, 0.28), n.y * 0.5 + 0.5);
                float boost = (vCol.r > 0.78 && vCol.g < 0.22) ? (1.0 + uBrakeBoost * 1.15) : 1.0;

                vec3 lit = vCol * ao * (mix(vec3(0.28), hemi + vec3(0.14), uUltra) + d1 * 0.76 + d2 * 0.36)
                    + vec3(0.62, 0.84, 1.0) * spec * (0.65 + uRainIntensity * 0.55)
                    + mix(vec3(0.08, 0.28, 0.48), uFogColor * 2.2 + vec3(0.08, 0.24, 0.42), uUltra) * fres * mix(0.38, 0.62, uUltra);

                float emGain = mix(0.88, 1.28, uUltra);
                vec3 emissive = vCol * vEm * emGain * boost;
                vec3 color = lit + emissive;

                float dist = length(uCamPos - vWorldPos);
                float baseFog = clamp(1.0 - exp(-pow(dist / mix(260.0, 215.0 - uRainIntensity * 55.0, uUltra), 2.0)), 0.0, 1.0);

                // Layered drifting fog between buildings (stronger near street canyon floor!)
                float mistWave = 0.78 + 0.22 * sin(vWorldPos.x * 0.032 + uTime * 0.25) * cos(vWorldPos.z * 0.028 - uTime * 0.18);
                float heightFog = exp(-max(0.0, vWorldPos.y) * 0.032) * (1.0 - exp(-dist * 0.0085)) * (0.36 + uRainIntensity * 0.34) * mistWave;
                float fog = clamp(max(baseFog, heightFog * uUltra), 0.0, 0.94);

                color = mix(color, uFogColor, fog);
                gl_FragColor = vec4(color, 1.0);
            }
        """

        // ── Wet Road reflecting Neon Signs, Skyscrapers, Car Tail Lights & Headlights ──
        private const val GROUND_VERT = """
            uniform mat4 uMVP;
            attribute vec3 aPos;
            varying vec3 vWorldPos;
            void main() {
                vWorldPos = aPos;
                gl_Position = uMVP * vec4(aPos, 1.0);
            }
        """

        private const val GROUND_FRAG = """
            precision mediump float;
            uniform vec3 uCamPos;
            uniform float uTime;
            uniform float uRain;
            uniform float uUltra;
            uniform vec3 uFogColor;
            uniform vec3 uHorizon;
            uniform vec3 uCarPos;
            uniform vec2 uCarFwd;
            uniform vec2 uCarRight;
            uniform float uBrakeBoost;
            varying vec3 vWorldPos;

            void main() {
                float wx = vWorldPos.x;
                float wz = vWorldPos.z;
                float dist = length(uCamPos - vWorldPos);

                // Water canal & harbor sea with shimmering neon reflection bands
                if (wz < -680.0 || (wz > -360.0 && wz < -180.0)) {
                    float rip = (0.032 + uRain * 0.025) * sin(wx * 0.28 + uTime * 2.2)
                              + (0.024 + uRain * 0.018) * cos(wz * 0.34 - uTime * 1.7);
                    float glow = 0.18 * exp(-abs(wx) * 0.014) + 0.12 * exp(-abs(wx - 400.0) * 0.016);
                    vec3 wc = vec3(0.014, 0.052 + rip, 0.115 + rip * 1.5)
                            + mix(vec3(0.02, 0.18, 0.22), uHorizon * 1.4 + vec3(0.05, 0.22, 0.32), uUltra) * glow;
                    float fog = clamp(1.0 - exp(-pow(dist / 260.0, 2.0)), 0.0, 1.0);
                    gl_FragColor = vec4(mix(wc, uFogColor, fog), 1.0);
                    return;
                }

                // Distance to nearest main boulevard & side street
                float dxm = min(abs(wx), min(abs(wx + 400.0), abs(wx - 400.0)));
                float dzm = min(min(abs(wz + 520.0), abs(wz + 100.0)), min(abs(wz - 240.0), abs(wz - 560.0)));
                bool onMx = dxm <= 12.0;
                bool onMz = dzm <= 12.0;
                float dxs = min(abs(wx + 200.0), abs(wx - 200.0));
                float dzs = min(abs(wz - 70.0), abs(wz - 400.0));
                bool onSide = (wz > -180.0 && wz < 580.0) && (dxs <= 5.0 || dzs <= 5.0);

                // Animated raindrop ripple rings & organic wet puddle map
                float ripRing = sin(length(fract(vec2(wx, wz) * 0.35) - 0.5) * 28.0 - uTime * 9.0) * 0.5 + 0.5;
                float ripple = smoothstep(0.65, 0.98, ripRing) * uRain * uUltra * 0.022;
                float puddle = clamp(0.45 + 0.55 * sin(wx * 0.15 + 0.7) * cos(wz * 0.13 - 0.4) + sin(wx * 0.07 - wz * 0.09) * 0.28, 0.0, 1.0);
                float wetness = mix(0.35, 0.65 + uRain * 0.45, puddle) * mix(0.65, 1.15, uUltra);

                vec3 col = vec3(0.024, 0.031, 0.052);
                if (onMx || onMz) {
                    // Wet dark asphalt base reflecting the shifting sky horizon
                    col = vec3(0.024, 0.032, 0.052) + uHorizon * (0.28 * wetness * uUltra) + vec3(ripple * 0.9, ripple * 1.1, ripple * 1.5);

                    // Soft sidewalk/curb ambient occlusion along road edges
                    float edgeDist = min(12.0 - dxm, 12.0 - dzm);
                    if (!onMx) edgeDist = 12.0 - dzm;
                    if (!onMz) edgeDist = 12.0 - dxm;
                    float curbAO = mix(1.0, mix(0.55, 1.0, smoothstep(0.0, 2.8, edgeDist)), uUltra);
                    col *= curbAO;

                    // Anisotropic wet neon sign & glowing skyscraper reflection pools
                    float laneDist = min(dxm, dzm);
                    float band = exp(-pow((laneDist - 8.2) / 4.2, 2.0));
                    float signPool = 0.55 + 0.45 * sin((onMx ? wz : wx) * 0.14 + (wx * 0.03));
                    float shimmer = 0.78 + 0.22 * sin(wz * 1.65 + uTime * 3.8 + wx * 0.9);
                    vec3 neonRef = vec3(0.02, 0.28, 0.44);
                    if (wx > 160.0 && wz > -180.0) {
                        // Lantern Market: warm magenta + amber paper lantern reflections
                        neonRef = mix(vec3(0.42, 0.06, 0.28), vec3(0.48, 0.24, 0.05), smoothstep(-0.3, 0.4, sin(wz * 0.11)));
                    } else if (wz <= -180.0) {
                        // Harbor Docks: emerald + cyan gantry reflections
                        neonRef = vec3(0.04, 0.34, 0.22);
                    } else {
                        // Glasscore Downtown: cyan + electric blue tower reflections + occasional amber sign bounce
                        neonRef = mix(vec3(0.03, 0.30, 0.48), vec3(0.36, 0.08, 0.28), smoothstep(0.65, 0.95, sin(wz * 0.09 + 1.2)));
                    }
                    float reflAmt = mix(band * 0.45, band * signPool * shimmer * wetness * 1.15, uUltra);
                    col += neonRef * reflAmt;

                    // Subtle streetlight pools every 42m along main avenues
                    float lampPhase = abs(fract((onMx ? wz : wx) / 42.0) - 0.5) * 42.0;
                    float lampPool = exp(-pow(lampPhase / 7.5, 2.0)) * exp(-pow((laneDist - 10.5) / 5.0, 2.0)) * uUltra;
                    col += vec3(0.20, 0.32, 0.46) * lampPool * wetness * 0.85;

                    // Lane markings & zebra crosswalks
                    if (onMx && !onMz) {
                        if (dzm >= 13.0 && dzm <= 21.0 && mod(floor((wx + 800.0) / 2.2), 2.0) < 0.5) {
                            col = mix(col, vec3(0.84, 0.90, 1.0), 0.92);
                        } else if (dxm < 0.26 || (dxm > 0.52 && dxm < 0.78)) {
                            col = mix(col, vec3(1.0, 0.68, 0.14), 0.95);
                        } else if (abs(dxm - 6.0) < 0.22 && mod(floor((wz + 800.0) / 9.0), 2.0) < 0.5) {
                            col = mix(col, vec3(0.82, 0.88, 0.98), 0.90);
                        }
                    } else if (onMz && !onMx) {
                        if (dxm >= 13.0 && dxm <= 21.0 && mod(floor((wz + 800.0) / 2.2), 2.0) < 0.5) {
                            col = mix(col, vec3(0.84, 0.90, 1.0), 0.92);
                        } else if (dzm < 0.26 || (dzm > 0.52 && dzm < 0.78)) {
                            col = mix(col, vec3(1.0, 0.68, 0.14), 0.95);
                        } else if (abs(dzm - 6.0) < 0.22 && mod(floor((wx + 800.0) / 9.0), 2.0) < 0.5) {
                            col = mix(col, vec3(0.82, 0.88, 0.98), 0.90);
                        }
                    }
                } else if (onSide) {
                    col = vec3(0.036, 0.044, 0.068) + uHorizon * (0.20 * wetness * uUltra);
                } else if (dxm <= 17.0 || dzm <= 17.0) {
                    float tile = mod(floor(wx * 0.5) + floor(wz * 0.5), 2.0) * 0.018;
                    col = vec3(0.080 + tile, 0.092 + tile, 0.125 + tile) + uHorizon * (0.14 * uUltra);
                }

                // Real-time player car HEADLIGHT beams & glowing RED TAIL-LIGHT wet road reflections!
                if (uUltra > 0.5) {
                    vec2 rel = vec2(wx - uCarPos.x, wz - uCarPos.z);
                    float cFwd = dot(rel, uCarFwd);
                    float cLat = dot(rel, uCarRight);

                    // Twin wet headlight cones sweeping forward
                    if (cFwd > 1.4 && cFwd < 36.0) {
                        float coneW = 1.1 + cFwd * 0.26;
                        float hl = exp(-pow(abs(cLat - 0.68) / (0.85 + cFwd * 0.12), 2.0))
                                 + exp(-pow(abs(cLat + 0.68) / (0.85 + cFwd * 0.12), 2.0));
                        float fall = smoothstep(36.0, 2.0, cFwd) * smoothstep(coneW * 2.2, 0.0, abs(cLat));
                        col += vec3(0.32, 0.44, 0.62) * hl * fall * (0.55 + wetness * 0.35);
                    }

                    // Twin glowing red tail-light & brake-light wet reflections streaking behind car!
                    if (cFwd < -1.2 && cFwd > -22.0) {
                        float back = -cFwd - 1.2;
                        float streakL = exp(-pow((cLat + 0.72) / (0.48 + back * 0.055), 2.0));
                        float streakR = exp(-pow((cLat - 0.72) / (0.48 + back * 0.055), 2.0));
                        float bFall = exp(-back * 0.16);
                        float ripW = 0.76 + 0.24 * sin(back * 2.8 - uTime * 8.0);
                        float brk = 1.0 + uBrakeBoost * 1.45;
                        col += vec3(0.95, 0.08, 0.16) * (streakL + streakR) * bFall * ripW * wetness * 0.68 * brk;
                    }
                }

                float fog = clamp(1.0 - exp(-pow(dist / mix(290.0, 225.0 - uRain * 48.0, uUltra), 2.0)), 0.0, 0.94);
                gl_FragColor = vec4(mix(col, uFogColor, fog), 1.0);
            }
        """

        // ── Rain Streaks & Drift Sparks ──
        private const val LINE_VERT = """
            uniform mat4 uMVP;
            attribute vec3 aPos;
            attribute vec4 aCol;
            varying vec4 vCol;
            void main() {
                vCol = aCol;
                gl_Position = uMVP * vec4(aPos, 1.0);
            }
        """

        private const val LINE_FRAG = """
            precision mediump float;
            varying vec4 vCol;
            void main() {
                gl_FragColor = vCol;
            }
        """

        // ── Post-Processing: Half-Res Bright Pass + Separable Gaussian Bloom + Motion Blur + ACES ──
        private const val POST_VERT = """
            attribute vec2 aPos;
            attribute vec2 aUv;
            varying vec2 vUv;
            void main() {
                vUv = aUv;
                gl_Position = vec4(aPos, 0.0, 1.0);
            }
        """

        private const val BRIGHT_PASS_FRAG = """
            precision mediump float;
            uniform sampler2D uTex;
            uniform vec2 uTexel;
            varying vec2 vUv;

            vec3 extractBright(vec3 c) {
                float lum = dot(c, vec3(0.299, 0.587, 0.114));
                float soft = smoothstep(0.38, 0.88, lum);
                return c * soft;
            }

            void main() {
                vec3 sum = extractBright(texture2D(uTex, vUv).rgb) * 0.24;
                sum += extractBright(texture2D(uTex, vUv + uTexel * 1.5).rgb) * 0.20;
                sum += extractBright(texture2D(uTex, vUv - uTexel * 1.5).rgb) * 0.20;
                sum += extractBright(texture2D(uTex, vUv + uTexel * 3.5).rgb) * 0.18;
                sum += extractBright(texture2D(uTex, vUv - uTexel * 3.5).rgb) * 0.18;
                gl_FragColor = vec4(sum, 1.0);
            }
        """

        private const val BLUR_FRAG = """
            precision mediump float;
            uniform sampler2D uTex;
            uniform vec2 uTexel;
            varying vec2 vUv;
            void main() {
                vec3 sum = texture2D(uTex, vUv).rgb * 0.26;
                sum += texture2D(uTex, vUv + uTexel * 1.6).rgb * 0.22;
                sum += texture2D(uTex, vUv - uTexel * 1.6).rgb * 0.22;
                sum += texture2D(uTex, vUv + uTexel * 3.8).rgb * 0.15;
                sum += texture2D(uTex, vUv - uTexel * 3.8).rgb * 0.15;
                gl_FragColor = vec4(sum, 1.0);
            }
        """

        private const val POST_FRAG = """
            precision mediump float;
            uniform sampler2D uScene;
            uniform sampler2D uBloom;
            uniform float uSpeedBlur;
            uniform float uNitro;
            uniform float uBloomStrength;
            uniform float uRain;
            varying vec2 vUv;

            vec3 aces(vec3 x) {
                return clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
            }

            void main() {
                vec2 center = vec2(0.5, 0.48);
                vec2 dir = vUv - center;
                float edge = length(dir);

                // Slight radial high-speed motion blur (crisp center, subtle silky smear at edges!)
                vec3 scene;
                if (uSpeedBlur > 0.03) {
                    vec2 stepV = dir * (uSpeedBlur * 0.012);
                    scene = texture2D(uScene, vUv).rgb * 0.44;
                    scene += texture2D(uScene, clamp(vUv - stepV * 1.0, 0.001, 0.999)).rgb * 0.24;
                    scene += texture2D(uScene, clamp(vUv - stepV * 2.0, 0.001, 0.999)).rgb * 0.18;
                    scene += texture2D(uScene, clamp(vUv - stepV * 3.0, 0.001, 0.999)).rgb * 0.14;
                    if (uNitro > 0.5) {
                        vec2 ca = dir * 0.005 * edge;
                        scene.r = mix(scene.r, texture2D(uScene, clamp(vUv + ca, 0.001, 0.999)).r, 0.45);
                        scene.b = mix(scene.b, texture2D(uScene, clamp(vUv - ca, 0.001, 0.999)).b, 0.45);
                    }
                } else {
                    scene = texture2D(uScene, vUv).rgb;
                }

                // Soft additive glow bloom on EVERY light (neon signs, tail lights, lamps, windows!)
                vec3 bloom = texture2D(uBloom, vUv).rgb;
                vec3 col = scene + bloom * uBloomStrength;

                // Subtle rainy-night cinematic contrast & edge vignette
                float vig = 1.0 - smoothstep(0.42, 0.98, edge) * (0.34 + uRain * 0.08);
                col *= vig;
                col = aces(col * 0.98);
                gl_FragColor = vec4(col, 1.0);
            }
        """
    }
}
