package com.example.game

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.random.Random

/**
 * OpenGL ES 2.0 scalable cinematic 3D renderer for Neon Monsoon.
 *
 * Quality tiers (LOW / MEDIUM / HIGH / ULTRA) scale:
 * - Procedural world-scale layered noise (asphalt, concrete, metal, paint, foliage, fabric)
 * - Tangent-space normal mapping via orthonormal TBN basis constructed from surface normals
 * - Per-material roughness mapping & dynamic rain wetness response
 * - Mobile-friendly contact, curb, base & crevice ambient occlusion
 * - Soft directional shadows following sun/moon cycle:
 *     LOW=off, MEDIUM=neutral decals, HIGH=directional projected decals,
 *     ULTRA=512x512 RGBA-packed depth shadow map FBO (4-tap PCF + texel snapping + slope bias)
 * - Approximate wrap-diffuse + backlit subsurface scattering strictly on FOLIAGE, WATER, FABRIC
 * - Selective mirrored-camera planar reflections (exact uReflVP projection, clip y<0):
 *     LOW/MEDIUM=analytical pools, HIGH=1/4-res FBO, ULTRA=1/2-res FBO
 * - Animated water caustics on canal/harbor water, waterfall & wet puddle borders
 * - Schlick Fresnel rim lighting with realistic per-material F0
 * - Distance + layered canyon height mist + analytical headlight/streetlight volumetric scattering
 * - Half-resolution separable bloom + radial high-speed motion blur + ACES filmic tone mapping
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
    @Volatile var graphicsQuality: GraphicsQuality = GraphicsQuality.ULTRA
    @Volatile var selectedCar: CarSpec = CarSpec.KAZE_GTX
    @Volatile var weatherMode: WeatherMode = WeatherMode.DYNAMIC
    @Volatile var timeOfDay: TimeOfDay = TimeOfDay.AUTO
    @Volatile var worldLocation: WorldLocation = WorldLocation.DUBAI
    @Volatile var gameMode: GameMode = GameMode.FREE_ROAM
    @Volatile var inMenu: Boolean = true
    @Volatile var tourMode: Boolean = false

    val raceManager = RaceManager()
    val replaySystem = ReplaySystem()
    @Volatile var onRaceFinished: (RaceResultRecord) -> Unit = {}

    private var builtCar: CarSpec = CarSpec.KAZE_GTX
    private var tourTime: Float = 0f
    private var tourLandmark: String = "SKYLINE TOWER"
    private var menuOrbitAngle: Float = 0.65f

    private var meshProgram = 0
    private var groundProgram = 0
    private var lineProgram = 0
    private var skyProgram = 0
    private var shadowProgram = 0
    private var depthProgram = 0
    private var brightBlurProgram = 0
    private var blurProgram = 0
    private var postProgram = 0

    // Offscreen FBOs: scene + half-res bloom ping-pong + planar reflection + RGBA depth shadow map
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

    private var reflFbo = 0
    private var reflTex = 0
    private var reflDepthRb = 0
    private var reflFboReady = false
    private var reflW = 320
    private var reflH = 180
    private var allocatedReflDivisor = 0

    private var shadowFbo = 0
    private var shadowTex = 0
    private var shadowDepthRb = 0
    private var shadowFboReady = false

    // 1x1 fallback textures so inactive GLSL samplers always reference valid textures in GLES 2.0
    private var dummyWhiteTex = 0
    private var dummyBlackTex = 0

    private class GpuMesh(val vboId: Int, val vertexCount: Int, val fallback: GlMesh)

    private class PrebuiltAssets(
        val carSpec: CarSpec,
        val colliders: List<Aabb2D>,
        val cityMesh: GlMesh,
        val carBodyMesh: GlMesh,
        val wheelMesh: GlMesh,
        val steeringWheelMesh: GlMesh,
        val nosFlameMesh: GlMesh,
        val checkpointGateMesh: GlMesh,
        val trafficMesh: GlMesh,
        val pedMesh: GlMesh,
        val groundBuf: FloatBuffer,
    )

    private class RebuiltCarSet(
        val spec: CarSpec,
        val body: GlMesh,
        val wheel: GlMesh,
        val steering: GlMesh,
    )

    @Volatile private var prebuilt: PrebuiltAssets? = null
    @Volatile private var prebuildStarted = false
    private var initStage = 0
    private var sceneAssetsUploaded = false
    private var pendingCarBuild: CarSpec? = null
    @Volatile private var rebuiltCarReady: RebuiltCarSet? = null

    private var cityGpu: GpuMesh? = null
    private var carBodyGpu: GpuMesh? = null
    private var wheelGpu: GpuMesh? = null
    private var steeringWheelGpu: GpuMesh? = null
    private var nosFlameGpu: GpuMesh? = null
    private var checkpointGateGpu: GpuMesh? = null
    private var trafficGpu: GpuMesh? = null
    private var pedGpu: GpuMesh? = null
    private var groundBuf: FloatBuffer? = null
    private var screenQuadBuf: FloatBuffer? = null
    private var shadowQuadBuf: FloatBuffer? = null

    // Cached mesh program locations (prevents per-draw JNI string lookups)
    private var mLocMvp = -1
    private var mLocModel = -1
    private var mLocLightVp = -1
    private var mLocPos = -1
    private var mLocNrm = -1
    private var mLocCol = -1
    private var mLocEm = -1
    private var mLocMat = -1
    private var mLocFogColor = -1
    private var mLocCamPos = -1
    private var mLocBrakeBoost = -1
    private var mLocTime = -1
    private var mLocRain = -1
    private var mLocQuality = -1
    private var mLocSkyZen = -1
    private var mLocLightDir = -1
    private var mLocLightColor = -1
    private var mLocHasShadow = -1
    private var mLocShadowTex = -1
    private var mLocClipBelowY = -1
    private var mLocCarPos = -1
    private var mLocCarFwd = -1
    private var mLocTint = -1

    // Cached depth pass locations
    private var dLocLightMvp = -1
    private var dLocPos = -1

    // Cached ground pass locations
    private var gLocMvp = -1
    private var gLocReflVp = -1
    private var gLocLightVp = -1
    private var gLocPos = -1
    private var gLocCamPos = -1
    private var gLocTime = -1
    private var gLocRain = -1
    private var gLocQuality = -1
    private var gLocFogColor = -1
    private var gLocHorizon = -1
    private var gLocLightDir = -1
    private var gLocLightColor = -1
    private var gLocCarPos = -1
    private var gLocCarFwd = -1
    private var gLocCarRight = -1
    private var gLocBrakeBoost = -1
    private var gLocHasRefl = -1
    private var gLocReflTex = -1
    private var gLocHasShadow = -1
    private var gLocShadowTex = -1

    // Cached sky, contact shadow, line & post-process locations
    private var sLocCamFwd = -1
    private var sLocCamRight = -1
    private var sLocCamUp = -1
    private var sLocTanHalfFov = -1
    private var sLocAspect = -1
    private var sLocTime = -1
    private var sLocRain = -1
    private var sLocLightning = -1
    private var sLocQuality = -1
    private var sLocLightDir = -1
    private var sLocZenith = -1
    private var sLocHorizon = -1
    private var sLocCloudBounce = -1
    private var sLocPos = -1

    private var shLocMvp = -1
    private var shLocAlpha = -1
    private var shLocPos = -1
    private var shLocUv = -1

    private var lLocMvp = -1
    private var lLocPos = -1
    private var lLocCol = -1

    private var brLocTex = -1
    private var brLocTexel = -1
    private var brLocPos = -1
    private var brLocUv = -1

    private var blLocTex = -1
    private var blLocTexel = -1
    private var blLocPos = -1
    private var blLocUv = -1

    private var pLocScene = -1
    private var pLocBloom = -1
    private var pLocSpeedBlur = -1
    private var pLocNitro = -1
    private var pLocBloomStrength = -1
    private var pLocRain = -1
    private var pLocPos = -1
    private var pLocUv = -1

    // Matrices
    private val projM = FloatArray(16)
    private val viewM = FloatArray(16)
    private val vpM = FloatArray(16)
    private val reflViewM = FloatArray(16)
    private val reflVpM = FloatArray(16)
    private val lightProjM = FloatArray(16)
    private val lightViewM = FloatArray(16)
    private val lightVpM = FloatArray(16)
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

    // Camera bases for procedural sky dome ray direction (main + mirrored reflection)
    private val camFwd = FloatArray(3)
    private val camRight = FloatArray(3)
    private val camUp = FloatArray(3)
    private val reflFwd = FloatArray(3)
    private val reflRight = FloatArray(3)
    private val reflUp = FloatArray(3)

    // Dynamic atmosphere & sun/moon directional light state
    private var rainIntensity = 0.58f
    private var lightningFlash = 0f
    private var nextLightningTimer = 11f
    private val fogRgb = FloatArray(3)
    private val zenithRgb = FloatArray(3)
    private val horizonRgb = FloatArray(3)
    private val cloudBounceRgb = FloatArray(3)
    private val lightDir = floatArrayOf(0.42f, 0.80f, 0.40f)
    private val lightColor = floatArrayOf(0.75f, 0.85f, 1.0f)

    // Multi-layer dynamic rain streaks (up to 900 streaks) + drift sparks (110 lines)
    private val maxRainCount = 900
    private val rainSeeds = FloatArray(maxRainCount * 4)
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

    private var sparkBurstX = 0f
    private var sparkBurstY = 0.65f
    private var sparkBurstZ = 0f
    private var sparkBurstStrength = 0f
    @Volatile private var pendingSparkBurst = false

    fun spawnImpactSparks(x: Float, y: Float, z: Float, strength: Float) {
        sparkBurstX = x
        sparkBurstY = y
        sparkBurstZ = z
        sparkBurstStrength = strength.coerceIn(0.2f, 1.0f)
        pendingSparkBurst = true
    }

    /** Kick off CPU-only city & car mesh generation immediately on a daemon thread. */
    fun startPrebuild() {
        if (prebuildStarted) return
        prebuildStarted = true
        val targetCar = selectedCar
        Thread({
            val tempPhysics = PhysicsEngine()
            val city = CityAndCarMeshes.buildCityMesh(tempPhysics)
            val body = CityAndCarMeshes.buildPlayerCarBody(targetCar)
            val wheel = CityAndCarMeshes.buildWheelMesh(car = targetCar)
            val steering = CityAndCarMeshes.buildSteeringWheelWithHands(targetCar)
            val flame = CityAndCarMeshes.buildNosFlameMesh()
            val gate = CityAndCarMeshes.buildCheckpointGateMesh()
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
                nosFlameMesh = flame,
                checkpointGateMesh = gate,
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

        // Reset GL handles cleanly on fresh/restored EGL context
        initStage = 0
        sceneAssetsUploaded = false
        fboReady = false
        reflFboReady = false
        shadowFboReady = false
        allocatedReflDivisor = 0
        sceneFbo = 0; sceneTex = 0; sceneDepthRb = 0
        bloomFboA = 0; bloomTexA = 0; bloomFboB = 0; bloomTexB = 0
        reflFbo = 0; reflTex = 0; reflDepthRb = 0
        shadowFbo = 0; shadowTex = 0; shadowDepthRb = 0
        dummyWhiteTex = 0; dummyBlackTex = 0
        meshProgram = 0; groundProgram = 0; lineProgram = 0
        skyProgram = 0; shadowProgram = 0; depthProgram = 0
        brightBlurProgram = 0; blurProgram = 0; postProgram = 0
        cityGpu = null; carBodyGpu = null; wheelGpu = null
        steeringWheelGpu = null; nosFlameGpu = null; checkpointGateGpu = null
        trafficGpu = null; pedGpu = null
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

        dummyWhiteTex = createSolidTex(255, 255, 255, 255)
        dummyBlackTex = createSolidTex(0, 0, 0, 255)

        Matrix.setIdentityM(reflVpM, 0)
        Matrix.setIdentityM(lightVpM, 0)
        startPrebuild()
        lastFrameNs = System.nanoTime()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceWidth = maxOf(1, width)
        surfaceHeight = maxOf(1, height)
        GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
        val aspect = surfaceWidth.toFloat() / surfaceHeight
        Matrix.perspectiveM(projM, 0, camFov, aspect, 0.15f, 520f)
        if (initStage >= 3) {
            createPostFbos(surfaceWidth, surfaceHeight, graphicsQuality)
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
                mesh.vertexCount * GlMesh.STRIDE_BYTES,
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
            // Stage 0 renders Frame 1 immediately so Android SurfaceSyncGroup marks ready quickly
            0 -> initStage = 1
            1 -> {
                meshProgram = createProgram(MESH_VERT, MESH_FRAG, "MESH")
                groundProgram = createProgram(GROUND_VERT, GROUND_FRAG, "GROUND")
                lineProgram = createProgram(LINE_VERT, LINE_FRAG, "LINE")
                shadowProgram = createProgram(SHADOW_VERT, SHADOW_FRAG, "SHADOW_DECAL")
                depthProgram = createProgram(DEPTH_VERT, DEPTH_FRAG, "DEPTH_SHADOW")
                cacheLocations()
                initStage = 2
            }
            2 -> {
                skyProgram = createProgram(SKY_VERT, SKY_FRAG, "SKY")
                brightBlurProgram = createProgram(POST_VERT, BRIGHT_PASS_FRAG, "BRIGHT")
                blurProgram = createProgram(POST_VERT, BLUR_FRAG, "BLUR")
                postProgram = createProgram(POST_VERT, POST_FRAG, "POST")
                cacheLocations()
                createPostFbos(surfaceWidth, surfaceHeight, graphicsQuality)
                initStage = 3
            }
        }
    }

    private fun cacheLocations() {
        if (meshProgram != 0) {
            mLocMvp = GLES20.glGetUniformLocation(meshProgram, "uMVP")
            mLocModel = GLES20.glGetUniformLocation(meshProgram, "uModel")
            mLocLightVp = GLES20.glGetUniformLocation(meshProgram, "uLightVP")
            mLocPos = GLES20.glGetAttribLocation(meshProgram, "aPos")
            mLocNrm = GLES20.glGetAttribLocation(meshProgram, "aNrm")
            mLocCol = GLES20.glGetAttribLocation(meshProgram, "aCol")
            mLocEm = GLES20.glGetAttribLocation(meshProgram, "aEm")
            mLocMat = GLES20.glGetAttribLocation(meshProgram, "aMat")
            mLocFogColor = GLES20.glGetUniformLocation(meshProgram, "uFogColor")
            mLocCamPos = GLES20.glGetUniformLocation(meshProgram, "uCamPos")
            mLocBrakeBoost = GLES20.glGetUniformLocation(meshProgram, "uBrakeBoost")
            mLocTime = GLES20.glGetUniformLocation(meshProgram, "uTime")
            mLocRain = GLES20.glGetUniformLocation(meshProgram, "uRainIntensity")
            mLocQuality = GLES20.glGetUniformLocation(meshProgram, "uQuality")
            mLocSkyZen = GLES20.glGetUniformLocation(meshProgram, "uSkyZenith")
            mLocLightDir = GLES20.glGetUniformLocation(meshProgram, "uLightDir")
            mLocLightColor = GLES20.glGetUniformLocation(meshProgram, "uLightColor")
            mLocHasShadow = GLES20.glGetUniformLocation(meshProgram, "uHasShadow")
            mLocShadowTex = GLES20.glGetUniformLocation(meshProgram, "uShadowTex")
            mLocClipBelowY = GLES20.glGetUniformLocation(meshProgram, "uClipBelowY")
            mLocCarPos = GLES20.glGetUniformLocation(meshProgram, "uCarPos")
            mLocCarFwd = GLES20.glGetUniformLocation(meshProgram, "uCarFwd")
            mLocTint = GLES20.glGetUniformLocation(meshProgram, "uTint")
        }
        if (depthProgram != 0) {
            dLocLightMvp = GLES20.glGetUniformLocation(depthProgram, "uLightMVP")
            dLocPos = GLES20.glGetAttribLocation(depthProgram, "aPos")
        }
        if (groundProgram != 0) {
            gLocMvp = GLES20.glGetUniformLocation(groundProgram, "uMVP")
            gLocReflVp = GLES20.glGetUniformLocation(groundProgram, "uReflVP")
            gLocLightVp = GLES20.glGetUniformLocation(groundProgram, "uLightVP")
            gLocPos = GLES20.glGetAttribLocation(groundProgram, "aPos")
            gLocCamPos = GLES20.glGetUniformLocation(groundProgram, "uCamPos")
            gLocTime = GLES20.glGetUniformLocation(groundProgram, "uTime")
            gLocRain = GLES20.glGetUniformLocation(groundProgram, "uRain")
            gLocQuality = GLES20.glGetUniformLocation(groundProgram, "uQuality")
            gLocFogColor = GLES20.glGetUniformLocation(groundProgram, "uFogColor")
            gLocHorizon = GLES20.glGetUniformLocation(groundProgram, "uHorizon")
            gLocLightDir = GLES20.glGetUniformLocation(groundProgram, "uLightDir")
            gLocLightColor = GLES20.glGetUniformLocation(groundProgram, "uLightColor")
            gLocCarPos = GLES20.glGetUniformLocation(groundProgram, "uCarPos")
            gLocCarFwd = GLES20.glGetUniformLocation(groundProgram, "uCarFwd")
            gLocCarRight = GLES20.glGetUniformLocation(groundProgram, "uCarRight")
            gLocBrakeBoost = GLES20.glGetUniformLocation(groundProgram, "uBrakeBoost")
            gLocHasRefl = GLES20.glGetUniformLocation(groundProgram, "uHasRefl")
            gLocReflTex = GLES20.glGetUniformLocation(groundProgram, "uReflTex")
            gLocHasShadow = GLES20.glGetUniformLocation(groundProgram, "uHasShadow")
            gLocShadowTex = GLES20.glGetUniformLocation(groundProgram, "uShadowTex")
        }
        if (skyProgram != 0) {
            sLocCamFwd = GLES20.glGetUniformLocation(skyProgram, "uCamFwd")
            sLocCamRight = GLES20.glGetUniformLocation(skyProgram, "uCamRight")
            sLocCamUp = GLES20.glGetUniformLocation(skyProgram, "uCamUp")
            sLocTanHalfFov = GLES20.glGetUniformLocation(skyProgram, "uTanHalfFov")
            sLocAspect = GLES20.glGetUniformLocation(skyProgram, "uAspect")
            sLocTime = GLES20.glGetUniformLocation(skyProgram, "uTime")
            sLocRain = GLES20.glGetUniformLocation(skyProgram, "uRain")
            sLocLightning = GLES20.glGetUniformLocation(skyProgram, "uLightning")
            sLocQuality = GLES20.glGetUniformLocation(skyProgram, "uQuality")
            sLocLightDir = GLES20.glGetUniformLocation(skyProgram, "uLightDir")
            sLocZenith = GLES20.glGetUniformLocation(skyProgram, "uZenith")
            sLocHorizon = GLES20.glGetUniformLocation(skyProgram, "uHorizon")
            sLocCloudBounce = GLES20.glGetUniformLocation(skyProgram, "uCloudBounce")
            sLocPos = GLES20.glGetAttribLocation(skyProgram, "aPos")
        }
        if (shadowProgram != 0) {
            shLocMvp = GLES20.glGetUniformLocation(shadowProgram, "uMVP")
            shLocAlpha = GLES20.glGetUniformLocation(shadowProgram, "uAlpha")
            shLocPos = GLES20.glGetAttribLocation(shadowProgram, "aPos")
            shLocUv = GLES20.glGetAttribLocation(shadowProgram, "aUv")
        }
        if (lineProgram != 0) {
            lLocMvp = GLES20.glGetUniformLocation(lineProgram, "uMVP")
            lLocPos = GLES20.glGetAttribLocation(lineProgram, "aPos")
            lLocCol = GLES20.glGetAttribLocation(lineProgram, "aCol")
        }
        if (brightBlurProgram != 0) {
            brLocTex = GLES20.glGetUniformLocation(brightBlurProgram, "uTex")
            brLocTexel = GLES20.glGetUniformLocation(brightBlurProgram, "uTexel")
            brLocPos = GLES20.glGetAttribLocation(brightBlurProgram, "aPos")
            brLocUv = GLES20.glGetAttribLocation(brightBlurProgram, "aUv")
        }
        if (blurProgram != 0) {
            blLocTex = GLES20.glGetUniformLocation(blurProgram, "uTex")
            blLocTexel = GLES20.glGetUniformLocation(blurProgram, "uTexel")
            blLocPos = GLES20.glGetAttribLocation(blurProgram, "aPos")
            blLocUv = GLES20.glGetAttribLocation(blurProgram, "aUv")
        }
        if (postProgram != 0) {
            pLocScene = GLES20.glGetUniformLocation(postProgram, "uScene")
            pLocBloom = GLES20.glGetUniformLocation(postProgram, "uBloom")
            pLocSpeedBlur = GLES20.glGetUniformLocation(postProgram, "uSpeedBlur")
            pLocNitro = GLES20.glGetUniformLocation(postProgram, "uNitro")
            pLocBloomStrength = GLES20.glGetUniformLocation(postProgram, "uBloomStrength")
            pLocRain = GLES20.glGetUniformLocation(postProgram, "uRain")
            pLocPos = GLES20.glGetAttribLocation(postProgram, "aPos")
            pLocUv = GLES20.glGetAttribLocation(postProgram, "aUv")
        }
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
        nosFlameGpu = uploadMesh(assets.nosFlameMesh)
        checkpointGateGpu = uploadMesh(assets.checkpointGateMesh)
        trafficGpu = uploadMesh(assets.trafficMesh)
        pedGpu = uploadMesh(assets.pedMesh)
        groundBuf = assets.groundBuf
        sceneAssetsUploaded = true
    }

    private fun requestCarBodyRebuild(desiredCar: CarSpec) {
        if (pendingCarBuild == desiredCar) return
        pendingCarBuild = desiredCar
        Thread({
            val body = CityAndCarMeshes.buildPlayerCarBody(desiredCar)
            val wheel = CityAndCarMeshes.buildWheelMesh(car = desiredCar)
            val steering = CityAndCarMeshes.buildSteeringWheelWithHands(desiredCar)
            rebuiltCarReady = RebuiltCarSet(desiredCar, body, wheel, steering)
        }, "NeonCarRebuild").apply {
            isDaemon = true
            start()
        }
    }

    private fun releaseReflFbo() {
        val fbos = intArrayOf(reflFbo)
        val texs = intArrayOf(reflTex)
        val rbs = intArrayOf(reflDepthRb)
        if (reflFbo != 0) GLES20.glDeleteFramebuffers(1, fbos, 0)
        if (reflTex != 0) GLES20.glDeleteTextures(1, texs, 0)
        if (reflDepthRb != 0) GLES20.glDeleteRenderbuffers(1, rbs, 0)
        reflFbo = 0; reflTex = 0; reflDepthRb = 0
        reflFboReady = false
        allocatedReflDivisor = 0
    }

    private fun releaseShadowFbo() {
        val fbos = intArrayOf(shadowFbo)
        val texs = intArrayOf(shadowTex)
        val rbs = intArrayOf(shadowDepthRb)
        if (shadowFbo != 0) GLES20.glDeleteFramebuffers(1, fbos, 0)
        if (shadowTex != 0) GLES20.glDeleteTextures(1, texs, 0)
        if (shadowDepthRb != 0) GLES20.glDeleteRenderbuffers(1, rbs, 0)
        shadowFbo = 0; shadowTex = 0; shadowDepthRb = 0
        shadowFboReady = false
    }

    private fun releasePostFbos() {
        val fbos = intArrayOf(sceneFbo, bloomFboA, bloomFboB)
        val texs = intArrayOf(sceneTex, bloomTexA, bloomTexB)
        val rbs = intArrayOf(sceneDepthRb)
        if (sceneFbo != 0 || bloomFboA != 0 || bloomFboB != 0) {
            GLES20.glDeleteFramebuffers(fbos.size, fbos, 0)
        }
        if (sceneTex != 0 || bloomTexA != 0 || bloomTexB != 0) {
            GLES20.glDeleteTextures(texs.size, texs, 0)
        }
        if (sceneDepthRb != 0) {
            GLES20.glDeleteRenderbuffers(rbs.size, rbs, 0)
        }
        sceneFbo = 0; sceneTex = 0; sceneDepthRb = 0
        bloomFboA = 0; bloomTexA = 0; bloomFboB = 0; bloomTexB = 0
        fboReady = false
        releaseReflFbo()
        releaseShadowFbo()
    }

    private fun createColorTex(w: Int, h: Int, filter: Int = GLES20.GL_LINEAR): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val id = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        // NPOT-safe parameters mandated by OpenGL ES 2.0
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, filter)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, filter)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return id
    }

    private fun createSolidTex(r: Int, g: Int, b: Int, a: Int): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val id = ids[0]
        val buf = ByteBuffer.allocateDirect(4).apply {
            put(r.toByte()); put(g.toByte()); put(b.toByte()); put(a.toByte())
            position(0)
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 1, 1, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        return id
    }

    private fun createReflFbo(w: Int, h: Int, divisor: Int) {
        releaseReflFbo()
        reflW = maxOf(64, w / divisor)
        reflH = maxOf(64, h / divisor)
        val fboId = IntArray(1)
        val rbId = IntArray(1)
        GLES20.glGenFramebuffers(1, fboId, 0)
        reflFbo = fboId[0]
        reflTex = createColorTex(reflW, reflH, GLES20.GL_LINEAR)
        GLES20.glGenRenderbuffers(1, rbId, 0)
        reflDepthRb = rbId[0]
        GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, reflDepthRb)
        GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER, GLES20.GL_DEPTH_COMPONENT16, reflW, reflH)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, reflFbo)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, reflTex, 0)
        GLES20.glFramebufferRenderbuffer(GLES20.GL_FRAMEBUFFER, GLES20.GL_DEPTH_ATTACHMENT, GLES20.GL_RENDERBUFFER, reflDepthRb)
        reflFboReady = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
        if (!reflFboReady) {
            Log.w(TAG, "Planar reflection FBO incomplete; falling back to analytical reflections")
        }
        allocatedReflDivisor = divisor
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    private fun createShadowFbo() {
        releaseShadowFbo()
        val fboId = IntArray(1)
        val rbId = IntArray(1)
        GLES20.glGenFramebuffers(1, fboId, 0)
        shadowFbo = fboId[0]
        // GL_NEAREST prevents invalid linear filtering of RGBA-packed depth bytes
        shadowTex = createColorTex(SHADOW_MAP_SIZE, SHADOW_MAP_SIZE, GLES20.GL_NEAREST)
        GLES20.glGenRenderbuffers(1, rbId, 0)
        shadowDepthRb = rbId[0]
        GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, shadowDepthRb)
        GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER, GLES20.GL_DEPTH_COMPONENT16, SHADOW_MAP_SIZE, SHADOW_MAP_SIZE)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, shadowFbo)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, shadowTex, 0)
        GLES20.glFramebufferRenderbuffer(GLES20.GL_FRAMEBUFFER, GLES20.GL_DEPTH_ATTACHMENT, GLES20.GL_RENDERBUFFER, shadowDepthRb)
        shadowFboReady = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
        if (!shadowFboReady) {
            Log.w(TAG, "Shadow map FBO incomplete; falling back to directional contact decals")
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    private fun createPostFbos(w: Int, h: Int, quality: GraphicsQuality) {
        releasePostFbos()
        bloomW = maxOf(64, w / 2)
        bloomH = maxOf(64, h / 2)

        val fboIds = IntArray(3)
        GLES20.glGenFramebuffers(3, fboIds, 0)
        sceneFbo = fboIds[0]
        bloomFboA = fboIds[1]
        bloomFboB = fboIds[2]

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
        if (!fboReady) {
            Log.w(TAG, "Post-process FBO incomplete; rendering directly to default framebuffer")
        }

        if (quality.usePlanarRefl) {
            createReflFbo(w, h, quality.reflDivisor)
        }
        if (quality.useShadowMap && depthProgram != 0) {
            createShadowFbo()
        }
    }

    private fun ensureQualityFbos(quality: GraphicsQuality) {
        if (quality.usePlanarRefl) {
            if (!reflFboReady || allocatedReflDivisor != quality.reflDivisor) {
                createReflFbo(surfaceWidth, surfaceHeight, quality.reflDivisor)
            }
        } else if (reflFbo != 0) {
            releaseReflFbo()
        }

        if (quality.useShadowMap && depthProgram != 0) {
            if (!shadowFboReady && shadowFbo == 0) {
                createShadowFbo()
            }
        } else if (shadowFbo != 0) {
            releaseShadowFbo()
        }
    }

    private fun updateAtmosphere(dt: Float) {
        val fixed = weatherMode.fixedRain
        val targetRain = fixed ?: (0.58f + 0.36f * sin(elapsedTime * 0.14f) + 0.08f * sin(elapsedTime * 0.37f)).coerceIn(0.20f, 1.0f)
        rainIntensity += (targetRain - rainIntensity) * min(1f, 1.8f * dt)

        lightningFlash = (lightningFlash - dt * 2.8f).coerceAtLeast(0f)
        nextLightningTimer -= dt
        if (nextLightningTimer <= 0f) {
            if (rainIntensity > 0.72f) {
                lightningFlash = 0.65f + rng.nextFloat() * 0.35f
            }
            nextLightningTimer = if (weatherMode == WeatherMode.STORM) 4.5f + rng.nextFloat() * 6f else 8f + rng.nextFloat() * 14f
        }

        // Smooth Day/Night/Auto atmosphere tuned per WorldLocation
        val loc = worldLocation
        val wNight: Float
        val wDusk: Float
        val wDawn: Float
        val wDay: Float
        when (timeOfDay) {
            TimeOfDay.DAY -> { wNight = 0f; wDusk = 0f; wDawn = 0f; wDay = 1f }
            TimeOfDay.NIGHT -> { wNight = 0.85f; wDusk = 0.15f; wDawn = 0f; wDay = 0f }
            TimeOfDay.AUTO -> {
                val skyCycle = ((elapsedTime / 120f) + 0.15f) % 1.0f
                when {
                    skyCycle < 0.25f -> {
                        val s = (skyCycle / 0.25f).let { it * it * (3f - 2f * it) }
                        wNight = 1f - s; wDusk = s; wDawn = 0f; wDay = 0f
                    }
                    skyCycle < 0.50f -> {
                        val s = ((skyCycle - 0.25f) / 0.25f).let { it * it * (3f - 2f * it) }
                        wNight = 0f; wDusk = 1f - s; wDawn = s; wDay = 0f
                    }
                    skyCycle < 0.75f -> {
                        val s = ((skyCycle - 0.50f) / 0.25f).let { it * it * (3f - 2f * it) }
                        wNight = 0f; wDusk = 0f; wDawn = 1f - s; wDay = s
                    }
                    else -> {
                        val s = ((skyCycle - 0.75f) / 0.25f).let { it * it * (3f - 2f * it) }
                        wNight = s; wDusk = 0f; wDawn = 0f; wDay = 1f - s
                    }
                }
            }
        }

        val flash = lightningFlash * (0.28f * (1f - wDay * 0.6f))
        zenithRgb[0] = 0.014f * wNight + 0.055f * wDusk + 0.036f * wDawn + loc.daySkyR * 0.56f * wDay + flash * 0.6f
        zenithRgb[1] = 0.024f * wNight + 0.032f * wDusk + 0.062f * wDawn + loc.daySkyG * 0.64f * wDay + flash * 0.78f
        zenithRgb[2] = 0.072f * wNight + 0.145f * wDusk + 0.145f * wDawn + loc.daySkyB * 0.88f * wDay + flash

        horizonRgb[0] = loc.nightFogR * wNight + 0.215f * wDusk + 0.135f * wDawn + (loc.daySkyR * 0.92f + 0.12f) * wDay + flash * 0.65f
        horizonRgb[1] = loc.nightFogG * wNight + 0.072f * wDusk + 0.142f * wDawn + (loc.daySkyG * 0.92f + 0.10f) * wDay + flash * 0.85f
        horizonRgb[2] = loc.nightFogB * wNight + 0.220f * wDusk + 0.215f * wDawn + loc.daySkyB * 0.96f * wDay + flash

        cloudBounceRgb[0] = 0.06f * wNight + 0.38f * wDusk + 0.18f * wDawn + 0.78f * wDay + flash
        cloudBounceRgb[1] = 0.18f * wNight + 0.12f * wDusk + 0.22f * wDawn + 0.84f * wDay + flash
        cloudBounceRgb[2] = 0.32f * wNight + 0.36f * wDusk + 0.28f * wDawn + 0.94f * wDay + flash

        val stormDark = 1f - rainIntensity * (0.20f + wDay * 0.12f)
        fogRgb[0] = horizonRgb[0] * stormDark
        fogRgb[1] = horizonRgb[1] * stormDark
        fogRgb[2] = horizonRgb[2] * stormDark

        // Dynamic sun/moon key light vector
        var lx = 0.32f * wNight + 0.68f * wDusk - 0.62f * wDawn + 0.48f * wDay
        var ly = 0.84f * wNight + 0.44f * wDusk + 0.50f * wDawn + 0.78f * wDay
        var lz = 0.42f * wNight + 0.52f * wDusk - 0.48f * wDawn + 0.36f * wDay
        val ll = sqrt(lx * lx + ly * ly + lz * lz).coerceAtLeast(1e-4f)
        lx /= ll; ly /= ll; lz /= ll
        lightDir[0] = lx; lightDir[1] = ly; lightDir[2] = lz

        val rainDim = 1f - rainIntensity * 0.24f
        lightColor[0] = (0.56f * wNight + 1.00f * wDusk + 0.96f * wDawn + 1.12f * wDay) * rainDim + flash * 0.8f
        lightColor[1] = (0.74f * wNight + 0.68f * wDusk + 0.84f * wDawn + 1.06f * wDay) * rainDim + flash * 0.9f
        lightColor[2] = (1.00f * wNight + 0.88f * wDusk + 0.86f * wDawn + 0.96f * wDay) * rainDim + flash * 1.1f
    }

    private fun currentRainLabel(): String = when {
        rainIntensity < 0.38f -> "LIGHT"
        rainIntensity < 0.64f -> "STEADY"
        rainIntensity < 0.84f -> "HEAVY"
        else -> "STORM"
    }

    private fun currentSkyPhaseLabel(): String = when (timeOfDay) {
        TimeOfDay.DAY -> "DAY"
        TimeOfDay.NIGHT -> "NIGHT"
        TimeOfDay.AUTO -> {
            val c = ((elapsedTime / 120f) + 0.15f) % 1.0f
            when {
                c < 0.16f || c >= 0.88f -> "NIGHT"
                c < 0.42f -> "DUSK"
                c < 0.62f -> "DAWN"
                else -> "DAY"
            }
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

        if (initStage < 3) {
            updateAtmosphere(rawDt)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
            GLES20.glClearColor(0.024f, 0.042f, 0.095f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            advanceStagedInit()
            return
        }

        val quality = graphicsQuality
        ensureQualityFbos(quality)

        tryUploadPrebuiltAssets()
        if (!sceneAssetsUploaded) {
            updateAtmosphere(rawDt)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
            if (quality.useSkyDome && skyProgram != 0) {
                val aspect = surfaceWidth.toFloat() / surfaceHeight
                Matrix.setLookAtM(viewM, 0, camX, camY, camZ, lookX, lookY, lookZ, 0f, 1f, 0f)
                computeBasis(camX, camY, camZ, lookX, lookY, lookZ, camFwd, camRight, camUp)
                drawSkyDome(aspect, camFwd, camRight, camUp, quality.level)
            } else {
                GLES20.glClearColor(0.024f, 0.042f, 0.095f, 1f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            }
            return
        }

        val desiredCar = selectedCar
        val readyCar = rebuiltCarReady
        if (readyCar != null) {
            rebuiltCarReady = null
            if (readyCar.spec == desiredCar) {
                deleteGpuMesh(carBodyGpu)
                deleteGpuMesh(wheelGpu)
                deleteGpuMesh(steeringWheelGpu)
                carBodyGpu = uploadMesh(readyCar.body)
                wheelGpu = uploadMesh(readyCar.wheel)
                steeringWheelGpu = uploadMesh(readyCar.steering)
                builtCar = readyCar.spec
                pendingCarBuild = null
            }
        }
        if (desiredCar != builtCar) {
            requestCarBodyRebuild(desiredCar)
        }
        physics.activeCar = desiredCar

        updateAtmosphere(rawDt)

        val replayFrame: ReplayFrame?
        if (replaySystem.isPlaying) {
            replayFrame = replaySystem.stepPlayback(rawDt)
            audio.updateTelemetry(
                rpm = (replayFrame?.speedMs?.div(68f) ?: 0.2f).coerceIn(0.15f, 1.0f),
                throttleIn = if (replayFrame?.nitroActive == true) 1f else 0.45f,
                driftSlip = if (replayFrame?.isBraking == true) 0.3f else 0f,
                nitro = replayFrame?.nitroActive ?: false,
                rainIntensity = rainIntensity,
                speedMs = replayFrame?.speedMs ?: 0f,
                trafficProx = 0f,
                trafficDopplerShift = 0f,
                enginePitchMultiplier = desiredCar.enginePitchMult,
                isInMenu = false,
            )
        } else {
            replayFrame = null
            val simInput = if (inMenu || tourMode) CarInput() else input
            if (!inMenu && !tourMode && raceManager.raceActive && !raceManager.raceFinished) {
                raceManager.update(rawDt, physics, onRaceFinished)
            }
            val aiList = if (raceManager.raceActive) raceManager.aiRacers else emptyList()
            physics.update(rawDt, simInput, launchLocked = raceManager.isLaunchLocked(), aiRacers = aiList)
            if (!inMenu && !tourMode) {
                replaySystem.record(rawDt, physics, raceManager, physics.lastImpactStrength)
            }
            audio.updateTelemetry(
                rpm = physics.rpmNorm,
                throttleIn = simInput.throttle,
                driftSlip = physics.lateralSlip,
                nitro = physics.nitroActive,
                rainIntensity = rainIntensity,
                speedMs = physics.speedMs,
                trafficProx = physics.trafficWhoosh,
                trafficDopplerShift = physics.trafficDopplerShift,
                enginePitchMultiplier = desiredCar.enginePitchMult * (0.55f + 0.45f * physics.slowMoScale),
                isInMenu = inMenu || tourMode,
            )
        }

        // Active pose (live physics OR replay playback frame)
        val pX = replayFrame?.posX ?: physics.posX
        val pY = replayFrame?.posY ?: physics.posY
        val pZ = replayFrame?.posZ ?: physics.posZ
        val pHeading = replayFrame?.heading ?: physics.heading
        val pPitch = replayFrame?.pitchVisual ?: physics.pitchVisual
        val pRoll = replayFrame?.rollVisual ?: physics.rollVisual
        val pSteer = replayFrame?.steerVisual ?: physics.steerVisual
        val pSpin = replayFrame?.wheelSpin ?: physics.wheelSpin
        val pBraking = replayFrame?.isBraking ?: physics.isBraking
        val pNitro = replayFrame?.nitroActive ?: physics.nitroActive
        val pSpeed = replayFrame?.speedMs ?: physics.speedMs

        updateCamera(rawDt, replayFrame, pX, pY, pZ, pHeading, pRoll, desiredCar)
        updateParticles(rawDt, quality, pX, pY, pZ, pHeading, pNitro)

        val speedNorm = (pSpeed / 75f).coerceIn(0f, 1f)
        val targetFov = when {
            replayFrame != null -> if (replaySystem.activeCamera == ReplayCamera.WIDE) 44f else 54f + speedNorm * 10f
            tourMode -> 50f
            inMenu -> 52f
            cameraView == CameraView.CHASE -> 56f + speedNorm * 14f + (if (pNitro) 8f else 0f)
            cameraView == CameraView.HOOD -> 66f + speedNorm * 12f + (if (pNitro) 5f else 0f)
            cameraView == CameraView.COCKPIT -> 74f + speedNorm * 6f
            else -> 48f
        }
        camFov += (targetFov - camFov) * min(1f, 6f * rawDt)
        val aspect = surfaceWidth.toFloat() / surfaceHeight
        val nearPlane = if (replayFrame == null && cameraView == CameraView.COCKPIT && !inMenu && !tourMode) 0.08f else 0.18f
        Matrix.perspectiveM(projM, 0, camFov, aspect, nearPlane, 520f)

        val sx = if (physics.shakeAmount > 0.005f) (rng.nextFloat() - 0.5f) * physics.shakeAmount * 0.4f else 0f
        val sy = if (physics.shakeAmount > 0.005f) (rng.nextFloat() - 0.5f) * physics.shakeAmount * 0.3f else 0f
        val eyeX = camX + sx
        val eyeY = camY + sy
        val eyeZ = camZ
        Matrix.setLookAtM(viewM, 0, eyeX, eyeY, eyeZ, lookX, lookY, lookZ, 0f, 1f, 0f)
        Matrix.multiplyMM(vpM, 0, projM, 0, viewM, 0)
        computeBasis(eyeX, eyeY, eyeZ, lookX, lookY, lookZ, camFwd, camRight, camUp)

        val carFwdX = sin(pHeading)
        val carFwdZ = cos(pHeading)
        val carRightX = -cos(pHeading)
        val carRightZ = sin(pHeading)

        // ── Pass A: Directional Shadow Map Pass (ULTRA only, RGBA-packed linear depth) ──
        val useShadowMap = quality.useShadowMap && shadowFboReady && depthProgram != 0
        if (useShadowMap) {
            renderShadowMapPass()
        }

        // ── Pass B: Selective Mirrored-Camera Planar Reflection Pass (HIGH / ULTRA) ──
        val usePlanarRefl = quality.usePlanarRefl && reflFboReady && eyeY > 0.25f && meshProgram != 0
        if (usePlanarRefl) {
            renderPlanarReflectionPass(
                eyeX, eyeY, eyeZ, aspect, quality, carFwdX, carFwdZ,
                pX, pY, pZ, pHeading, pPitch, pRoll, pSteer, pSpin, pBraking, pNitro, replayFrame, desiredCar,
            )
        }

        // ── Pass C: Main Scene Pass ──
        val usePost = quality.usePostProcess && fboReady && postProgram != 0
        if (usePost) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, sceneFbo)
        } else {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        }
        GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)

        if (quality.level >= 1f) {
            GLES20.glClearColor(fogRgb[0], fogRgb[1], fogRgb[2], 1f)
        } else {
            GLES20.glClearColor(0.025f, 0.042f, 0.095f, 1f)
        }
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        // 0. Dynamic procedural sky dome + layered storm clouds behind everything
        if (quality.useSkyDome && skyProgram != 0) {
            drawSkyDome(aspect, camFwd, camRight, camUp, quality.level)
        }

        // 1. Wet roads, planar reflections, water caustics, puddles, curb AO, directional shadow & mist
        if (groundProgram != 0) {
            drawGround(eyeX, eyeY, eyeZ, quality, usePlanarRefl, useShadowMap, carFwdX, carFwdZ, carRightX, carRightZ)
        }

        // 1b. Contact AO decals
        if (quality.useShadows && shadowProgram != 0) {
            drawSoftShadows(quality, useShadowMap)
        }

        // 2. City, Traffic, AI Racers, Checkpoint Gate, Pedestrians, Player Car & NOS Flames
        if (meshProgram != 0) {
            bindMeshGlobals(
                eyeX, eyeY, eyeZ,
                quality = quality,
                shaderQualityLevel = quality.level,
                useShadowMap = useShadowMap,
                clipBelowY = -999f,
                carFwdX = carFwdX, carFwdZ = carFwdZ,
            )
            drawCityAndEntities(
                eyeX, eyeY, eyeZ, vpM,
                includePedestrians = true,
                includePlayerCar = true,
                cullDistTraffic = 280f,
                pX = pX, pY = pY, pZ = pZ,
                pHeading = pHeading, pPitch = pPitch, pRoll = pRoll,
                pSteer = pSteer, pSpin = pSpin, pBraking = pBraking, pNitro = pNitro,
                replayFrame = replayFrame, desiredCar = desiredCar,
            )
        }

        // 3. Rain streaks (quality-scaled) & drift/collision sparks
        if (lineProgram != 0) {
            drawLines(rainBuf, activeRainCount * 2, 1.5f + rainIntensity * (if (quality.level >= 1f) 1.1f else 0.5f))
            drawLines(sparkBuf, sparkCount * 2, 2.6f)
        }

        // 4. Post-processing: half-res bloom + optional high-speed motion blur + ACES filmic grading
        if (usePost) {
            runPostProcess(quality)
        }

        // Push throttled HUD snapshot (~25 Hz)
        hudAccum += rawDt
        if (hudAccum >= 0.04f) {
            hudAccum = 0f
            val blips = ArrayList<TrafficBlip>(physics.traffic.size + 4)
            for (i in physics.traffic.indices) {
                val t = physics.traffic[i]
                val dx = t.x - pX; val dz = t.z - pZ
                if (dx * dx + dz * dz < 260f * 260f) blips.add(TrafficBlip(t.x, t.z, isRacer = false))
            }
            if (raceManager.raceActive) {
                for (ai in raceManager.aiRacers) {
                    blips.add(TrafficBlip(ai.x, ai.z, isRacer = true))
                }
            }
            val track = raceManager.activeTrack
            onHudUpdate(
                HudSnapshot(
                    speedKmh = (pSpeed * 3.6f).toInt(),
                    rpmNorm = physics.rpmNorm,
                    gear = physics.gear,
                    nitroNorm = physics.nitroNorm,
                    nitroActive = pNitro,
                    isDrifting = physics.isDrifting,
                    isBraking = pBraking,
                    driftAngleDeg = physics.driftAngleDeg,
                    liveDriftPoints = physics.liveDriftPoints,
                    driftMultiplier = physics.driftMultiplier,
                    totalDriftScore = physics.totalDriftScore,
                    bestDriftScore = physics.bestDriftScore,
                    lastBankedToast = physics.lastBankedToast,
                    damageNorm = physics.damageNorm,
                    slowMoActive = physics.slowMoTimer > 0.05f,
                    districtName = if (worldLocation == WorldLocation.DUBAI) CityLayout.districtOf(pX, pZ) else worldLocation.landmarkLabel,
                    cameraView = cameraView,
                    selectedCar = desiredCar,
                    gameMode = gameMode,
                    location = worldLocation,
                    timeOfDay = timeOfDay,
                    weatherMode = weatherMode,
                    tourActive = tourMode,
                    tourLandmark = tourLandmark,
                    replayActive = replaySystem.isPlaying,
                    replayCamera = replaySystem.activeCamera,
                    replayProgress = replaySystem.progress(),
                    replayAvailable = replaySystem.frameCount() >= 15,
                    raceActive = raceManager.raceActive,
                    raceCountdownSec = raceManager.countdownDisplay(),
                    racePosition = raceManager.playerPosition,
                    raceTotalRacers = 4,
                    raceLap = raceManager.playerLap,
                    raceTotalLaps = track?.laps ?: 1,
                    raceCheckpoint = raceManager.playerWaypointIdx + 1,
                    raceTotalCheckpoints = track?.waypoints?.size ?: 0,
                    raceTimerSec = raceManager.raceTimerSec,
                    raceFinished = raceManager.raceFinished,
                    raceResult = raceManager.lastResult,
                    playerX = pX,
                    playerZ = pZ,
                    playerHeadingRad = pHeading,
                    fps = measuredFps,
                    physicsHz = 120,
                    rainIntensity = rainIntensity,
                    rainLabel = currentRainLabel(),
                    skyPhaseLabel = currentSkyPhaseLabel(),
                    graphicsQuality = quality,
                    ultraGraphics = quality != GraphicsQuality.LOW,
                    trafficBlips = blips,
                )
            )
        }
    }

    private fun renderShadowMapPass() {
        // Texel-snapped orthographic shadow volume following player car to prevent shadow swimming
        // Minimum elevation 0.48 prevents tall towers from projecting giant flat shadows across streets
        val lx = lightDir[0]; val ly = lightDir[1].coerceAtLeast(0.48f); val lz = lightDir[2]
        val lLen = sqrt(lx * lx + ly * ly + lz * lz).coerceAtLeast(1e-4f)
        val dx = lx / lLen; val dy = ly / lLen; val dz = lz / lLen

        val centerX = physics.posX
        val centerZ = physics.posZ
        // Pull light camera back 105m with generous near/far so tall skyscrapers don't clip near plane
        Matrix.setLookAtM(lightViewM, 0, centerX + dx * 105f, dy * 105f, centerZ + dz * 105f, centerX, 0f, centerZ, 0f, 1f, 0f)
        val texelWorld = (SHADOW_HALF_EXTENT * 2f) / SHADOW_MAP_SIZE
        lightViewM[12] = floor(lightViewM[12] / texelWorld) * texelWorld
        lightViewM[13] = floor(lightViewM[13] / texelWorld) * texelWorld

        Matrix.orthoM(lightProjM, 0, -SHADOW_HALF_EXTENT, SHADOW_HALF_EXTENT, -SHADOW_HALF_EXTENT, SHADOW_HALF_EXTENT, 10f, 220f)
        Matrix.multiplyMM(lightVpM, 0, lightProjM, 0, lightViewM, 0)

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, shadowFbo)
        GLES20.glViewport(0, 0, SHADOW_MAP_SIZE, SHADOW_MAP_SIZE)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glClearColor(1f, 1f, 1f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        GLES20.glUseProgram(depthProgram)
        Matrix.setIdentityM(modelM, 0)
        cityGpu?.let { drawMeshDepthOnly(it, modelM) }

        trafficGpu?.let { tm ->
            for (i in physics.traffic.indices) {
                val c = physics.traffic[i]
                val tdx = c.x - centerX; val tdz = c.z - centerZ
                if (tdx * tdx + tdz * tdz > 62f * 62f) continue
                Matrix.setIdentityM(modelM, 0)
                Matrix.translateM(modelM, 0, c.x, c.y, c.z)
                Matrix.rotateM(modelM, 0, Math.toDegrees(c.yaw.toDouble()).toFloat(), 0f, 1f, 0f)
                drawMeshDepthOnly(tm, modelM)
            }
        }

        // Player car + wheels cast crisp shadows onto road beneath & beside the car
        Matrix.setIdentityM(tmpM, 0)
        Matrix.translateM(tmpM, 0, physics.posX, physics.posY, physics.posZ)
        Matrix.rotateM(tmpM, 0, Math.toDegrees(physics.heading.toDouble()).toFloat(), 0f, 1f, 0f)
        Matrix.rotateM(tmpM, 0, Math.toDegrees(physics.pitchVisual.toDouble()).toFloat(), 1f, 0f, 0f)
        Matrix.rotateM(tmpM, 0, Math.toDegrees(physics.rollVisual.toDouble()).toFloat(), 0f, 0f, 1f)
        carBodyGpu?.let { drawMeshDepthOnly(it, tmpM) }
        wheelGpu?.let { wm ->
            val steerDeg = Math.toDegrees(physics.steerVisual.toDouble()).toFloat()
            val wheelConfigs = arrayOf(
                floatArrayOf(-0.88f, 0.35f, 1.36f, 1f),
                floatArrayOf(0.88f, 0.35f, 1.36f, 1f),
                floatArrayOf(-0.90f, 0.36f, -1.34f, 0f),
                floatArrayOf(0.90f, 0.36f, -1.34f, 0f),
            )
            for (wc in wheelConfigs) {
                System.arraycopy(tmpM, 0, modelM, 0, 16)
                Matrix.translateM(modelM, 0, wc[0], wc[1], wc[2])
                if (wc[3] > 0.5f) Matrix.rotateM(modelM, 0, steerDeg, 0f, 1f, 0f)
                drawMeshDepthOnly(wm, modelM)
            }
        }

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    }

    private fun renderPlanarReflectionPass(
        eyeX: Float, eyeY: Float, eyeZ: Float,
        aspect: Float, quality: GraphicsQuality,
        carFwdX: Float, carFwdZ: Float,
        pX: Float, pY: Float, pZ: Float,
        pHeading: Float, pPitch: Float, pRoll: Float,
        pSteer: Float, pSpin: Float, pBraking: Boolean, pNitro: Boolean,
        replayFrame: ReplayFrame?, desiredCar: CarSpec,
    ) {
        val rEyeY = -eyeY
        val rLookY = -lookY
        Matrix.setLookAtM(reflViewM, 0, eyeX, rEyeY, eyeZ, lookX, rLookY, lookZ, 0f, 1f, 0f)
        Matrix.multiplyMM(reflVpM, 0, projM, 0, reflViewM, 0)
        computeBasis(eyeX, rEyeY, eyeZ, lookX, rLookY, lookZ, reflFwd, reflRight, reflUp)

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, reflFbo)
        GLES20.glViewport(0, 0, reflW, reflH)
        GLES20.glClearColor(fogRgb[0], fogRgb[1], fogRgb[2], 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        if (quality.useSkyDome && skyProgram != 0) {
            drawSkyDome(aspect, reflFwd, reflRight, reflUp, 0f)
        }

        val reflectPlayer = replayFrame != null || inMenu || tourMode ||
            (cameraView != CameraView.HOOD && cameraView != CameraView.COCKPIT && eyeY > 1.25f)
        bindMeshGlobals(
            eyeX, rEyeY, eyeZ,
            quality = quality,
            shaderQualityLevel = 0f,
            useShadowMap = false,
            clipBelowY = -0.05f,
            carFwdX = carFwdX, carFwdZ = carFwdZ,
        )
        drawCityAndEntities(
            eyeX, rEyeY, eyeZ, reflVpM,
            includePedestrians = false,
            includePlayerCar = reflectPlayer,
            cullDistTraffic = 160f,
            pX = pX, pY = pY, pZ = pZ,
            pHeading = pHeading, pPitch = pPitch, pRoll = pRoll,
            pSteer = pSteer, pSpin = pSpin, pBraking = pBraking, pNitro = pNitro,
            replayFrame = replayFrame, desiredCar = desiredCar,
        )

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    }

    private fun bindMeshGlobals(
        eyeX: Float, eyeY: Float, eyeZ: Float,
        quality: GraphicsQuality,
        shaderQualityLevel: Float,
        useShadowMap: Boolean,
        clipBelowY: Float,
        carFwdX: Float, carFwdZ: Float,
    ) {
        GLES20.glUseProgram(meshProgram)
        if (quality.level >= 1f) {
            if (mLocFogColor >= 0) GLES20.glUniform3f(mLocFogColor, fogRgb[0], fogRgb[1], fogRgb[2])
            if (mLocSkyZen >= 0) GLES20.glUniform3f(mLocSkyZen, zenithRgb[0], zenithRgb[1], zenithRgb[2])
        } else {
            if (mLocFogColor >= 0) GLES20.glUniform3f(mLocFogColor, 0.032f, 0.056f, 0.125f)
            if (mLocSkyZen >= 0) GLES20.glUniform3f(mLocSkyZen, 0.025f, 0.042f, 0.095f)
        }
        if (mLocCamPos >= 0) GLES20.glUniform3f(mLocCamPos, eyeX, eyeY, eyeZ)
        if (mLocBrakeBoost >= 0) GLES20.glUniform1f(mLocBrakeBoost, 0f)
        if (mLocTint >= 0) GLES20.glUniform3f(mLocTint, 1f, 1f, 1f)
        if (mLocTime >= 0) GLES20.glUniform1f(mLocTime, elapsedTime)
        if (mLocRain >= 0) GLES20.glUniform1f(mLocRain, if (quality.level >= 1f) rainIntensity else 0.3f)
        if (mLocQuality >= 0) GLES20.glUniform1f(mLocQuality, shaderQualityLevel)
        if (mLocLightDir >= 0) GLES20.glUniform3f(mLocLightDir, lightDir[0], lightDir[1], lightDir[2])
        if (mLocLightColor >= 0) GLES20.glUniform3f(mLocLightColor, lightColor[0], lightColor[1], lightColor[2])
        if (mLocClipBelowY >= 0) GLES20.glUniform1f(mLocClipBelowY, clipBelowY)
        if (mLocCarPos >= 0) GLES20.glUniform3f(mLocCarPos, physics.posX, physics.posY, physics.posZ)
        if (mLocCarFwd >= 0) GLES20.glUniform2f(mLocCarFwd, carFwdX, carFwdZ)
        if (mLocLightVp >= 0) GLES20.glUniformMatrix4fv(mLocLightVp, 1, false, lightVpM, 0)
        if (mLocHasShadow >= 0) GLES20.glUniform1f(mLocHasShadow, if (useShadowMap) 1f else 0f)
        if (mLocShadowTex >= 0) GLES20.glUniform1i(mLocShadowTex, 1)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, if (useShadowMap) shadowTex else dummyWhiteTex)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    }

    private fun drawCityAndEntities(
        eyeX: Float, eyeY: Float, eyeZ: Float,
        activeVp: FloatArray,
        includePedestrians: Boolean,
        includePlayerCar: Boolean,
        cullDistTraffic: Float,
        pX: Float, pY: Float, pZ: Float,
        pHeading: Float, pPitch: Float, pRoll: Float,
        pSteer: Float, pSpin: Float, pBraking: Boolean, pNitro: Boolean,
        replayFrame: ReplayFrame?, desiredCar: CarSpec,
    ) {
        val cullSq = cullDistTraffic * cullDistTraffic
        Matrix.setIdentityM(modelM, 0)
        if (mLocTint >= 0) GLES20.glUniform3f(mLocTint, 1f, 1f, 1f)
        cityGpu?.let { drawMesh(it, modelM, activeVp) }

        trafficGpu?.let { tm ->
            for (i in physics.traffic.indices) {
                val c = physics.traffic[i]
                val dx = c.x - eyeX; val dz = c.z - eyeZ
                if (dx * dx + dz * dz > cullSq) continue
                Matrix.setIdentityM(modelM, 0)
                Matrix.translateM(modelM, 0, c.x, c.y, c.z)
                Matrix.rotateM(modelM, 0, Math.toDegrees(c.yaw.toDouble()).toFloat(), 0f, 1f, 0f)
                drawMesh(tm, modelM, activeVp)
            }

            // Render full opponent vehicles, not the generic traffic placeholder.
            // The same body/wheel meshes are used for the player so rivals read as cars
            // at racing distance and visibly separate from ambient traffic.
            fun drawOpponent(x: Float, y: Float, z: Float, yaw: Float, wheelSpin: Float, r: Float, g: Float, b: Float) {
                val opponentBody = carBodyGpu
                if (opponentBody == null) {
                    if (mLocTint >= 0) GLES20.glUniform3f(mLocTint, r * 1.6f, g * 1.6f, b * 1.6f)
                    Matrix.setIdentityM(modelM, 0)
                    Matrix.translateM(modelM, 0, x, y, z)
                    Matrix.rotateM(modelM, 0, Math.toDegrees(yaw.toDouble()).toFloat(), 0f, 1f, 0f)
                    Matrix.scaleM(modelM, 0, 1.06f, 0.94f, 1.06f)
                    drawMesh(tm, modelM, activeVp)
                    return
                }
                if (mLocTint >= 0) GLES20.glUniform3f(mLocTint, r * 1.6f, g * 1.6f, b * 1.6f)
                Matrix.setIdentityM(modelM, 0)
                Matrix.translateM(modelM, 0, x, y, z)
                Matrix.rotateM(modelM, 0, Math.toDegrees(yaw.toDouble()).toFloat(), 0f, 1f, 0f)
                Matrix.scaleM(modelM, 0, 1.04f, 0.96f, 1.04f)
                drawMesh(opponentBody, modelM, activeVp)

                wheelGpu?.let { wm ->
                    if (mLocTint >= 0) GLES20.glUniform3f(mLocTint, 0.22f, 0.24f, 0.28f)
                    val wheelConfigs = arrayOf(
                        floatArrayOf(-0.88f, 0.35f, 1.36f, 1f),
                        floatArrayOf(0.88f, 0.35f, 1.36f, 1f),
                        floatArrayOf(-0.90f, 0.36f, -1.34f, 0f),
                        floatArrayOf(0.90f, 0.36f, -1.34f, 0f),
                    )
                    val spinDeg = Math.toDegrees(wheelSpin.toDouble()).toFloat()
                    for (wc in wheelConfigs) {
                        System.arraycopy(modelM, 0, tmpM, 0, 16)
                        Matrix.translateM(tmpM, 0, wc[0], wc[1], wc[2])
                        if (wc[3] > 0.5f) Matrix.rotateM(tmpM, 0, 0f, 0f, 1f, 0f)
                        Matrix.rotateM(tmpM, 0, spinDeg, 1f, 0f, 0f)
                        drawMesh(wm, tmpM, activeVp)
                    }
                }
                if (mLocTint >= 0) GLES20.glUniform3f(mLocTint, 1f, 1f, 1f)
            }

            if (replayFrame != null) {
                for ((idx, pose) in replayFrame.aiPoses.withIndex()) {
                    val aiDef = raceManager.aiRacers.getOrNull(idx)
                    drawOpponent(
                        pose.x, pose.y, pose.z, pose.yaw, aiDef?.wheelSpin ?: 0f,
                        aiDef?.bodyR ?: 0.9f, aiDef?.bodyG ?: 0.22f, aiDef?.bodyB ?: 0.28f,
                    )
                }
            } else if (raceManager.raceActive) {
                for (ai in raceManager.aiRacers) {
                    drawOpponent(ai.x, ai.y, ai.z, ai.yaw, ai.wheelSpin, ai.bodyR, ai.bodyG, ai.bodyB)
                }
            }
            if (mLocTint >= 0) GLES20.glUniform3f(mLocTint, 1f, 1f, 1f)
        }

        // Render active glowing checkpoint / finish-line arch
        if (replayFrame == null && raceManager.raceActive && !raceManager.raceFinished) {
            val wp = raceManager.activeCheckpoint()
            val gate = checkpointGateGpu
            if (wp != null && gate != null) {
                val track = raceManager.activeTrack
                val nextIdx = if (track != null && wp != track.waypoints.last()) (raceManager.playerWaypointIdx + 1) % track.waypoints.size else raceManager.playerWaypointIdx
                val nextWp = track?.waypoints?.getOrNull(nextIdx)
                val gateYaw = if (nextWp != null && nextWp != wp) Math.toDegrees(kotlin.math.atan2((nextWp.x - wp.x).toDouble(), (nextWp.z - wp.z).toDouble())).toFloat() else 0f
                val isFinish = track != null && raceManager.playerLap >= track.laps && raceManager.playerWaypointIdx == track.waypoints.lastIndex
                if (mLocTint >= 0) {
                    if (isFinish) GLES20.glUniform3f(mLocTint, 1.0f, 0.85f, 0.25f) else GLES20.glUniform3f(mLocTint, 0.45f, 1.0f, 1.0f)
                }
                Matrix.setIdentityM(modelM, 0)
                Matrix.translateM(modelM, 0, wp.x, CityLayout.bridgeDeckY(wp.x, wp.z), wp.z)
                Matrix.rotateM(modelM, 0, gateYaw, 0f, 1f, 0f)
                drawMesh(gate, modelM, activeVp)
                if (mLocTint >= 0) GLES20.glUniform3f(mLocTint, 1f, 1f, 1f)
            }
        }

        if (includePedestrians) {
            pedGpu?.let { pm ->
                for (i in physics.pedestrians.indices) {
                    val p = physics.pedestrians[i]
                    val dx = p.x - eyeX; val dz = p.z - eyeZ
                    if (dx * dx + dz * dz > 200f * 200f) continue
                    Matrix.setIdentityM(modelM, 0)
                    Matrix.translateM(modelM, 0, p.x, 0f, p.z)
                    Matrix.rotateM(modelM, 0, Math.toDegrees(p.yaw.toDouble()).toFloat(), 0f, 1f, 0f)
                    drawMesh(pm, modelM, activeVp)
                }
            }
        }

        if (!includePlayerCar) return

        if (mLocBrakeBoost >= 0) GLES20.glUniform1f(mLocBrakeBoost, if (pBraking) 1.0f else 0.0f)
        Matrix.setIdentityM(tmpM, 0)
        Matrix.translateM(tmpM, 0, pX, pY + desiredCar.rideHeight, pZ)
        Matrix.rotateM(tmpM, 0, Math.toDegrees(pHeading.toDouble()).toFloat(), 0f, 1f, 0f)
        Matrix.rotateM(tmpM, 0, Math.toDegrees(pPitch.toDouble()).toFloat(), 1f, 0f, 0f)
        Matrix.rotateM(tmpM, 0, Math.toDegrees(pRoll.toDouble()).toFloat(), 0f, 0f, 1f)
        carBodyGpu?.let { drawMesh(it, tmpM, activeVp) }

        steeringWheelGpu?.let { sw ->
            val swX = desiredCar.cockpitDriverX
            val swY = when (desiredCar.category) {
                VehicleCategory.LUXURY_SUV -> 1.15f
                VehicleCategory.FORMULA -> 0.56f
                else -> 0.675f
            }
            val swZ = when (desiredCar.category) {
                VehicleCategory.LUXURY_SUV -> 0.34f
                VehicleCategory.FORMULA -> 0.14f
                else -> 0.305f
            }
            System.arraycopy(tmpM, 0, modelM, 0, 16)
            Matrix.translateM(modelM, 0, swX, swY, swZ)
            Matrix.rotateM(modelM, 0, -19f, 1f, 0f, 0f)
            Matrix.rotateM(modelM, 0, Math.toDegrees((-pSteer * 2.4f).toDouble()).toFloat(), 0f, 0f, 1f)
            drawMesh(sw, modelM, activeVp)
        }

        wheelGpu?.let { wm ->
            val wTrack = if (desiredCar.category == VehicleCategory.LUXURY_SUV) 1.00f else if (desiredCar.category == VehicleCategory.FORMULA) 0.96f else 0.88f
            val wY = if (desiredCar.category == VehicleCategory.LUXURY_SUV) 0.43f else 0.35f
            val wheelConfigs = arrayOf(
                floatArrayOf(-wTrack, wY, 1.36f, 1f),
                floatArrayOf(wTrack, wY, 1.36f, 1f),
                floatArrayOf(-(wTrack + 0.02f), wY + 0.01f, -1.34f, 0f),
                floatArrayOf(wTrack + 0.02f, wY + 0.01f, -1.34f, 0f),
            )
            val steerDeg = Math.toDegrees(pSteer.toDouble()).toFloat()
            val spinDeg = Math.toDegrees(pSpin.toDouble()).toFloat()
            for (wc in wheelConfigs) {
                System.arraycopy(tmpM, 0, modelM, 0, 16)
                Matrix.translateM(modelM, 0, wc[0], wc[1], wc[2])
                if (wc[3] > 0.5f) Matrix.rotateM(modelM, 0, steerDeg, 0f, 1f, 0f)
                Matrix.rotateM(modelM, 0, spinDeg, 1f, 0f, 0f)
                drawMesh(wm, modelM, activeVp)
            }
        }

        // Real Nitro / NOS pulsing exhaust flame cones (strictly driven by nitroActive!)
        if (pNitro) {
            nosFlameGpu?.let { fg ->
                val pulse = 0.82f + 0.34f * sin(elapsedTime * 52f)
                val exhaustXs = if (desiredCar.category == VehicleCategory.FORMULA) floatArrayOf(0f) else floatArrayOf(-0.46f, 0.46f)
                val exhaustY = if (desiredCar.category == VehicleCategory.LUXURY_SUV) 0.42f else 0.30f
                for (ex in exhaustXs) {
                    System.arraycopy(tmpM, 0, modelM, 0, 16)
                    Matrix.translateM(modelM, 0, ex, exhaustY, -2.26f)
                    Matrix.scaleM(modelM, 0, 0.92f + 0.16f * sin(elapsedTime * 68f + ex), 0.95f, pulse * 1.15f)
                    drawMesh(fg, modelM, activeVp)
                }
            }
        }
    }

    private fun computeBasis(
        ex: Float, ey: Float, ez: Float,
        lx: Float, ly: Float, lz: Float,
        outFwd: FloatArray, outRight: FloatArray, outUp: FloatArray,
    ) {
        var fx = lx - ex; var fy = ly - ey; var fz = lz - ez
        val fl = sqrt(fx * fx + fy * fy + fz * fz).coerceAtLeast(1e-5f)
        fx /= fl; fy /= fl; fz /= fl
        outFwd[0] = fx; outFwd[1] = fy; outFwd[2] = fz

        var rx = -fz; val ry = 0f; var rz = fx
        val rl = sqrt(rx * rx + rz * rz).coerceAtLeast(1e-5f)
        rx /= rl; rz /= rl
        outRight[0] = rx; outRight[1] = ry; outRight[2] = rz

        outUp[0] = ry * fz - rz * fy
        outUp[1] = rz * fx - rx * fz
        outUp[2] = rx * fy - ry * fx
    }

    private fun drawSkyDome(aspect: Float, fwd: FloatArray, right: FloatArray, up: FloatArray, qualityLevel: Float) {
        val qb = screenQuadBuf ?: return
        if (sLocPos < 0) return
        GLES20.glDepthMask(false)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glUseProgram(skyProgram)
        if (sLocCamFwd >= 0) GLES20.glUniform3f(sLocCamFwd, fwd[0], fwd[1], fwd[2])
        if (sLocCamRight >= 0) GLES20.glUniform3f(sLocCamRight, right[0], right[1], right[2])
        if (sLocCamUp >= 0) GLES20.glUniform3f(sLocCamUp, up[0], up[1], up[2])
        val tanHalf = tan(Math.toRadians(camFov * 0.5)).toFloat()
        if (sLocTanHalfFov >= 0) GLES20.glUniform1f(sLocTanHalfFov, tanHalf)
        if (sLocAspect >= 0) GLES20.glUniform1f(sLocAspect, aspect)
        if (sLocTime >= 0) GLES20.glUniform1f(sLocTime, elapsedTime)
        if (sLocRain >= 0) GLES20.glUniform1f(sLocRain, rainIntensity)
        if (sLocLightning >= 0) GLES20.glUniform1f(sLocLightning, lightningFlash)
        if (sLocQuality >= 0) GLES20.glUniform1f(sLocQuality, qualityLevel)
        if (sLocLightDir >= 0) GLES20.glUniform3f(sLocLightDir, lightDir[0], lightDir[1], lightDir[2])
        if (sLocZenith >= 0) GLES20.glUniform3f(sLocZenith, zenithRgb[0], zenithRgb[1], zenithRgb[2])
        if (sLocHorizon >= 0) GLES20.glUniform3f(sLocHorizon, horizonRgb[0], horizonRgb[1], horizonRgb[2])
        if (sLocCloudBounce >= 0) GLES20.glUniform3f(sLocCloudBounce, cloudBounceRgb[0], cloudBounceRgb[1], cloudBounceRgb[2])

        qb.position(0)
        GLES20.glEnableVertexAttribArray(sLocPos)
        GLES20.glVertexAttribPointer(sLocPos, 2, GLES20.GL_FLOAT, false, 16, qb)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)
        GLES20.glDisableVertexAttribArray(sLocPos)

        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(true)
    }

    private fun drawSoftShadows(quality: GraphicsQuality, hasShadowMap: Boolean) {
        val sb = shadowQuadBuf ?: return
        if (shLocPos < 0 || shLocUv < 0) return
        GLES20.glDepthMask(false)
        GLES20.glUseProgram(shadowProgram)
        sb.position(0); GLES20.glEnableVertexAttribArray(shLocPos); GLES20.glVertexAttribPointer(shLocPos, 2, GLES20.GL_FLOAT, false, 16, sb)
        sb.position(2); GLES20.glEnableVertexAttribArray(shLocUv); GLES20.glVertexAttribPointer(shLocUv, 2, GLES20.GL_FLOAT, false, 16, sb)

        // HIGH shifts contact shadows opposite sun/moon light direction; ULTRA keeps subtle grounding AO
        val dirScale = if (quality.level >= 2f && !hasShadowMap) 1.05f else 0.25f
        val offX = -lightDir[0] / lightDir[1].coerceAtLeast(0.45f) * dirScale
        val offZ = -lightDir[2] / lightDir[1].coerceAtLeast(0.45f) * dirScale
        val playerAlpha = if (hasShadowMap) 0.42f else if (quality.level >= 2f) 0.62f else 0.52f
        val trafficAlpha = if (hasShadowMap) 0.34f else if (quality.level >= 2f) 0.50f else 0.42f

        Matrix.setIdentityM(modelM, 0)
        Matrix.translateM(modelM, 0, physics.posX + offX, physics.posY + 0.04f, physics.posZ + offZ)
        Matrix.rotateM(modelM, 0, Math.toDegrees(physics.heading.toDouble()).toFloat(), 0f, 1f, 0f)
        Matrix.scaleM(modelM, 0, 1.55f, 1f, 2.75f)
        Matrix.multiplyMM(mvpM, 0, vpM, 0, modelM, 0)
        if (shLocMvp >= 0) GLES20.glUniformMatrix4fv(shLocMvp, 1, false, mvpM, 0)
        if (shLocAlpha >= 0) GLES20.glUniform1f(shLocAlpha, playerAlpha)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)

        if (shLocAlpha >= 0) GLES20.glUniform1f(shLocAlpha, trafficAlpha)
        for (i in physics.traffic.indices) {
            val c = physics.traffic[i]
            val dx = c.x - camX; val dz = c.z - camZ
            if (dx * dx + dz * dz > 130f * 130f) continue
            Matrix.setIdentityM(modelM, 0)
            Matrix.translateM(modelM, 0, c.x + offX * 0.85f, c.y + 0.04f, c.z + offZ * 0.85f)
            Matrix.rotateM(modelM, 0, Math.toDegrees(c.yaw.toDouble()).toFloat(), 0f, 1f, 0f)
            Matrix.scaleM(modelM, 0, 1.45f, 1f, 2.65f)
            Matrix.multiplyMM(mvpM, 0, vpM, 0, modelM, 0)
            if (shLocMvp >= 0) GLES20.glUniformMatrix4fv(shLocMvp, 1, false, mvpM, 0)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)
        }

        GLES20.glDisableVertexAttribArray(shLocPos)
        GLES20.glDisableVertexAttribArray(shLocUv)
        GLES20.glDepthMask(true)
    }

    private fun runPostProcess(quality: GraphicsQuality) {
        val qb = screenQuadBuf ?: return
        if (brightBlurProgram == 0 || blurProgram == 0 || postProgram == 0) return
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_BLEND)

        // Pass 1: Bright-pass extract + horizontal blur into half-res bloomFboA
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bloomFboA)
        GLES20.glViewport(0, 0, bloomW, bloomH)
        GLES20.glUseProgram(brightBlurProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sceneTex)
        if (brLocTex >= 0) GLES20.glUniform1i(brLocTex, 0)
        if (brLocTexel >= 0) GLES20.glUniform2f(brLocTexel, 1.6f / bloomW, 0f)
        drawScreenQuad(brLocPos, brLocUv, qb)

        // Pass 2: Vertical Gaussian blur into half-res bloomFboB
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bloomFboB)
        GLES20.glViewport(0, 0, bloomW, bloomH)
        GLES20.glUseProgram(blurProgram)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bloomTexA)
        if (blLocTex >= 0) GLES20.glUniform1i(blLocTex, 0)
        if (blLocTexel >= 0) GLES20.glUniform2f(blLocTexel, 0f, 1.8f / bloomH)
        drawScreenQuad(blLocPos, blLocUv, qb)

        // Pass 3: Final composite — selective neon bloom + optional radial high-speed motion blur + balanced filmic tone map
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
        GLES20.glUseProgram(postProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sceneTex)
        if (pLocScene >= 0) GLES20.glUniform1i(pLocScene, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bloomTexB)
        if (pLocBloom >= 0) GLES20.glUniform1i(pLocBloom, 1)

        val speedBlur = if (quality.useMotionBlur) {
            ((physics.speedMs * 3.6f - 85f) / 180f).coerceIn(0f, 0.72f) *
                (if (cameraView == CameraView.CINEMA) 0.35f else 1.0f) +
                (if (physics.nitroActive) 0.25f else 0f)
        } else 0f
        if (pLocSpeedBlur >= 0) GLES20.glUniform1f(pLocSpeedBlur, speedBlur.coerceIn(0f, 0.9f))
        if (pLocNitro >= 0) GLES20.glUniform1f(pLocNitro, if (physics.nitroActive && quality.useMotionBlur) 1f else 0f)
        if (pLocBloomStrength >= 0) GLES20.glUniform1f(pLocBloomStrength, 0.26f + rainIntensity * 0.10f)
        if (pLocRain >= 0) GLES20.glUniform1f(pLocRain, rainIntensity)
        drawScreenQuad(pLocPos, pLocUv, qb)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    private fun drawScreenQuad(aPos: Int, aUv: Int, qb: FloatBuffer) {
        if (aPos < 0 || aUv < 0) return
        qb.position(0); GLES20.glEnableVertexAttribArray(aPos); GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, qb)
        qb.position(2); GLES20.glEnableVertexAttribArray(aUv); GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 16, qb)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aUv)
    }

    private fun updateCamera(
        dt: Float,
        replayFrame: ReplayFrame?,
        pX: Float, pY: Float, pZ: Float,
        pHeading: Float, pRoll: Float,
        car: CarSpec,
    ) {
        if (replayFrame != null) {
            val fwdX = sin(pHeading); val fwdZ = cos(pHeading)
            val rightX = -cos(pHeading); val rightZ = sin(pHeading)
            val follow = min(1f, 7.5f * dt)
            val tx: Float; val ty: Float; val tz: Float
            when (replaySystem.activeCamera) {
                ReplayCamera.CHASE -> {
                    tx = pX - fwdX * 8.2f; ty = pY + 3.2f; tz = pZ - fwdZ * 8.2f
                }
                ReplayCamera.FRONT -> {
                    tx = pX + fwdX * 7.8f + rightX * 1.4f; ty = pY + 1.8f; tz = pZ + fwdZ * 7.8f + rightZ * 1.4f
                }
                ReplayCamera.SIDE -> {
                    tx = pX + rightX * 7.2f; ty = pY + 1.9f; tz = pZ + rightZ * 7.2f
                }
                ReplayCamera.WIDE -> {
                    tx = pX + rightX * 16f - fwdX * 14f; ty = pY + 10.5f; tz = pZ + rightZ * 16f - fwdZ * 14f
                }
                ReplayCamera.IMPACT -> {
                    val ang = elapsedTime * 0.65f
                    tx = pX + sin(ang) * 5.8f; ty = pY + 2.4f; tz = pZ + cos(ang) * 5.8f
                }
            }
            camX += (tx - camX) * follow
            camY += (ty - camY) * follow
            camZ += (tz - camZ) * follow
            lookX = pX
            lookY = pY + 0.9f
            lookZ = pZ
            return
        }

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
            val dist = if (car.category == VehicleCategory.LUXURY_SUV) 7.8f else 6.9f
            val tx = pX + sin(menuOrbitAngle) * dist
            val tz = pZ + cos(menuOrbitAngle) * dist
            val ty = pY + 2.1f + sin(menuOrbitAngle * 0.6f) * 0.35f
            val follow = min(1f, 4.0f * dt)
            camX += (tx - camX) * follow
            camY += (ty - camY) * follow
            camZ += (tz - camZ) * follow
            lookX = pX
            lookY = pY + 0.78f + car.rideHeight
            lookZ = pZ
            return
        }

        val fwdX = sin(pHeading)
        val fwdZ = cos(pHeading)
        val rightX = -cos(pHeading)
        val rightZ = sin(pHeading)

        when (cameraView) {
            CameraView.CHASE -> {
                val tx = pX - fwdX * 7.8f + rightX * (pRoll * 3.2f)
                val ty = pY + 3.05f + car.rideHeight * 1.4f
                val tz = pZ - fwdZ * 7.8f + rightZ * (pRoll * 3.2f)
                val follow = min(1f, 8.2f * dt)
                camX += (tx - camX) * follow
                camY += (ty - camY) * follow
                camZ += (tz - camZ) * follow
                lookX = pX + fwdX * 5.5f
                lookY = pY + 1.05f + car.rideHeight
                lookZ = pZ + fwdZ * 5.5f
            }
            CameraView.HOOD -> {
                camX = pX + fwdX * 0.65f
                camY = pY + 0.96f + car.rideHeight * 1.5f
                camZ = pZ + fwdZ * 0.65f
                lookX = pX + fwdX * 26f
                lookY = pY + 0.85f + car.rideHeight * 1.2f
                lookZ = pZ + fwdZ * 26f
            }
            CameraView.COCKPIT -> {
                val driverOff = -car.cockpitDriverX
                val eyeY = car.cockpitEyeY + car.rideHeight
                camX = pX + rightX * driverOff + fwdX * car.cockpitEyeFwd
                camY = pY + eyeY
                camZ = pZ + rightZ * driverOff + fwdZ * car.cockpitEyeFwd
                lookX = pX + rightX * (driverOff * 0.92f) + fwdX * 2.8f
                lookY = pY + eyeY - 0.16f
                lookZ = pZ + rightZ * (driverOff * 0.92f) + fwdZ * 2.8f
            }
            CameraView.CINEMA -> {
                cinemaAngle += dt * 0.28f
                val dist = 16.5f
                val tx = pX + sin(pHeading + 0.65f + cinemaAngle * 0.35f) * dist
                val tz = pZ + cos(pHeading + 0.65f + cinemaAngle * 0.35f) * dist
                val ty = pY + 4.4f + sin(cinemaAngle) * 1.4f
                val follow = min(1f, 3.8f * dt)
                camX += (tx - camX) * follow
                camY += (ty - camY) * follow
                camZ += (tz - camZ) * follow
                lookX = pX
                lookY = pY + 0.9f
                lookZ = pZ
            }
        }
    }

    private fun updateParticles(
        dt: Float, quality: GraphicsQuality,
        pX: Float, pY: Float, pZ: Float, pHeading: Float, pNitro: Boolean,
    ) {
        val cap = quality.maxRainStreaks
        val targetCount = (180 + (rainIntensity * (cap - 180).coerceAtLeast(0).toFloat()).toInt()).coerceIn(180, cap)
        activeRainCount = targetCount
        val fallSpeed = 24f + rainIntensity * 22f
        val slantX = 0.14f + rainIntensity * 0.26f
        val slantZ = 0.06f + rainIntensity * 0.12f
        val streakLen = 0.85f + rainIntensity * 1.35f
        val alphaBase = 0.16f + rainIntensity * 0.26f
        val rainCenterX = if (tourMode) camX else pX
        val rainCenterY = if (tourMode) (camY - 12f).coerceAtLeast(0f) else pY
        val rainCenterZ = if (tourMode) camZ else pZ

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

        // Emit crisp orange/white collision spark burst whenever an impact occurs
        if (pendingSparkBurst) {
            pendingSparkBurst = false
            val count = (26 + sparkBurstStrength * 44f).toInt().coerceAtMost(sparkCount)
            for (i in 0 until count) {
                sparkPos[i * 3] = sparkBurstX + (rng.nextFloat() - 0.5f) * 0.5f
                sparkPos[i * 3 + 1] = sparkBurstY + rng.nextFloat() * 0.35f
                sparkPos[i * 3 + 2] = sparkBurstZ + (rng.nextFloat() - 0.5f) * 0.5f
                sparkVel[i * 3] = (rng.nextFloat() - 0.5f) * 18f * sparkBurstStrength
                sparkVel[i * 3 + 1] = 2.8f + rng.nextFloat() * 7.2f * sparkBurstStrength
                sparkVel[i * 3 + 2] = (rng.nextFloat() - 0.5f) * 18f * sparkBurstStrength
                sparkLife[i] = 0.55f + rng.nextFloat() * 0.55f
            }
        }

        val fwdX = sin(pHeading); val fwdZ = cos(pHeading)
        val rightX = -cos(pHeading); val rightZ = sin(pHeading)
        for (i in 0 until sparkCount) {
            var life = sparkLife[i] - dt * 2.1f
            if (life <= 0f) {
                if (physics.isDrifting || pNitro) {
                    val side = if (i % 2 == 0) -0.92f else 0.92f
                    sparkPos[i * 3] = pX - fwdX * 1.95f + rightX * side * (if (pNitro) 0.5f else 1f)
                    sparkPos[i * 3 + 1] = pY + 0.20f
                    sparkPos[i * 3 + 2] = pZ - fwdZ * 1.95f + rightZ * side * (if (pNitro) 0.5f else 1f)
                    sparkVel[i * 3] = -fwdX * (if (pNitro) 16f else 9f) + (rng.nextFloat() - 0.5f) * 6.5f
                    sparkVel[i * 3 + 1] = 1.4f + rng.nextFloat() * 3.6f
                    sparkVel[i * 3 + 2] = -fwdZ * (if (pNitro) 16f else 9f) + (rng.nextFloat() - 0.5f) * 6.5f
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
                val isNitro = pNitro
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

    private fun drawGround(
        eyeX: Float, eyeY: Float, eyeZ: Float,
        quality: GraphicsQuality,
        hasRefl: Boolean, hasShadow: Boolean,
        fwdX: Float, fwdZ: Float,
        rightX: Float, rightZ: Float,
    ) {
        val gb = groundBuf ?: return
        if (gLocPos < 0) return
        GLES20.glUseProgram(groundProgram)
        if (gLocMvp >= 0) GLES20.glUniformMatrix4fv(gLocMvp, 1, false, vpM, 0)
        if (gLocReflVp >= 0) GLES20.glUniformMatrix4fv(gLocReflVp, 1, false, reflVpM, 0)
        if (gLocLightVp >= 0) GLES20.glUniformMatrix4fv(gLocLightVp, 1, false, lightVpM, 0)
        if (gLocCamPos >= 0) GLES20.glUniform3f(gLocCamPos, eyeX, eyeY, eyeZ)
        if (gLocTime >= 0) GLES20.glUniform1f(gLocTime, elapsedTime)
        if (gLocRain >= 0) GLES20.glUniform1f(gLocRain, rainIntensity)
        if (gLocQuality >= 0) GLES20.glUniform1f(gLocQuality, quality.level)
        if (gLocFogColor >= 0) {
            if (quality.level >= 1f) {
                GLES20.glUniform3f(gLocFogColor, fogRgb[0], fogRgb[1], fogRgb[2])
            } else {
                GLES20.glUniform3f(gLocFogColor, 0.032f, 0.056f, 0.125f)
            }
        }
        if (gLocHorizon >= 0) GLES20.glUniform3f(gLocHorizon, horizonRgb[0], horizonRgb[1], horizonRgb[2])
        if (gLocLightDir >= 0) GLES20.glUniform3f(gLocLightDir, lightDir[0], lightDir[1], lightDir[2])
        if (gLocLightColor >= 0) GLES20.glUniform3f(gLocLightColor, lightColor[0], lightColor[1], lightColor[2])
        if (gLocCarPos >= 0) GLES20.glUniform3f(gLocCarPos, physics.posX, physics.posY, physics.posZ)
        if (gLocCarFwd >= 0) GLES20.glUniform2f(gLocCarFwd, fwdX, fwdZ)
        if (gLocCarRight >= 0) GLES20.glUniform2f(gLocCarRight, rightX, rightZ)
        if (gLocBrakeBoost >= 0) GLES20.glUniform1f(gLocBrakeBoost, if (physics.isBraking) 1.0f else 0.0f)

        if (gLocHasRefl >= 0) GLES20.glUniform1f(gLocHasRefl, if (hasRefl) 1f else 0f)
        if (gLocReflTex >= 0) GLES20.glUniform1i(gLocReflTex, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, if (hasRefl) reflTex else dummyBlackTex)

        if (gLocHasShadow >= 0) GLES20.glUniform1f(gLocHasShadow, if (hasShadow) 1f else 0f)
        if (gLocShadowTex >= 0) GLES20.glUniform1i(gLocShadowTex, 1)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, if (hasShadow) shadowTex else dummyWhiteTex)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)

        gb.position(0)
        GLES20.glEnableVertexAttribArray(gLocPos)
        GLES20.glVertexAttribPointer(gLocPos, 3, GLES20.GL_FLOAT, false, 12, gb)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)
        GLES20.glDisableVertexAttribArray(gLocPos)
    }

    private fun drawMesh(mesh: GpuMesh, model: FloatArray, activeVp: FloatArray) {
        if (mLocPos < 0 || mLocNrm < 0 || mLocCol < 0 || mLocEm < 0) return
        Matrix.multiplyMM(mvpM, 0, activeVp, 0, model, 0)
        if (mLocMvp >= 0) GLES20.glUniformMatrix4fv(mLocMvp, 1, false, mvpM, 0)
        if (mLocModel >= 0) GLES20.glUniformMatrix4fv(mLocModel, 1, false, model, 0)

        val stride = GlMesh.STRIDE_BYTES
        GLES20.glEnableVertexAttribArray(mLocPos)
        GLES20.glEnableVertexAttribArray(mLocNrm)
        GLES20.glEnableVertexAttribArray(mLocCol)
        GLES20.glEnableVertexAttribArray(mLocEm)
        if (mLocMat >= 0) GLES20.glEnableVertexAttribArray(mLocMat)

        if (mesh.vboId != 0) {
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, mesh.vboId)
            GLES20.glVertexAttribPointer(mLocPos, 3, GLES20.GL_FLOAT, false, stride, 0)
            GLES20.glVertexAttribPointer(mLocNrm, 3, GLES20.GL_FLOAT, false, stride, 12)
            GLES20.glVertexAttribPointer(mLocCol, 3, GLES20.GL_FLOAT, false, stride, 24)
            GLES20.glVertexAttribPointer(mLocEm, 1, GLES20.GL_FLOAT, false, stride, 36)
            if (mLocMat >= 0) GLES20.glVertexAttribPointer(mLocMat, 1, GLES20.GL_FLOAT, false, stride, 40)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, mesh.vertexCount)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        } else {
            val fb = mesh.fallback.vertexBuffer
            fb.position(0); GLES20.glVertexAttribPointer(mLocPos, 3, GLES20.GL_FLOAT, false, stride, fb)
            fb.position(3); GLES20.glVertexAttribPointer(mLocNrm, 3, GLES20.GL_FLOAT, false, stride, fb)
            fb.position(6); GLES20.glVertexAttribPointer(mLocCol, 3, GLES20.GL_FLOAT, false, stride, fb)
            fb.position(9); GLES20.glVertexAttribPointer(mLocEm, 1, GLES20.GL_FLOAT, false, stride, fb)
            if (mLocMat >= 0) {
                fb.position(10); GLES20.glVertexAttribPointer(mLocMat, 1, GLES20.GL_FLOAT, false, stride, fb)
            }
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, mesh.vertexCount)
        }

        GLES20.glDisableVertexAttribArray(mLocPos)
        GLES20.glDisableVertexAttribArray(mLocNrm)
        GLES20.glDisableVertexAttribArray(mLocCol)
        GLES20.glDisableVertexAttribArray(mLocEm)
        if (mLocMat >= 0) GLES20.glDisableVertexAttribArray(mLocMat)
    }

    private fun drawMeshDepthOnly(mesh: GpuMesh, model: FloatArray) {
        if (dLocPos < 0) return
        Matrix.multiplyMM(mvpM, 0, lightVpM, 0, model, 0)
        if (dLocLightMvp >= 0) GLES20.glUniformMatrix4fv(dLocLightMvp, 1, false, mvpM, 0)

        val stride = GlMesh.STRIDE_BYTES
        GLES20.glEnableVertexAttribArray(dLocPos)
        if (mesh.vboId != 0) {
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, mesh.vboId)
            GLES20.glVertexAttribPointer(dLocPos, 3, GLES20.GL_FLOAT, false, stride, 0)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, mesh.vertexCount)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        } else {
            val fb = mesh.fallback.vertexBuffer
            fb.position(0)
            GLES20.glVertexAttribPointer(dLocPos, 3, GLES20.GL_FLOAT, false, stride, fb)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, mesh.vertexCount)
        }
        GLES20.glDisableVertexAttribArray(dLocPos)
    }

    private fun drawLines(buf: FloatBuffer, count: Int, widthPx: Float) {
        if (lLocPos < 0 || lLocCol < 0) return
        GLES20.glUseProgram(lineProgram)
        if (lLocMvp >= 0) GLES20.glUniformMatrix4fv(lLocMvp, 1, false, vpM, 0)
        GLES20.glLineWidth(widthPx)
        buf.position(0); GLES20.glEnableVertexAttribArray(lLocPos); GLES20.glVertexAttribPointer(lLocPos, 3, GLES20.GL_FLOAT, false, 28, buf)
        buf.position(3); GLES20.glEnableVertexAttribArray(lLocCol); GLES20.glVertexAttribPointer(lLocCol, 4, GLES20.GL_FLOAT, false, 28, buf)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, count)
        GLES20.glDisableVertexAttribArray(lLocPos)
        GLES20.glDisableVertexAttribArray(lLocCol)
    }

    private fun compileShader(type: Int, src: String, label: String): Int {
        val sh = GLES20.glCreateShader(type)
        if (sh == 0) return 0
        GLES20.glShaderSource(sh, src)
        GLES20.glCompileShader(sh)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(sh, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            val kind = if (type == GLES20.GL_VERTEX_SHADER) "VERT" else "FRAG"
            Log.e(TAG, "Shader compile error [$label $kind]: ${GLES20.glGetShaderInfoLog(sh)}")
            GLES20.glDeleteShader(sh)
            return 0
        }
        return sh
    }

    private fun createProgram(vs: String, fs: String, label: String): Int {
        val vsh = compileShader(GLES20.GL_VERTEX_SHADER, vs, label)
        val fsh = compileShader(GLES20.GL_FRAGMENT_SHADER, fs, label)
        if (vsh == 0 || fsh == 0) {
            if (vsh != 0) GLES20.glDeleteShader(vsh)
            if (fsh != 0) GLES20.glDeleteShader(fsh)
            return 0
        }
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vsh)
        GLES20.glAttachShader(prog, fsh)
        GLES20.glLinkProgram(prog)
        GLES20.glDeleteShader(vsh)
        GLES20.glDeleteShader(fsh)
        val linked = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, linked, 0)
        if (linked[0] == 0) {
            Log.e(TAG, "Program link error [$label]: ${GLES20.glGetProgramInfoLog(prog)}")
            GLES20.glDeleteProgram(prog)
            return 0
        }
        return prog
    }

    companion object {
        private const val TAG = "CityRenderer"
        private const val SHADOW_MAP_SIZE = 512
        private const val SHADOW_HALF_EXTENT = 48f

        // ── RGBA-Packed Depth Shadow Map Shader (exact integer floor packing prevents 8-bit carry-wrap acne) ──
        private const val DEPTH_VERT = """
            uniform mat4 uLightMVP;
            attribute vec3 aPos;
            void main() {
                gl_Position = uLightMVP * vec4(aPos, 1.0);
            }
        """

        private const val DEPTH_FRAG = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            vec4 packDepth(float d) {
                float v = clamp(d, 0.0, 1.0) * 255.0;
                float r = floor(v);
                float vr = (v - r) * 255.0;
                float g = floor(vr);
                float b = floor((vr - g) * 255.0);
                return vec4(r, g, b, 255.0) / 255.0;
            }
            #else
            precision mediump float;
            vec4 packDepth(float d) {
                float v = clamp(d, 0.0, 1.0) * 255.0;
                float r = floor(v);
                float g = floor((v - r) * 255.0);
                return vec4(r / 255.0, g / 255.0, 0.0, 1.0);
            }
            #endif
            void main() {
                gl_FragColor = packDepth(gl_FragCoord.z);
            }
        """

        // ── Procedural Evolving Sky Dome + Layered Moving Storm Clouds + Sun/Moon Halo + Lightning ──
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
            uniform float uQuality;
            uniform vec3 uLightDir;
            uniform vec3 uZenith;
            uniform vec3 uHorizon;
            uniform vec3 uCloudBounce;
            varying vec2 vNdc;

            float hash(vec2 p) {
                p = fract(mod(p, 289.0) * vec2(0.1031, 0.1030));
                p += dot(p, p.yx + 33.33);
                return fract((p.x + p.y) * p.x);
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

            float fbmClouds(vec2 p) {
                float v = 0.54 * vnoise(p);
                p = vec2(p.x * 1.62 - p.y * 1.21, p.x * 1.21 + p.y * 1.62);
                v += 0.30 * vnoise(p);
                if (uQuality >= 2.0) {
                    p = vec2(p.x * 1.65 + p.y * 1.18, -p.x * 1.18 + p.y * 1.65);
                    v += 0.16 * vnoise(p);
                }
                return v;
            }

            void main() {
                vec3 dir = normalize(uCamFwd + uCamRight * (vNdc.x * uAspect * uTanHalfFov) + uCamUp * (vNdc.y * uTanHalfFov));
                float elev = clamp(dir.y, 0.0, 1.0);
                vec3 col = mix(uHorizon, uZenith, pow(max(0.0001, elev), 0.58));

                // Soft celestial sun/moon scatter disc matching shadow light direction
                float sunDot = max(0.0, dot(dir, normalize(uLightDir)));
                float moonDisc = smoothstep(0.9965, 0.9992, sunDot) * (1.0 - uRain * 0.72);
                float moonHalo = pow(max(0.0001, sunDot), 18.0) * (0.28 - uRain * 0.14);
                col += (vec3(0.85, 0.92, 1.0) * moonDisc * 0.85 + uCloudBounce * moonHalo * 0.75);

                // Stars visible in light rain breaks overhead on High/Ultra
                if (uQuality >= 2.0 && elev > 0.15 && uRain < 0.72) {
                    vec2 st = floor(dir.xz / max(0.08, dir.y) * 58.0);
                    float sh = hash(st);
                    if (sh > 0.992) {
                        float tw = 0.65 + 0.35 * sin(uTime * 2.4 + sh * 100.0);
                        col += vec3(0.65, 0.80, 1.0) * tw * (0.72 - uRain) * 0.75 * elev;
                    }
                }

                // Multi-layer moving clouds lit from below by neon bounce + distant lightning
                if (dir.y > 0.015) {
                    vec2 uv = dir.xz / (dir.y + 0.22);
                    vec2 wind1 = vec2(uTime * 0.032, uTime * 0.014);
                    vec2 wind2 = vec2(uTime * 0.056, -uTime * 0.018);
                    float c1 = fbmClouds(uv * 1.15 + wind1);
                    float c2 = (uQuality >= 1.5) ? fbmClouds(uv * 2.35 + wind2 + vec2(3.7, 1.2)) : c1;
                    float cloud = smoothstep(0.46 - uRain * 0.14, 0.84, c1 * 0.70 + c2 * 0.35);
                    float edge = smoothstep(0.28, 0.55, c1) * (1.0 - smoothstep(0.55, 0.88, c1));

                    vec3 darkCloud = uZenith * 0.55 + vec3(0.015, 0.020, 0.040);
                    vec3 litUnder = uCloudBounce * (0.45 + 0.45 * (1.0 - elev)) + vec3(0.22, 0.34, 0.52) * edge * 0.35;
                    vec3 cloudCol = mix(darkCloud, litUnder, (0.35 + 0.55 * (1.0 - elev)) * (1.0 - 0.3 * c2));
                    cloudCol += vec3(0.62, 0.82, 1.0) * uLightning * cloud * smoothstep(0.3, 0.85, c2) * 0.75;

                    float horizonFade = smoothstep(0.015, 0.22, dir.y);
                    col = mix(col, cloudCol, cloud * horizonFade * (0.62 + uRain * 0.30));
                }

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
                float soft = 1.0 - smoothstep(0.20, 1.0, d);
                gl_FragColor = vec4(0.0, 0.0, 0.02, soft * uAlpha);
            }
        """

        // ── City / Car / Traffic / Pedestrians Cinematic GLES 2.0 Shader ──
        private const val MESH_VERT = """
            uniform mat4 uMVP;
            uniform mat4 uModel;
            uniform mat4 uLightVP;
            attribute vec3 aPos;
            attribute vec3 aNrm;
            attribute vec3 aCol;
            attribute float aEm;
            attribute float aMat;
            varying vec3 vWorldPos;
            varying vec3 vNrm;
            varying vec3 vCol;
            varying float vEm;
            varying float vMat;
            varying vec4 vLightClip;
            void main() {
                vec4 wp = uModel * vec4(aPos, 1.0);
                vWorldPos = wp.xyz;
                vNrm = normalize(mat3(uModel[0].xyz, uModel[1].xyz, uModel[2].xyz) * aNrm);
                vCol = aCol;
                vEm = aEm;
                vMat = aMat;
                vLightClip = uLightVP * wp;
                gl_Position = uMVP * vec4(aPos, 1.0);
            }
        """

        private const val MESH_FRAG = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            uniform vec3 uFogColor;
            uniform vec3 uSkyZenith;
            uniform vec3 uCamPos;
            uniform float uBrakeBoost;
            uniform float uTime;
            uniform float uRainIntensity;
            uniform float uQuality;
            uniform vec3 uLightDir;
            uniform vec3 uLightColor;
            uniform float uHasShadow;
            uniform sampler2D uShadowTex;
            uniform float uClipBelowY;
            uniform vec3 uCarPos;
            uniform vec2 uCarFwd;
            uniform vec3 uTint;
            varying vec3 vWorldPos;
            varying vec3 vNrm;
            varying vec3 vCol;
            varying float vEm;
            varying float vMat;
            varying vec4 vLightClip;

            float hash21(vec2 p) {
                p = fract(mod(p, 289.0) * vec2(0.1031, 0.1030));
                p += dot(p, p.yx + 33.33);
                return fract((p.x + p.y) * p.x);
            }

            float vnoise(vec2 p) {
                vec2 i = floor(p);
                vec2 f = fract(p);
                vec2 u = f * f * (3.0 - 2.0 * f);
                return mix(
                    mix(hash21(i), hash21(i + vec2(1.0, 0.0)), u.x),
                    mix(hash21(i + vec2(0.0, 1.0)), hash21(i + vec2(1.0, 1.0)), u.x),
                    u.y
                );
            }

            // Rotated two-octave FBM prevents repeating grid patterns at world scale
            float fbm2(vec2 p) {
                float v = 0.62 * vnoise(p);
                vec2 p2 = vec2(p.x * 1.68 - p.y * 1.19, p.x * 1.19 + p.y * 1.68);
                v += 0.38 * vnoise(p2);
                return v;
            }

            #ifdef GL_FRAGMENT_PRECISION_HIGH
            float unpackDepth(vec4 c) {
                return dot(c.rgb, vec3(1.0, 1.0 / 255.0, 1.0 / 65025.0));
            }
            #else
            float unpackDepth(vec4 c) {
                return dot(c.rg, vec2(1.0, 1.0 / 255.0));
            }
            #endif

            float sampleShadowPCF(vec4 lclip, float ndl) {
                vec3 p = lclip.xyz / max(0.0001, lclip.w) * 0.5 + 0.5;
                if (p.x <= 0.01 || p.x >= 0.99 || p.y <= 0.01 || p.y >= 0.99 || p.z >= 0.999) {
                    return 1.0;
                }
                float fadeEdge = smoothstep(0.01, 0.10, min(min(p.x, 1.0 - p.x), min(p.y, 1.0 - p.y)));
                float bias = max(0.0045, 0.011 * (1.0 - ndl));
                float t = 1.35 / 512.0;
                float lit = 0.0;
                lit += ((p.z - bias <= unpackDepth(texture2D(uShadowTex, p.xy + vec2(-t, -t)))) ? 1.0 : 0.0) * 1.0;
                lit += ((p.z - bias <= unpackDepth(texture2D(uShadowTex, p.xy + vec2(0.0, -t)))) ? 1.0 : 0.0) * 2.0;
                lit += ((p.z - bias <= unpackDepth(texture2D(uShadowTex, p.xy + vec2( t, -t)))) ? 1.0 : 0.0) * 1.0;
                lit += ((p.z - bias <= unpackDepth(texture2D(uShadowTex, p.xy + vec2(-t, 0.0)))) ? 1.0 : 0.0) * 2.0;
                lit += ((p.z - bias <= unpackDepth(texture2D(uShadowTex, p.xy))) ? 1.0 : 0.0) * 4.0;
                lit += ((p.z - bias <= unpackDepth(texture2D(uShadowTex, p.xy + vec2( t, 0.0)))) ? 1.0 : 0.0) * 2.0;
                lit += ((p.z - bias <= unpackDepth(texture2D(uShadowTex, p.xy + vec2(-t,  t)))) ? 1.0 : 0.0) * 1.0;
                lit += ((p.z - bias <= unpackDepth(texture2D(uShadowTex, p.xy + vec2(0.0,  t)))) ? 1.0 : 0.0) * 2.0;
                lit += ((p.z - bias <= unpackDepth(texture2D(uShadowTex, p.xy + vec2( t,  t)))) ? 1.0 : 0.0) * 1.0;
                float vis = lit * (1.0 / 16.0);
                return mix(1.0, vis, fadeEdge * 0.72);
            }

            float causticPat(vec2 p, float t) {
                float a = sin(p.x * 1.9 + sin(p.y * 1.4 + t * 1.6)) * cos(p.y * 1.8 - cos(p.x * 1.3 - t * 1.3));
                float b = sin(p.x * 2.7 - p.y * 2.1 - t * 1.9) * cos(p.y * 2.4 + p.x * 1.5 + t * 1.4);
                float c = clamp(abs(a + b) * 0.55, 0.0, 1.0);
                return c * c * c;
            }

            void main() {
                if (uClipBelowY > -500.0 && vWorldPos.y < uClipBelowY) {
                    discard;
                }

                vec3 geomN = normalize(vNrm);
                vec3 v = normalize(uCamPos - vWorldPos);
                vec3 l1 = normalize(uLightDir);
                vec3 l2 = normalize(vec3(-0.62, 0.36, -0.58));

                // Identify material ID cleanly (0=CONCRETE, 1=PAINT, 2=METAL, 3=GLASS, 4=FOLIAGE, 5=EMISSIVE, 6=WATER, 7=FABRIC)
                float isPaint   = 1.0 - step(0.5, abs(vMat - 1.0));
                float isMetal   = 1.0 - step(0.5, abs(vMat - 2.0));
                float isGlass   = 1.0 - step(0.5, abs(vMat - 3.0));
                float isFoliage = 1.0 - step(0.5, abs(vMat - 4.0));
                float isEmissive= 1.0 - step(0.5, abs(vMat - 5.0));
                float isWater   = 1.0 - step(0.5, abs(vMat - 6.0));
                float isFabric  = 1.0 - step(0.5, abs(vMat - 7.0));
                float isConcrete= clamp(1.0 - (isPaint + isMetal + isGlass + isFoliage + isEmissive + isWater + isFabric), 0.0, 1.0);

                // World-scale triplanar-friendly UV from dominant face normal
                vec2 surfUv;
                if (abs(geomN.y) > 0.72) {
                    surfUv = vWorldPos.xz;
                } else if (abs(geomN.x) > 0.65) {
                    surfUv = vWorldPos.zy;
                } else {
                    surfUv = vWorldPos.xy;
                }

                // Orthonormal tangent-space frame (T, B, N) constructed without extra vertex tangents or derivatives
                vec3 refUp = (abs(geomN.y) > 0.92) ? vec3(1.0, 0.0, 0.0) : vec3(0.0, 1.0, 0.0);
                vec3 tang = normalize(cross(refUp, geomN));
                vec3 bitang = cross(geomN, tang);

                // 1. Procedural world-scale noise & 2. Tangent-space normal perturbation (bypassed on LOW)
                float nBase = 0.5;
                float nMacro = 0.5;
                vec3 n = geomN;
                if (uQuality >= 1.0) {
                    float scale = mix(0.45, 1.85, isMetal + isFabric);
                    if (isWater > 0.5) {
                        vec2 wuv = surfUv * 0.65 + vec2(0.0, uTime * 2.1);
                        float h0 = fbm2(wuv);
                        float hx = fbm2(wuv + vec2(0.18, 0.0));
                        float hy = fbm2(wuv + vec2(0.0, 0.18));
                        n = normalize(tang * ((h0 - hx) * 1.95) + bitang * ((h0 - hy) * 1.95) + geomN);
                        nBase = h0;
                    } else if (isConcrete > 0.5 || isFabric > 0.5 || isFoliage > 0.5) {
                        vec2 pUv = surfUv * scale;
                        float h0 = fbm2(pUv);
                        nMacro = vnoise(surfUv * 0.09);
                        float bumpAmt = (isConcrete * 1.15 + isFabric * 0.78 + isFoliage * 1.25) * (uQuality >= 2.0 ? 1.0 : 0.60);
                        float hx = vnoise(pUv + vec2(0.24, 0.0));
                        float hy = vnoise(pUv + vec2(0.0, 0.24));
                        n = normalize(tang * ((h0 - hx) * bumpAmt) + bitang * ((h0 - hy) * bumpAmt) + geomN);
                        nBase = h0;
                    } else if (isMetal > 0.5) {
                        // Subtle anisotropic brushed-metal streaks
                        vec2 bUv = vec2(surfUv.x * 0.8, surfUv.y * 5.2);
                        float h0 = vnoise(bUv);
                        float hy = vnoise(bUv + vec2(0.0, 0.35));
                        n = normalize(bitang * ((h0 - hy) * 0.55) + geomN);
                        nBase = h0;
                    } else if (isPaint > 0.5 && uQuality >= 2.0) {
                        // Subtle raindrop/clearcoat micro-variation on wet cars
                        float rRip = vnoise(surfUv * 3.4 + vec2(uTime * 0.12, -uTime * 0.45)) * uRainIntensity;
                        float rx = vnoise(surfUv * 3.4 + vec2(0.2 + uTime * 0.12, -uTime * 0.45)) * uRainIntensity;
                        n = normalize(tang * ((rRip - rx) * 0.34) + geomN);
                        nBase = 0.5 + (rRip - 0.5) * 0.25;
                    }
                }

                // Albedo variation driven by world-scale layered noise (breaks flat solid colors)
                float albedoVar = 1.0 + (nBase - 0.5) * (0.30 * isConcrete + 0.28 * isFoliage + 0.18 * isFabric + 0.12 * isMetal)
                    + (nMacro - 0.5) * 0.24 * isConcrete;
                vec3 albedo = vCol * uTint * albedoVar;

                // 3. Per-material roughness mapping (wet rain lowers upward surface roughness naturally)
                float rainExpose = uRainIntensity * smoothstep(0.15, 0.85, geomN.y) * (1.0 - isEmissive);
                float roughness = 0.86 * isConcrete
                                + 0.20 * isPaint
                                + (0.28 + (nBase - 0.5) * 0.16) * isMetal
                                + 0.06 * isGlass
                                + 0.72 * isFoliage
                                + 0.26 * isEmissive
                                + 0.05 * isWater
                                + 0.88 * isFabric;
                roughness = clamp(roughness - rainExpose * (0.30 * isConcrete + 0.16 * isFabric + 0.10 * isFoliage + 0.05 * isPaint), 0.04, 0.96);
                float smoothness = 1.0 - roughness;
                float specPow = mix(6.0, 96.0, smoothness * smoothness);

                // 4. Mobile-friendly ambient occlusion (subtle so cars/ground-floor details stay vibrant)
                float baseAo = mix(0.76, 1.0, smoothstep(0.0, 5.2, vWorldPos.y));
                float hemiAo = mix(0.84, 1.0, n.y * 0.5 + 0.5);
                float creviceAo = 1.0 - (1.0 - nBase) * 0.16 * isConcrete;
                float ao = (uQuality >= 1.0) ? (baseAo * hemiAo * creviceAo) : 1.0;

                // 5. Directional lighting + 9-tap soft PCF shadow map on ULTRA
                float ndlRaw = dot(n, l1);
                float ndl = max(0.0, ndlRaw);
                float ndlBack = max(0.0, dot(n, l2));
                float shadowVis = (uHasShadow > 0.5) ? sampleShadowPCF(vLightClip, ndl) : 1.0;

                // 6. Lightweight subsurface scattering STRICTLY for FOLIAGE, WATER, FABRIC (not metal/asphalt/concrete!)
                vec3 sss = vec3(0.0);
                if (uQuality >= 1.0 && (isFoliage + isWater + isFabric) > 0.5) {
                    float wrapDiff = max(0.0, (ndlRaw + 0.55) / 1.55);
                    float backTrans = pow(max(0.0001, dot(v, normalize(-l1 + n * 0.42))), 2.6);
                    float foliageAmt = isFoliage * (0.42 * wrapDiff + 0.58 * backTrans);
                    float waterAmt   = isWater * (0.34 * wrapDiff + 0.65 * backTrans);
                    float fabricAmt  = isFabric * (0.28 * wrapDiff + 0.42 * backTrans);
                    vec3 sssTint = isFoliage * vec3(0.16, 0.88, 0.46)
                                 + isWater   * vec3(0.14, 0.86, 0.98)
                                 + isFabric  * (albedo * 0.9 + vec3(0.16, 0.30, 0.38));
                    sss = sssTint * (foliageAmt + waterAmt + fabricAmt) * (uLightColor + vec3(0.18, 0.24, 0.32));
                }

                // 8. Animated caustics on waterfall curtain / pool water geometry
                vec3 caustics = vec3(0.0);
                if (isWater > 0.5 && uQuality >= 1.5) {
                    float cPat = causticPat(surfUv * 0.55 + vec2(0.0, uTime * 1.15), uTime);
                    caustics = vec3(0.28, 0.88, 1.0) * cPat * 0.88;
                }

                // Specular & 9. Schlick Fresnel + cinematic neon rim lighting using perturbed normal & material F0
                vec3 h1 = normalize(l1 + v);
                vec3 h2 = normalize(l2 + v);
                float ndv = max(0.001, abs(dot(n, v)));
                float schlick = pow(max(0.0001, 1.0 - ndv), 5.0);
                float rimCurve = pow(max(0.0001, 1.0 - ndv), 2.8);
                vec3 f0 = mix(vec3(0.04), vec3(0.10), isGlass);
                f0 = mix(f0, vec3(0.06), isPaint);
                f0 = mix(f0, vec3(0.025), isWater);
                f0 = mix(f0, mix(vec3(0.62), albedo, 0.72), isMetal);
                vec3 fres = f0 + (vec3(1.0) - f0) * schlick;

                float specGain = mix(0.14, 1.32, smoothness) * (1.0 + rainExpose * 0.60);
                float spec1 = pow(max(0.0001, dot(n, h1)), specPow) * specGain * shadowVis;
                float spec2 = pow(max(0.0001, dot(n, h2)), max(8.0, specPow * 0.5)) * specGain * 0.48 * step(1.0, uQuality);

                // Sky hemisphere ambient + street-canyon dual neon bounce
                vec3 hemi = mix(vec3(0.09, 0.12, 0.19), uSkyZenith * 2.4 + vec3(0.16, 0.22, 0.34), n.y * 0.5 + 0.5);
                vec3 neonSide = mix(vec3(0.08, 0.36, 0.54), vec3(0.42, 0.12, 0.32), n.x * 0.5 + 0.5) * step(1.0, uQuality);
                vec3 rimEnv = mix(vec3(0.12, 0.42, 0.68), uFogColor * 1.9 + neonSide * 1.10, step(1.0, uQuality));
                float rimGain = mix(0.16, 0.58, smoothness) + isPaint * 0.36 + isGlass * 0.26 + isWater * 0.24 + isFoliage * 0.16;

                vec3 lit = albedo * ao * (mix(vec3(0.36), hemi + neonSide * 0.32 + vec3(0.12), step(1.0, uQuality))
                        + uLightColor * ndl * (0.58 + 0.42 * shadowVis)
                        + vec3(0.62, 0.72, 0.96) * ndlBack * 0.30)
                    + sss
                    + caustics
                    + uLightColor * spec1 * mix(vec3(1.0), fres * 2.4, isMetal)
                    + vec3(1.0, 0.48, 0.78) * spec2 * (isPaint + isGlass + isMetal + isWater + 0.25)
                    + rimEnv * (fres * 0.60 + rimCurve * rimGain * 0.52);

                float boost = (vCol.r > 0.78 && vCol.g < 0.22) ? (1.0 + uBrakeBoost * 1.15) : 1.0;
                float emGain = mix(1.05, 1.38, step(1.0, uQuality));
                vec3 color = lit + vCol * vEm * emGain * boost;

                // 10. Volumetric fog + layered canyon mist + analytical headlight scattering
                float dist = length(uCamPos - vWorldPos);
                float fogDist = mix(295.0, 235.0 - uRainIntensity * 52.0, step(1.0, uQuality));
                float fogRatio = dist / fogDist;
                float baseFog = clamp(1.0 - exp(-(fogRatio * fogRatio)), 0.0, 1.0);
                float mistWave = 0.74 + 0.26 * sin(vWorldPos.x * 0.032 + uTime * 0.28) * cos(vWorldPos.z * 0.028 - uTime * 0.20);
                float heightFog = exp(-max(0.0, vWorldPos.y) * 0.036) * (1.0 - exp(-dist * 0.008)) * (0.28 + uRainIntensity * 0.24) * mistWave;

                // Waterfall localized valley mist plume
                float wfDist = length(vWorldPos.xz - vec2(-82.0, 145.0));
                float wfMist = exp(-wfDist * 0.038) * exp(-max(0.0, vWorldPos.y) * 0.048) * 0.52 * step(1.0, uQuality);

                // Analytical volumetric headlight scattering on rain mist
                float hlScatter = 0.0;
                if (uQuality >= 1.5) {
                    vec2 toCar = vWorldPos.xz - uCarPos.xz;
                    float fwdProj = dot(toCar, uCarFwd);
                    float latSq = max(0.0, dot(toCar, toCar) - fwdProj * fwdProj);
                    if (fwdProj > 1.0 && fwdProj < 36.0) {
                        hlScatter = exp(-latSq / (2.8 + fwdProj * 0.65)) * (1.0 - smoothstep(1.5, 36.0, fwdProj))
                                  * exp(-max(0.0, vWorldPos.y) * 0.19) * (0.09 + uRainIntensity * 0.13);
                    }
                }

                float fog = clamp(max(baseFog, (heightFog + wfMist) * step(1.0, uQuality)), 0.0, 0.88);
                color = mix(color, uFogColor, fog) + vec3(0.46, 0.64, 0.86) * hlScatter;
                gl_FragColor = vec4(color, 1.0);
            }
        """

        // ── Wet Road & Water: Procedural Noise, Normal Map, Roughness, Planar Reflections, Caustics, Shadow Map & Mist ──
        private const val GROUND_VERT = """
            uniform mat4 uMVP;
            uniform mat4 uReflVP;
            uniform mat4 uLightVP;
            attribute vec3 aPos;
            varying vec3 vWorldPos;
            varying vec4 vReflClip;
            varying vec4 vLightClip;
            void main() {
                vWorldPos = aPos;
                vReflClip = uReflVP * vec4(aPos, 1.0);
                vLightClip = uLightVP * vec4(aPos, 1.0);
                gl_Position = uMVP * vec4(aPos, 1.0);
            }
        """

        private const val GROUND_FRAG = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            uniform vec3 uCamPos;
            uniform float uTime;
            uniform float uRain;
            uniform float uQuality;
            uniform vec3 uFogColor;
            uniform vec3 uHorizon;
            uniform vec3 uLightDir;
            uniform vec3 uLightColor;
            uniform vec3 uCarPos;
            uniform vec2 uCarFwd;
            uniform vec2 uCarRight;
            uniform float uBrakeBoost;
            uniform float uHasRefl;
            uniform sampler2D uReflTex;
            uniform float uHasShadow;
            uniform sampler2D uShadowTex;
            varying vec3 vWorldPos;
            varying vec4 vReflClip;
            varying vec4 vLightClip;

            float hash21(vec2 p) {
                p = fract(mod(p, 289.0) * vec2(0.1031, 0.1030));
                p += dot(p, p.yx + 33.33);
                return fract((p.x + p.y) * p.x);
            }

            float vnoise(vec2 p) {
                vec2 i = floor(p);
                vec2 f = fract(p);
                vec2 u = f * f * (3.0 - 2.0 * f);
                return mix(
                    mix(hash21(i), hash21(i + vec2(1.0, 0.0)), u.x),
                    mix(hash21(i + vec2(0.0, 1.0)), hash21(i + vec2(1.0, 1.0)), u.x),
                    u.y
                );
            }

            float fbmRoad(vec2 p) {
                float v = 0.60 * vnoise(p);
                vec2 p2 = vec2(p.x * 1.66 - p.y * 1.22, p.x * 1.22 + p.y * 1.66);
                v += 0.40 * vnoise(p2);
                return v;
            }

            float causticPat(vec2 p, float t) {
                float a = sin(p.x * 1.6 + sin(p.y * 1.3 + t * 1.5)) * cos(p.y * 1.7 - cos(p.x * 1.2 - t * 1.2));
                float b = sin(p.x * 2.4 - p.y * 1.9 - t * 1.7) * cos(p.y * 2.1 + p.x * 1.4 + t * 1.3);
                float c = clamp(abs(a + b) * 0.54, 0.0, 1.0);
                return c * c * c;
            }

            #ifdef GL_FRAGMENT_PRECISION_HIGH
            float unpackDepth(vec4 c) {
                return dot(c.rgb, vec3(1.0, 1.0 / 255.0, 1.0 / 65025.0));
            }
            #else
            float unpackDepth(vec4 c) {
                return dot(c.rg, vec2(1.0, 1.0 / 255.0));
            }
            #endif

            float sampleShadowPCF(vec4 lclip) {
                vec3 p = lclip.xyz / max(0.0001, lclip.w) * 0.5 + 0.5;
                if (p.x <= 0.01 || p.x >= 0.99 || p.y <= 0.01 || p.y >= 0.99 || p.z >= 0.999) {
                    return 1.0;
                }
                float fadeEdge = smoothstep(0.01, 0.10, min(min(p.x, 1.0 - p.x), min(p.y, 1.0 - p.y)));
                float bias = 0.0052;
                float t = 1.35 / 512.0;
                float lit = 0.0;
                lit += ((p.z - bias <= unpackDepth(texture2D(uShadowTex, p.xy + vec2(-t, -t)))) ? 1.0 : 0.0) * 1.0;
                lit += ((p.z - bias <= unpackDepth(texture2D(uShadowTex, p.xy + vec2(0.0, -t)))) ? 1.0 : 0.0) * 2.0;
                lit += ((p.z - bias <= unpackDepth(texture2D(uShadowTex, p.xy + vec2( t, -t)))) ? 1.0 : 0.0) * 1.0;
                lit += ((p.z - bias <= unpackDepth(texture2D(uShadowTex, p.xy + vec2(-t, 0.0)))) ? 1.0 : 0.0) * 2.0;
                lit += ((p.z - bias <= unpackDepth(texture2D(uShadowTex, p.xy))) ? 1.0 : 0.0) * 4.0;
                lit += ((p.z - bias <= unpackDepth(texture2D(uShadowTex, p.xy + vec2( t, 0.0)))) ? 1.0 : 0.0) * 2.0;
                lit += ((p.z - bias <= unpackDepth(texture2D(uShadowTex, p.xy + vec2(-t,  t)))) ? 1.0 : 0.0) * 1.0;
                lit += ((p.z - bias <= unpackDepth(texture2D(uShadowTex, p.xy + vec2(0.0,  t)))) ? 1.0 : 0.0) * 2.0;
                lit += ((p.z - bias <= unpackDepth(texture2D(uShadowTex, p.xy + vec2( t,  t)))) ? 1.0 : 0.0) * 1.0;
                return mix(1.0, lit * (1.0 / 16.0), fadeEdge * 0.72);
            }

            vec3 samplePlanarRefl(vec2 distort) {
                vec2 uv = (vReflClip.xy / max(0.001, vReflClip.w)) * 0.5 + 0.5;
                uv = clamp(uv + distort, vec2(0.002), vec2(0.998));
                return texture2D(uReflTex, uv).rgb;
            }

            void main() {
                float wx = vWorldPos.x;
                float wz = vWorldPos.z;
                vec2 wpos = vec2(wx, wz);
                vec3 v = normalize(uCamPos - vWorldPos);
                float dist = length(uCamPos - vWorldPos);
                vec3 l1 = normalize(uLightDir);
                float shadowVis = (uHasShadow > 0.5) ? sampleShadowPCF(vLightClip) : 1.0;

                // ── Canal & Harbor Water with Planar Reflections, Waves & Animated Caustics ──
                if (wz < -680.0 || (wz > -360.0 && wz < -180.0)) {
                    vec2 wUv1 = wpos * 0.095 + vec2(uTime * 0.28, -uTime * 0.19);
                    vec2 wUv2 = wpos * 0.16 - vec2(uTime * 0.21, uTime * 0.24);
                    float wh0 = fbmRoad(wUv1) + fbmRoad(wUv2) * 0.55;
                    float whx = fbmRoad(wUv1 + vec2(0.18, 0.0)) + fbmRoad(wUv2 + vec2(0.18, 0.0)) * 0.55;
                    float whz = fbmRoad(wUv1 + vec2(0.0, 0.18)) + fbmRoad(wUv2 + vec2(0.0, 0.18)) * 0.55;
                    float waveAmp = (0.35 + uRain * 0.35) * (uQuality >= 1.0 ? 1.0 : 0.45);
                    vec3 wn = normalize(vec3((wh0 - whx) * waveAmp, 1.0, (wh0 - whz) * waveAmp));

                    float wF0 = 0.02;
                    float wFres = wF0 + (1.0 - wF0) * pow(max(0.0001, 1.0 - max(0.0, dot(wn, v))), 4.2);

                    vec3 deepWater = vec3(0.008, 0.036, 0.088);
                    float bridgeGlow = 0.18 * exp(-abs(wx) * 0.014) + 0.12 * exp(-abs(wx - 400.0) * 0.016);
                    vec3 waterRefl = uHorizon * 1.15 + vec3(0.04, 0.22, 0.32) * bridgeGlow * 2.2;
                    if (uHasRefl > 0.5 && vReflClip.w > 0.01) {
                        vec3 planar = samplePlanarRefl(wn.xz * 0.042);
                        waterRefl = mix(waterRefl * 0.35, planar, 0.88);
                    }

                    // Animated water caustics fading smoothly with distance
                    float caust = 0.0;
                    if (uQuality >= 1.0) {
                        float cFade = exp(-dist * 0.0075);
                        caust = causticPat(wpos * 0.22, uTime) * cFade * (0.68 + (1.0 - uRain) * 0.16);
                    }

                    // Specular moon/sun sparkle on waves
                    vec3 wh = normalize(l1 + v);
                    float wSpec = pow(max(0.0001, dot(wn, wh)), 68.0) * (0.85 + uRain * 0.25);

                    vec3 wc = mix(deepWater + vec3(0.12, 0.62, 0.84) * caust, waterRefl, clamp(0.26 + wFres * 0.72, 0.0, 0.94))
                            + uLightColor * wSpec * shadowVis;
                    float wFogR = dist / 280.0;
                    float wFog = clamp(1.0 - exp(-(wFogR * wFogR)), 0.0, 0.90);
                    gl_FragColor = vec4(mix(wc, uFogColor, wFog), 1.0);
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

                // Multi-scale procedural puddle & asphalt noise (zero repeating grid patterns!)
                float puddleNoise = (uQuality >= 1.0)
                    ? fbmRoad(wpos * 0.055 + vec2(3.1, 7.4)) * 0.72 + vnoise(wpos * 0.19) * 0.28
                    : 0.5;
                float puddleMask = smoothstep(0.50 - uRain * 0.28, 0.76 - uRain * 0.18, puddleNoise);
                float wetness = mix(0.16 + uRain * 0.36, 0.86 + uRain * 0.14, puddleMask);
                if (uQuality < 1.0) wetness = 0.28;

                // Tangent-space normal mapping (asphalt micro-bump + raindrop ripple rings inside puddles)
                float ripRing = sin(length(fract(wpos * 0.38) - 0.5) * 30.0 - uTime * 9.2) * 0.5 + 0.5;
                float rippleAmt = smoothstep(0.62, 0.98, ripRing) * uRain * puddleMask * step(1.0, uQuality);
                vec3 rn = vec3(0.0, 1.0, 0.0);
                float microGrain = 0.5;
                if (uQuality >= 1.0) {
                    microGrain = fbmRoad(wpos * 1.45);
                    float gx = vnoise(wpos * 1.45 + vec2(0.22, 0.0));
                    float gz = vnoise(wpos * 1.45 + vec2(0.0, 0.22));
                    float bAmp = mix(0.58, 0.12, puddleMask); // puddles flatten asphalt roughness!
                    vec2 ripSlope = (fract(wpos * 0.38) - 0.5) * rippleAmt * 0.65;
                    rn = normalize(vec3((microGrain - gx) * bAmp + ripSlope.x, 1.0, (microGrain - gz) * bAmp + ripSlope.y));
                }

                // Schlick Fresnel using perturbed road normal
                float rF0 = mix(0.04, 0.03, puddleMask);
                float rFres = rF0 + (1.0 - rF0) * pow(max(0.0001, 1.0 - max(0.0, dot(rn, v))), 4.0);

                // Dry matte concrete/asphalt vs glossy wet tire tracks & puddles
                float roughness = mix(0.86, 0.07, clamp(wetness * 0.92, 0.0, 1.0));
                vec3 col = vec3(0.022, 0.028, 0.048);

                if (onMx || onMz) {
                    float laneDistTrack = onMx ? abs(abs(dxm - 6.0) - 1.3) : abs(abs(dzm - 6.0) - 1.3);
                    float twR = laneDistTrack / 0.85;
                    float tireWear = exp(-(twR * twR)) * step(1.0, uQuality);
                    roughness = clamp(roughness - tireWear * 0.26, 0.05, 0.90);

                    float grainShade = (microGrain - 0.5) * 0.052 * step(1.0, uQuality);
                    col = vec3(0.032 + grainShade, 0.040 + grainShade, 0.064 + grainShade);

                    // Soft sidewalk/curb ambient occlusion grounding the avenue edges
                    float edgeDist = min(12.0 - dxm, 12.0 - dzm);
                    if (!onMx) edgeDist = 12.0 - dzm;
                    if (!onMz) edgeDist = 12.0 - dxm;
                    float curbAO = mix(1.0, mix(0.66, 1.0, smoothstep(0.0, 3.0, edgeDist)), step(1.0, uQuality));
                    col *= curbAO;

                    // Directional shadow dims base sunlit asphalt before emissive neon/headlights/reflections
                    col *= mix(0.62, 1.0, shadowVis);

                    // Specular moonlight/sunlight glint on damp asphalt & puddles
                    vec3 rh = normalize(l1 + v);
                    float rSpecPow = mix(10.0, 88.0, (1.0 - roughness) * (1.0 - roughness));
                    float rSpec = pow(max(0.0001, dot(rn, rh)), rSpecPow) * (0.20 + wetness * 0.58) * shadowVis;
                    col += uLightColor * rSpec;

                    // Clear planar reflections weighted by puddle wetness x Fresnel (dry asphalt stays crisp & matte!)
                    if (uHasRefl > 0.5 && vReflClip.w > 0.01) {
                        vec3 planar = samplePlanarRefl(rn.xz * 0.022);
                        float reflWeight = clamp((puddleMask * 0.62 + tireWear * 0.14 + 0.04) * (0.28 + rFres * 1.15) * (0.50 + uRain * 0.50), 0.0, 0.58);
                        col = mix(col, planar, reflWeight);
                    } else if (uQuality >= 1.0) {
                        col += uHorizon * (0.20 * wetness + tireWear * 0.16);
                    }

                    // Anisotropic wet neon sign bounce pools strictly along outer curb bands (fixed symmetric Gaussian!)
                    float laneDist = min(dxm, dzm);
                    float bR = (laneDist - 8.2) / 3.8;
                    float band = exp(-(bR * bR));
                    float signPool = 0.55 + 0.45 * sin((onMx ? wz : wx) * 0.14 + (wx * 0.03));
                    float shimmer = 0.78 + 0.22 * sin(wz * 1.65 + uTime * 3.8 + wx * 0.9);
                    vec3 neonRef = vec3(0.03, 0.30, 0.48);
                    if (wx > 160.0 && wz > -180.0) {
                        neonRef = mix(vec3(0.42, 0.06, 0.28), vec3(0.48, 0.24, 0.05), smoothstep(-0.3, 0.4, sin(wz * 0.11)));
                    } else if (wz <= -180.0) {
                        neonRef = vec3(0.04, 0.34, 0.22);
                    } else {
                        neonRef = mix(vec3(0.03, 0.30, 0.48), vec3(0.36, 0.08, 0.28), smoothstep(0.65, 0.95, sin(wz * 0.09 + 1.2)));
                    }
                    float anaGain = (uHasRefl > 0.5) ? 0.46 : mix(0.45, 0.96, step(1.0, uQuality));
                    col += neonRef * band * signPool * shimmer * wetness * anaGain;

                    // Animated puddle water caustics + raindrop highlight rings
                    if (uQuality >= 2.0 && puddleMask > 0.20) {
                        float pCaust = causticPat(wpos * 0.52, uTime) * puddleMask * (0.45 + uRain * 0.55) * 0.28 * exp(-dist * 0.012);
                        col += vec3(0.28, 0.74, 0.98) * pCaust;
                    }
                    col += vec3(0.42, 0.64, 0.88) * rippleAmt * 0.10;

                    // Streetlight pools every 42m
                    float lampPhase = abs(fract((onMx ? wz : wx) / 42.0) - 0.5) * 42.0;
                    float lpA = lampPhase / 8.5;
                    float lpB = (laneDist - 10.2) / 5.5;
                    float lampPool = exp(-(lpA * lpA)) * exp(-(lpB * lpB)) * step(1.0, uQuality);
                    col += vec3(0.22, 0.36, 0.52) * lampPool * (0.36 + wetness * 0.68);

                    // Crisp lane markings & zebra crosswalks (damp paint, still easy to read!)
                    if (onMx && !onMz) {
                        if (dzm >= 13.0 && dzm <= 21.0 && mod(floor((wx + 800.0) / 2.2), 2.0) < 0.5) {
                            col = mix(col, vec3(0.84, 0.90, 1.0), 0.90);
                        } else if (dxm < 0.26 || (dxm > 0.52 && dxm < 0.78)) {
                            col = mix(col, vec3(1.0, 0.68, 0.14), 0.92);
                        } else if (abs(dxm - 6.0) < 0.22 && mod(floor((wz + 800.0) / 9.0), 2.0) < 0.5) {
                            col = mix(col, vec3(0.82, 0.88, 0.98), 0.88);
                        }
                    } else if (onMz && !onMx) {
                        if (dxm >= 13.0 && dxm <= 21.0 && mod(floor((wz + 800.0) / 2.2), 2.0) < 0.5) {
                            col = mix(col, vec3(0.84, 0.90, 1.0), 0.90);
                        } else if (dzm < 0.26 || (dzm > 0.52 && dzm < 0.78)) {
                            col = mix(col, vec3(1.0, 0.68, 0.14), 0.92);
                        } else if (abs(dzm - 6.0) < 0.22 && mod(floor((wx + 800.0) / 9.0), 2.0) < 0.5) {
                            col = mix(col, vec3(0.82, 0.88, 0.98), 0.88);
                        }
                    }
                } else if (onSide) {
                    float sGrain = (microGrain - 0.5) * 0.044 * step(1.0, uQuality);
                    col = (vec3(0.040 + sGrain, 0.048 + sGrain, 0.074 + sGrain) + uHorizon * (0.14 * wetness * step(1.0, uQuality))) * mix(0.62, 1.0, shadowVis);
                    if (uHasRefl > 0.5 && vReflClip.w > 0.01 && puddleMask > 0.28) {
                        col = mix(col, samplePlanarRefl(rn.xz * 0.022), puddleMask * 0.44 * (0.35 + rFres));
                    }
                } else if (dxm <= 17.0 || dzm <= 17.0) {
                    float tile = mod(floor(wx * 0.5) + floor(wz * 0.5), 2.0) * 0.024;
                    float sVar = (microGrain - 0.5) * 0.048 * step(1.0, uQuality);
                    col = (vec3(0.082 + tile + sVar, 0.094 + tile + sVar, 0.128 + tile + sVar) + uHorizon * (0.12 * step(1.0, uQuality))) * mix(0.65, 1.0, shadowVis);
                } else {
                    float lotVar = (microGrain - 0.5) * 0.034 * step(1.0, uQuality);
                    col = vec3(0.026 + lotVar, 0.033 + lotVar, 0.054 + lotVar) * mix(0.65, 1.0, shadowVis);
                }

                // Player car headlights + glowing red taillight wet road streaks (symmetric Gaussian!)
                if (uQuality >= 1.0) {
                    vec2 rel = vec2(wx - uCarPos.x, wz - uCarPos.z);
                    float cFwd = dot(rel, uCarFwd);
                    float cLat = dot(rel, uCarRight);

                    if (cFwd > 1.4 && cFwd < 42.0) {
                        float coneW = 1.15 + cFwd * 0.28;
                        float spread = 0.85 + cFwd * 0.12;
                        float hlA = (cLat - 0.68) / spread;
                        float hlB = (cLat + 0.68) / spread;
                        float hl = exp(-(hlA * hlA)) + exp(-(hlB * hlB));
                        float fall = (1.0 - smoothstep(2.0, 42.0, cFwd)) * (1.0 - smoothstep(0.0, coneW * 2.2, abs(cLat)));
                        // Neutral-white headlamp spill; lower intensity prevents blue/purple side wash.
                        col += vec3(0.66, 0.70, 0.76) * hl * fall * (0.34 + wetness * 0.28 + uRain * 0.12);
                    }

                    if (cFwd < -1.2 && cFwd > -24.0) {
                        float back = -cFwd - 1.2;
                        float sw = 0.48 + back * 0.055;
                        float stL = (cLat + 0.72) / sw;
                        float stR = (cLat - 0.72) / sw;
                        float streakL = exp(-(stL * stL));
                        float streakR = exp(-(stR * stR));
                        float bFall = exp(-back * 0.16);
                        float ripW = 0.76 + 0.24 * sin(back * 2.8 - uTime * 8.0);
                        float brk = 1.0 + uBrakeBoost * 1.45;
                        col += vec3(0.95, 0.08, 0.16) * (streakL + streakR) * bFall * ripW * (0.28 + wetness * 0.72) * 0.68 * brk;
                    }
                }

                // Volumetric ground fog & drifting mist waves
                float fogDist = mix(300.0, 238.0 - uRain * 50.0, step(1.0, uQuality));
                float mistWave = 0.78 + 0.22 * sin(wx * 0.03 + uTime * 0.26) * cos(wz * 0.026 - uTime * 0.18);
                float gFogR = dist / fogDist;
                float fog = clamp((1.0 - exp(-(gFogR * gFogR))) * mistWave, 0.0, 0.88);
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
                float soft = smoothstep(0.62, 1.05, lum);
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

                vec3 bloom = texture2D(uBloom, vUv).rgb;
                vec3 col = scene + bloom * uBloomStrength;

                float vig = 1.0 - smoothstep(0.52, 1.04, edge) * (0.22 + uRain * 0.06);
                col *= vig;
                col = aces(col * 1.18);
                gl_FragColor = vec4(col, 1.0);
            }
        """
    }
}
