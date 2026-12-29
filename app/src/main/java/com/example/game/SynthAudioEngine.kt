package com.example.game

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/**
 * Zero-asset procedural PCM synthesizer (pure code, zero sound files!).
 *
 * Synthesizes 5 continuous layered channels + impacts:
 *   1. Engine harmonic stack whose pitch rises smoothly with speed, RPM & car voice
 *   2. Drift tire noise / wet skid hiss modulated by lateral slip
 *   3. Rain patter scaling from gentle mist drizzle to monsoon storm
 *   4. Passing traffic Doppler whoosh triggered as cars fly past
 *   5. Low distant neon city hum (subtle 55 Hz / 82.5 Hz skyline drone)
 *   + Nitro jet whoosh and wall-scrape impact thud.
 */
class SynthAudioEngine {
    @Volatile var muted: Boolean = false
    @Volatile private var running = false
    @Volatile private var rpmNorm = 0.08f
    @Volatile private var speedNorm = 0f
    @Volatile private var throttle = 0f
    @Volatile private var slipNorm = 0f
    @Volatile private var nitroActive = false
    @Volatile private var impactPulse = 0f
    @Volatile private var rainLevel = 0.55f
    @Volatile private var carPitchMult = 1.0f
    @Volatile private var trafficWhoosh = 0f
    @Volatile private var trafficDoppler = 0f
    @Volatile private var menuIdle = true

    private var thread: Thread? = null

    /** Pure DSP block synthesizer state (extracted for unit testing with zero hardware). */
    class DspState(val sampleRate: Int = 22050) {
        var phase1 = 0.0
        var phase2 = 0.0
        var humPhase1 = 0.0
        var humPhase2 = 0.0
        var rainLp = 0.0
        var skidLp = 0.0
        var trafficLp = 0.0
        var trafficHp = 0.0
        val rng = Random(7)
    }

    fun updateTelemetry(
        rpm: Float,
        throttleIn: Float,
        driftSlip: Float,
        nitro: Boolean,
        rainIntensity: Float = 0.55f,
        speedMs: Float = 0f,
        trafficProx: Float = 0f,
        trafficDopplerShift: Float = 0f,
        enginePitchMultiplier: Float = 1.0f,
        isInMenu: Boolean = false,
    ) {
        rpmNorm = rpm.coerceIn(0f, 1.15f)
        throttle = throttleIn.coerceIn(0f, 1f)
        slipNorm = driftSlip.coerceIn(0f, 1f)
        nitroActive = nitro
        rainLevel = rainIntensity.coerceIn(0.15f, 1f)
        speedNorm = (speedMs / 80f).coerceIn(0f, 1.2f)
        trafficWhoosh = trafficProx.coerceIn(0f, 1f)
        trafficDoppler = trafficDopplerShift.coerceIn(-1f, 1f)
        carPitchMult = enginePitchMultiplier.coerceIn(0.7f, 1.4f)
        menuIdle = isInMenu
    }

    fun triggerImpact(strength: Float) {
        impactPulse = strength.coerceIn(0f, 1f)
    }

    /** Synthesize one PCM16 block into [out] purely from code parameters. */
    fun synthesizeBlock(
        out: ShortArray,
        state: DspState,
        rpm: Float,
        speedFraction: Float,
        throttleIn: Float,
        slip: Float,
        rain: Float,
        trafficProx: Float,
        doppler: Float,
        nitro: Boolean,
        impact: Float,
        pitchMult: Float = 1.0f,
        inMenu: Boolean = false,
    ) {
        val invSr = 1.0 / state.sampleRate
        val r = rpm.coerceIn(0f, 1.2f).toDouble()
        val sp = speedFraction.coerceIn(0f, 1.2f).toDouble()
        val th = throttleIn.coerceIn(0f, 1f).toDouble()
        val sl = slip.coerceIn(0f, 1f).toDouble()
        val nOn = if (nitro) 1.0 else 0.0
        val rainClamped = rain.coerceIn(0f, 1f).toDouble()
        val rainGain = if (rainClamped <= 0.001) 0.0 else 0.015 + rainClamped * 0.105
        val tw = trafficProx.coerceIn(0f, 1f).toDouble()
        var imp = impact.coerceIn(0f, 1f).toDouble()

        // Engine rises continuously with BOTH speed and gear RPM so acceleration climbs cleanly!
        val engineBaseHz = (46.0 + r * 112.0 + sp * 96.0 + nOn * 42.0) * pitchMult.toDouble()
        val step1 = engineBaseHz * invSr
        val step2 = engineBaseHz * 1.995 * invSr
        val engGain = if (inMenu) 0.055 else (0.14 + th * 0.22 + r * 0.16)

        // Low distant neon city hum (55 Hz fundamental + 82.5 Hz fifth harmonic)
        val humStep1 = 55.0 * invSr
        val humStep2 = 82.5 * invSr

        // Passing traffic band-pass center drops in frequency with Doppler shift!
        val trLpAlpha = (0.09 + 0.16 * (doppler.toDouble() * 0.5 + 0.5)).coerceIn(0.04, 0.35)

        for (i in out.indices) {
            state.phase1 = (state.phase1 + step1) % 1.0
            state.phase2 = (state.phase2 + step2) % 1.0
            val saw1 = state.phase1 * 2.0 - 1.0
            val tri2 = if (state.phase2 < 0.5) state.phase2 * 4.0 - 1.0 else 3.0 - state.phase2 * 4.0
            val sub = sin(state.phase1 * 2.0 * PI)
            val engine = (saw1 * 0.24 + tri2 * 0.14 + sub * 0.36) * engGain

            // Subtle breathing low city hum
            state.humPhase1 = (state.humPhase1 + humStep1) % 1.0
            state.humPhase2 = (state.humPhase2 + humStep2) % 1.0
            val cityHum = (sin(state.humPhase1 * 2.0 * PI) * 0.65 + sin(state.humPhase2 * 2.0 * PI) * 0.35) * 0.062

            // Shared noise source
            val white = state.rng.nextDouble() * 2.0 - 1.0

            // Filtered rain patter (light drizzle -> heavy storm)
            state.rainLp += (white - state.rainLp) * (0.10 + rainClamped * 0.09)
            val rainSfx = state.rainLp * rainGain

            // Drift tire noise / wet road scrub + subtle screech harmonic
            state.skidLp += (white - state.skidLp) * 0.38
            val skidBand = white - state.skidLp
            val squeal = sin(state.phase2 * 2.0 * PI * 4.2) * 0.25
            val tireNoise = (skidBand * 0.85 + squeal) * sl * 0.28

            // Passing traffic Doppler whoosh
            state.trafficLp += (white - state.trafficLp) * trLpAlpha
            state.trafficHp += (state.trafficLp - state.trafficHp) * 0.03
            val trafficSfx = (state.trafficLp - state.trafficHp) * tw * 0.42

            // Nitro jet whoosh
            val nitroSfx = white * nOn * 0.12

            // Wall scrape low thud
            val thud = sin(state.phase1 * PI) * imp * 0.52
            imp *= 0.992

            val mix = tanh((engine + cityHum + rainSfx + tireNoise + trafficSfx + nitroSfx + thud) * 1.25)
            out[i] = (mix * 16500.0).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    fun start() {
        if (running) return
        running = true
        thread = Thread({
            val sampleRate = 22050
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(2048)

            val track = try {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            } catch (_: Exception) {
                running = false
                return@Thread
            }

            try {
                track.play()
                val buf = ShortArray(512)
                val dsp = DspState(sampleRate)
                while (running) {
                    if (muted) {
                        buf.fill(0)
                        track.write(buf, 0, buf.size)
                        Thread.sleep(16)
                        continue
                    }
                    val imp = impactPulse
                    impactPulse *= 0.72f
                    synthesizeBlock(
                        out = buf,
                        state = dsp,
                        rpm = rpmNorm,
                        speedFraction = speedNorm,
                        throttleIn = throttle,
                        slip = slipNorm,
                        rain = rainLevel,
                        trafficProx = trafficWhoosh,
                        doppler = trafficDoppler,
                        nitro = nitroActive,
                        impact = imp,
                        pitchMult = carPitchMult,
                        inMenu = menuIdle,
                    )
                    track.write(buf, 0, buf.size)
                }
            } catch (_: Exception) {
            } finally {
                try {
                    track.stop()
                    track.release()
                } catch (_: Exception) {
                }
            }
        }, "NeonSynthAudio").also {
            it.isDaemon = true
            it.start()
        }
    }

    fun stop() {
        running = false
        thread = null
    }
}
