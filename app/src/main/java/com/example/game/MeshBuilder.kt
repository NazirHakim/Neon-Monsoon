package com.example.game

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Interleaved vertex layout (10 floats = 40 bytes per vertex):
 *   x, y, z,  nx, ny, nz,  r, g, b,  emissive
 */
class GlMesh(val vertexBuffer: FloatBuffer, val vertexCount: Int)

class GeometryBatch(initialFloats: Int = 65536) {
    private var data = FloatArray(initialFloats)
    var floatCount = 0
        private set

    private fun ensure(extra: Int) {
        if (floatCount + extra > data.size) {
            val newSize = maxOf(data.size * 2, floatCount + extra + 1024)
            data = data.copyOf(newSize)
        }
    }

    fun addVertex(
        x: Float, y: Float, z: Float,
        nx: Float, ny: Float, nz: Float,
        r: Float, g: Float, b: Float,
        em: Float,
    ) {
        ensure(10)
        val i = floatCount
        data[i] = x; data[i + 1] = y; data[i + 2] = z
        data[i + 3] = nx; data[i + 4] = ny; data[i + 5] = nz
        data[i + 6] = r; data[i + 7] = g; data[i + 8] = b
        data[i + 9] = em
        floatCount = i + 10
    }

    fun addQuad(
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float,
        x3: Float, y3: Float, z3: Float,
        r: Float, g: Float, b: Float,
        em: Float = 0f,
    ) {
        val ux = x1 - x0; val uy = y1 - y0; val uz = z1 - z0
        val vx = x2 - x0; val vy = y2 - y0; val vz = z2 - z0
        var nx = uy * vz - uz * vy
        var ny = uz * vx - ux * vz
        var nz = ux * vy - uy * vx
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len > 1e-6f) { nx /= len; ny /= len; nz /= len } else { ny = 1f }
        addVertex(x0, y0, z0, nx, ny, nz, r, g, b, em)
        addVertex(x1, y1, z1, nx, ny, nz, r, g, b, em)
        addVertex(x2, y2, z2, nx, ny, nz, r, g, b, em)
        addVertex(x0, y0, z0, nx, ny, nz, r, g, b, em)
        addVertex(x2, y2, z2, nx, ny, nz, r, g, b, em)
        addVertex(x3, y3, z3, nx, ny, nz, r, g, b, em)
    }

    fun addBox(
        cx: Float, cy: Float, cz: Float,
        sx: Float, sy: Float, sz: Float,
        r: Float, g: Float, b: Float,
        em: Float = 0f,
        skipBottom: Boolean = false,
        skipTop: Boolean = false,
    ) {
        val hx = sx * 0.5f; val hy = sy * 0.5f; val hz = sz * 0.5f
        val x0 = cx - hx; val x1 = cx + hx
        val y0 = cy - hy; val y1 = cy + hy
        val z0 = cz - hz; val z1 = cz + hz
        addQuad(x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0, r, g, b, em) // -Z
        addQuad(x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, r, g, b, em) // +Z
        addQuad(x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, r, g, b, em) // -X
        addQuad(x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1, r, g, b, em) // +X
        if (!skipTop) addQuad(x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0, r, g, b, em)
        if (!skipBottom) addQuad(x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, r, g, b, em)
    }

    fun addWindowBand(
        cx: Float, baseY: Float, cz: Float,
        sx: Float, sy: Float, sz: Float,
        rows: Int, cols: Int,
        litR: Float, litG: Float, litB: Float,
        dimR: Float, dimG: Float, dimB: Float,
        seed: Int,
    ) {
        val yStep = sy / (rows + 0.6f)
        val wh = yStep * 0.52f
        val xStep = sx / (cols + 0.7f)
        val wwX = xStep * 0.62f
        val zStep = sz / (cols + 0.7f)
        val wwZ = zStep * 0.62f

        for (r in 0 until rows) {
            val wy = baseY + 0.35f * yStep + (r + 0.5f) * yStep
            for (c in 0 until cols) {
                val wx = cx - sx * 0.5f + 0.35f * xStep + (c + 0.5f) * xStep
                val litF = ((r * 73 + c * 151 + seed * 19) and 0xFF) % 10 < 6
                val litB2 = ((r * 59 + c * 131 + seed * 29) and 0xFF) % 10 < 6
                val zF = cz + sz * 0.5f + 0.08f
                val zB = cz - sz * 0.5f - 0.08f
                if (litF) addQuad(wx - wwX * 0.5f, wy - wh * 0.5f, zF, wx + wwX * 0.5f, wy - wh * 0.5f, zF, wx + wwX * 0.5f, wy + wh * 0.5f, zF, wx - wwX * 0.5f, wy + wh * 0.5f, zF, litR, litG, litB, 1.1f)
                else addQuad(wx - wwX * 0.5f, wy - wh * 0.5f, zF, wx + wwX * 0.5f, wy - wh * 0.5f, zF, wx + wwX * 0.5f, wy + wh * 0.5f, zF, wx - wwX * 0.5f, wy + wh * 0.5f, zF, dimR, dimG, dimB, 0f)
                if (litB2) addQuad(wx + wwX * 0.5f, wy - wh * 0.5f, zB, wx - wwX * 0.5f, wy - wh * 0.5f, zB, wx - wwX * 0.5f, wy + wh * 0.5f, zB, wx + wwX * 0.5f, wy + wh * 0.5f, zB, litR, litG, litB, 1.1f)
                else addQuad(wx + wwX * 0.5f, wy - wh * 0.5f, zB, wx - wwX * 0.5f, wy - wh * 0.5f, zB, wx - wwX * 0.5f, wy + wh * 0.5f, zB, wx + wwX * 0.5f, wy + wh * 0.5f, zB, dimR, dimG, dimB, 0f)

                val wz = cz - sz * 0.5f + 0.35f * zStep + (c + 0.5f) * zStep
                val litL = ((r * 83 + c * 97 + seed * 41) and 0xFF) % 10 < 6
                val litR2 = ((r * 67 + c * 113 + seed * 53) and 0xFF) % 10 < 6
                val xL = cx - sx * 0.5f - 0.08f
                val xR = cx + sx * 0.5f + 0.08f
                if (litL) addQuad(xL, wy - wh * 0.5f, wz - wwZ * 0.5f, xL, wy - wh * 0.5f, wz + wwZ * 0.5f, xL, wy + wh * 0.5f, wz + wwZ * 0.5f, xL, wy + wh * 0.5f, wz - wwZ * 0.5f, litR, litG, litB, 1.1f)
                if (litR2) addQuad(xR, wy - wh * 0.5f, wz + wwZ * 0.5f, xR, wy - wh * 0.5f, wz - wwZ * 0.5f, xR, wy + wh * 0.5f, wz - wwZ * 0.5f, xR, wy + wh * 0.5f, wz + wwZ * 0.5f, litR, litG, litB, 1.1f)
            }
        }
    }

    fun build(): GlMesh {
        val bb = ByteBuffer.allocateDirect(floatCount * 4).order(ByteOrder.nativeOrder())
        val fb = bb.asFloatBuffer()
        fb.put(data, 0, floatCount)
        fb.position(0)
        return GlMesh(fb, floatCount / 10)
    }
}

object CityAndCarMeshes {

    /** Builds the full 1,600m x 1,600m city (12 modular building pieces reused across ~220+ buildings) + bridge + waterfall + trees + lamps. */
    fun buildCityMesh(physics: PhysicsEngine): GlMesh {
        val g = GeometryBatch(262144)
        val rng = Random(42)

        // 1. Cable-stayed Neon Bay Bridge spanning z = -360..-180 along x = 0 & east bridge x = 400
        addCableBridge(g, CityLayout.BRIDGE_X, heroPylons = true)
        addCableBridge(g, CityLayout.BRIDGE2_X, heroPylons = false)

        // 2. Iconic 32 m Cascading Neon Waterfall Park at (-82, 0, 145)
        addWaterfallPark(g)
        physics.addCollider(CityLayout.WATERFALL_X - 8f, CityLayout.WATERFALL_Z, 24f, 30f)

        // 3. Populate city blocks across all 3 districts using the 12 reusable building pieces!
        fun addBuildingStack(cx: Float, cz: Float, dist: String) {
            if (CityLayout.isWater(cx, cz) || CityLayout.isOnMainRoad(cx, cz) || CityLayout.isOnSideStreet(cx, cz)) return
            if (kotlin.math.abs(cx - CityLayout.WATERFALL_X) < 54f && kotlin.math.abs(cz - CityLayout.WATERFALL_Z) < 44f) return

            when (dist) {
                "GLASSCORE DOWNTOWN" -> {
                    // BP_01 GlassTowerBase
                    g.addBox(cx, 4f, cz, 22f, 8f, 22f, 0.04f, 0.06f, 0.12f, skipBottom = true)
                    g.addBox(cx, 2.5f, cz, 22.2f, 3.8f, 16f, 0.10f, 0.72f, 0.96f, em = 0.85f, skipBottom = true, skipTop = true)
                    g.addBox(cx, 2.5f, cz, 16f, 3.8f, 22.2f, 0.10f, 0.72f, 0.96f, em = 0.85f, skipBottom = true, skipTop = true)
                    g.addBox(cx, 5.4f, cz, 23.6f, 0.45f, 23.6f, 0.0f, 0.94f, 1.0f, em = 1.25f)
                    // BP_02 GlassTowerMid (2..4 stacks)
                    val floors = rng.nextInt(2, 5)
                    var y = 8f
                    for (f in 0 until floors) {
                        g.addBox(cx, y + 10f, cz, 18f, 20f, 18f, 0.035f, 0.055f, 0.105f, skipBottom = true)
                        g.addWindowBand(cx, y, cz, 18f, 20f, 18f, 4, 3, 0.35f, 0.88f, 1.0f, 0.02f, 0.05f, 0.10f, seed = cx.toInt() + cz.toInt() + f * 7)
                        y += 20f
                    }
                    // BP_03 GlassTowerCrown
                    g.addBox(cx, y + 5f, cz, 14.5f, 10f, 14.5f, 0.045f, 0.07f, 0.13f, skipBottom = true)
                    g.addBox(cx, y + 10.2f, cz, 15.2f, 0.55f, 15.2f, 0.0f, 0.94f, 1.0f, em = 1.55f)
                    g.addBox(cx, y + 17.5f, cz, 0.6f, 13f, 0.6f, 0.22f, 0.28f, 0.36f)
                    g.addBox(cx, y + 24.4f, cz, 1.4f, 1.4f, 1.4f, 1.0f, 0.18f, 0.32f, em = 1.9f)
                    physics.addCollider(cx, cz, 11.2f, 11.2f)
                }
                "LANTERN MARKET" -> {
                    // BP_05 MarketShopGround
                    g.addBox(cx, 3f, cz, 16f, 6f, 14f, 0.07f, 0.05f, 0.07f, skipBottom = true)
                    g.addBox(cx, 2.2f, cz, 12.6f, 3.2f, 14.2f, 1.0f, 0.58f, 0.18f, em = 0.9f, skipBottom = true, skipTop = true)
                    g.addBox(cx, 2.2f, cz, 16.2f, 3.2f, 10.6f, 1.0f, 0.22f, 0.56f, em = 0.9f, skipBottom = true, skipTop = true)
                    g.addBox(cx, 4.4f, cz, 17.6f, 0.45f, 15.8f, 1.0f, 0.20f, 0.54f, em = 1.2f)
                    // BP_06 MarketMidUnit (1..3 stacks)
                    val floors = rng.nextInt(1, 4)
                    var y = 6f
                    for (f in 0 until floors) {
                        g.addBox(cx, y + 6f, cz, 15f, 12f, 13f, 0.08f, 0.055f, 0.085f, skipBottom = true)
                        g.addWindowBand(cx, y, cz, 15f, 12f, 13f, 3, 3, 1.0f, 0.68f, 0.25f, 0.04f, 0.03f, 0.06f, seed = cx.toInt() + f * 13)
                        y += 12f
                    }
                    // BP_07 MarketLanternRoof
                    g.addBox(cx, y + 1.0f, cz, 16.6f, 1.5f, 14.6f, 0.08f, 0.04f, 0.07f)
                    g.addBox(cx, y + 0.7f, cz, 17.0f, 0.3f, 15.0f, 1.0f, 0.68f, 0.12f, em = 1.4f)
                    for (lx in floatArrayOf(-7.8f, 7.8f)) {
                        for (lz in floatArrayOf(-6.8f, 6.8f)) {
                            g.addBox(cx + lx, y - 0.5f, cz + lz, 0.95f, 1.3f, 0.95f, 1.0f, 0.22f, 0.18f, em = 1.7f)
                        }
                    }
                    physics.addCollider(cx, cz, 8.2f, 7.2f)
                }
                else -> {
                    // Harbor Docks: BP_09 Containers, BP_10 Warehouse, BP_12 Fuel Silo
                    val pick = rng.nextFloat()
                    if (pick < 0.38f) {
                        val h = rng.nextInt(2, 5)
                        for (k in 0 until h) {
                            g.addBox(cx, k * 3.8f + 1.9f, cz, 12.2f, 3.6f, 4.4f, 0.07f, 0.32f, 0.24f, skipBottom = true)
                            g.addBox(cx, k * 3.8f + 3.5f, cz + 2.25f, 11.8f, 0.22f, 0.12f, 0.0f, 0.94f, 0.50f, em = 1.0f)
                        }
                        physics.addCollider(cx, cz, 6.4f, 2.5f)
                    } else if (pick < 0.72f) {
                        g.addBox(cx, 5.5f, cz, 26f, 11f, 18f, 0.06f, 0.08f, 0.10f, skipBottom = true)
                        g.addBox(cx, 9.6f, cz + 9.1f, 24f, 0.55f, 0.18f, 0.0f, 0.92f, 0.50f, em = 1.3f)
                        g.addBox(cx, 3.0f, cz + 9.1f, 6f, 5.5f, 0.16f, 1.0f, 0.58f, 0.08f, em = 0.75f, skipBottom = true)
                        physics.addCollider(cx, cz, 13.2f, 9.2f)
                    } else {
                        g.addBox(cx, 7.5f, cz, 11.5f, 15f, 11.5f, 0.13f, 0.16f, 0.20f, skipBottom = true)
                        g.addBox(cx, 13.8f, cz, 12.1f, 0.65f, 12.1f, 1.0f, 0.58f, 0.08f, em = 1.45f)
                        physics.addCollider(cx, cz, 6.0f, 6.0f)
                    }
                }
            }
        }

        // Grid blocks
        for (bx in -580..580 step 56) {
            for (bz in -620..620 step 56) {
                val fx = bx.toFloat(); val fz = bz.toFloat()
                if (CityLayout.MAIN_X.any { kotlin.math.abs(fx - it) < 31f }) continue
                if (CityLayout.MAIN_Z.any { kotlin.math.abs(fz - it) < 31f }) continue
                if (fz > CityLayout.CANAL_Z_NORTH && CityLayout.SIDE_X.any { kotlin.math.abs(fx - it) < 17f }) continue
                if (fz > CityLayout.CANAL_Z_NORTH && CityLayout.SIDE_Z.any { kotlin.math.abs(fz - it) < 17f }) continue
                addBuildingStack(fx, fz, CityLayout.districtOf(fx, fz))
            }
        }

        // Hero avenue framing towers right along central boulevard x=0 & Lantern boulevard x=400
        for (z in floatArrayOf(-50f, 20f, 120f, 185f, 315f, 455f)) {
            if (kotlin.math.abs(z - CityLayout.WATERFALL_Z) > 55f) {
                addBuildingStack(-38f, z, "GLASSCORE DOWNTOWN")
            }
            addBuildingStack(34f, z, "LANTERN MARKET")
            addBuildingStack(366f, z, "LANTERN MARKET")
            addBuildingStack(434f, z, "LANTERN MARKET")
        }

        // BP_04 Skybridges spanning Glasscore side street x=-200
        for (z in floatArrayOf(-20f, 155f, 330f)) {
            g.addBox(-200f, 30f, z, 32f, 4.2f, 5.4f, 0.05f, 0.09f, 0.16f)
            g.addBox(-200f, 30.2f, z, 31.6f, 2.0f, 5.6f, 0.10f, 0.85f, 1.0f, em = 1.05f, skipBottom = true, skipTop = true)
        }

        // BP_08 Overhead Lantern Street Arches across central x=0 (east border) & Lantern boulevard x=400
        for (z in floatArrayOf(-30f, 45f, 130f, 310f, 465f)) {
            addLanternArch(g, 400f, z)
        }
        for (z in floatArrayOf(15f, 160f, 325f)) {
            addLanternArch(g, 200f, z)
        }

        // BP_11 Harbor Gantry Cranes framing the canal view right from the bridge
        for (cx in floatArrayOf(-290f, -135f, 135f, 290f)) {
            addGantryCrane(g, cx, CityLayout.CANAL_Z_SOUTH - 14f)
        }

        // Streetlights lining all 3 main vertical boulevards
        for (mx in CityLayout.MAIN_X) {
            for (z in -620..640 step 56) {
                if (CityLayout.MAIN_Z.any { kotlin.math.abs(z - it) < 22f }) continue
                if (CityLayout.isWater(mx, z.toFloat()) && !CityLayout.isOnBridgeDeck(mx, z.toFloat())) continue
                val y = CityLayout.bridgeDeckY(mx, z.toFloat())
                // Left lamp
                g.addBox(mx - 13.8f, y + 4.4f, z.toFloat(), 0.28f, 8.8f, 0.28f, 0.14f, 0.17f, 0.24f, skipBottom = true)
                g.addBox(mx - 12.2f, y + 8.7f, z.toFloat(), 3.2f, 0.24f, 0.28f, 0.16f, 0.20f, 0.28f)
                g.addBox(mx - 10.9f, y + 8.45f, z.toFloat(), 1.35f, 0.22f, 0.56f, 0.85f, 0.96f, 1.0f, em = 1.9f)
                // Right lamp
                g.addBox(mx + 13.8f, y + 4.4f, z.toFloat(), 0.28f, 8.8f, 0.28f, 0.14f, 0.17f, 0.24f, skipBottom = true)
                g.addBox(mx + 12.2f, y + 8.7f, z.toFloat(), 3.2f, 0.24f, 0.28f, 0.16f, 0.20f, 0.28f)
                g.addBox(mx + 10.9f, y + 8.45f, z.toFloat(), 1.35f, 0.22f, 0.56f, 0.85f, 0.96f, 1.0f, em = 1.9f)
            }
        }

        // Boulevard Trees planted cleanly along sidewalks & Waterfall Plaza
        for (mx in CityLayout.MAIN_X) {
            for (z in -600..600 step 64) {
                if (CityLayout.isWater(mx, z.toFloat()) || z.toFloat() in CityLayout.CANAL_Z_SOUTH..CityLayout.CANAL_Z_NORTH) continue
                if (CityLayout.MAIN_Z.any { kotlin.math.abs(z - it) < 26f }) continue
                addTree(g, mx - 16.0f, z + 18f)
                addTree(g, mx + 16.0f, z + 18f)
            }
        }
        for (pair in arrayOf(-54f to 114f, -54f to 176f, -72f to 112f, -72f to 178f)) {
            addTree(g, pair.first, pair.second)
        }

        // Iconic Glowing Neon Shop Signboards flanking central avenue (high readability color blocks)
        val signCols = arrayOf(
            floatArrayOf(0.0f, 0.96f, 1.0f),
            floatArrayOf(1.0f, 0.22f, 0.56f),
            floatArrayOf(1.0f, 0.70f, 0.12f),
            floatArrayOf(0.0f, 0.96f, 0.52f),
        )
        for ((i, sz) in floatArrayOf(-45f, 22f, 118f, 188f, 315f, -430f, -555f).withIndex()) {
            val sc = signCols[i % signCols.size]
            g.addBox(-24f, 12.5f, sz, 1.2f, 3.6f, 12.5f, sc[0], sc[1], sc[2], em = 1.45f)
            val sc2 = signCols[(i + 1) % signCols.size]
            g.addBox(24f, 11.5f, sz + 8f, 1.2f, 3.4f, 12.5f, sc2[0], sc2[1], sc2[2], em = 1.45f)
        }

        return g.build()
    }

    private fun addLanternArch(g: GeometryBatch, cx: Float, cz: Float) {
        g.addBox(cx - 12f, 5.2f, cz, 0.55f, 10.4f, 0.55f, 0.08f, 0.08f, 0.11f, skipBottom = true)
        g.addBox(cx + 12f, 5.2f, cz, 0.55f, 10.4f, 0.55f, 0.08f, 0.08f, 0.11f, skipBottom = true)
        g.addBox(cx, 9.8f, cz, 24.4f, 0.45f, 0.45f, 0.10f, 0.09f, 0.12f)
        for (i in 0 until 7) {
            val lx = -8.4f + i * 2.8f
            val dip = (1f - (lx / 9f) * (lx / 9f)) * 1.1f
            if (i % 2 == 0) g.addBox(cx + lx, 9.1f - dip, cz, 0.78f, 1.1f, 0.78f, 1.0f, 0.22f, 0.48f, em = 1.85f)
            else g.addBox(cx + lx, 9.1f - dip, cz, 0.78f, 1.1f, 0.78f, 1.0f, 0.68f, 0.12f, em = 1.85f)
        }
    }

    private fun addGantryCrane(g: GeometryBatch, cx: Float, cz: Float) {
        for (lx in floatArrayOf(-8f, 8f)) {
            for (lz in floatArrayOf(-5.5f, 5.5f)) {
                g.addBox(cx + lx, 17f, cz + lz, 1.8f, 34f, 1.8f, 0.14f, 0.24f, 0.22f, skipBottom = true)
            }
        }
        g.addBox(cx, 32f, cz, 20f, 2.6f, 14f, 0.20f, 0.34f, 0.28f)
        g.addBox(cx, 26.5f, cz + 10f, 4.2f, 2.4f, 44f, 0.95f, 0.56f, 0.08f)
        g.addBox(cx, 38f, cz, 1.6f, 12f, 1.6f, 0.18f, 0.30f, 0.26f)
        g.addBox(cx, 44.6f, cz, 1.9f, 1.9f, 1.9f, 1.0f, 0.56f, 0.05f, em = 2.0f)
        g.addBox(cx, 26.6f, cz + 32.2f, 2.2f, 1.2f, 1.2f, 0.0f, 0.96f, 0.52f, em = 1.8f)
    }

    private fun addWaterfallPark(g: GeometryBatch) {
        val wx = CityLayout.WATERFALL_X; val wz = CityLayout.WATERFALL_Z
        g.addBox(wx - 12f, 16f, wz, 22f, 32f, 56f, 0.045f, 0.055f, 0.075f, skipBottom = true)
        g.addBox(wx - 2f, 10.5f, wz, 12f, 21f, 48f, 0.055f, 0.068f, 0.095f, skipBottom = true)
        for (i in 0 until 6) {
            val zs = wz - 17f + i * 6.8f
            val r = if (i % 2 == 0) 0.28f else 0.72f
            g.addBox(wx + 0.4f, 26f, zs, 1.2f, 11f, 5.2f, r, 0.96f, 1.0f, em = 1.55f)
            g.addBox(wx + 4.9f, 10.5f, zs, 1.3f, 20.5f, 5.4f, r, 0.96f, 1.0f, em = 1.65f)
        }
        g.addBox(wx + 18f, 0.35f, wz, 28f, 0.7f, 50f, 0.05f, 0.30f, 0.48f, em = 0.65f)
        g.addBox(wx + 7.2f, 0.95f, wz, 6f, 1.2f, 42f, 0.75f, 0.98f, 1.0f, em = 1.8f)
        g.addBox(wx + 32.2f, 1.35f, wz, 0.6f, 0.35f, 51f, 0.0f, 0.96f, 1.0f, em = 1.5f)
    }

    private fun addCableBridge(g: GeometryBatch, cx: Float, heroPylons: Boolean) {
        val segs = 22
        val hw = CityLayout.BRIDGE_HALF_W
        for (i in 0 until segs) {
            val z0 = CityLayout.CANAL_Z_SOUTH + (CityLayout.CANAL_Z_NORTH - CityLayout.CANAL_Z_SOUTH) * (i.toFloat() / segs)
            val z1 = CityLayout.CANAL_Z_SOUTH + (CityLayout.CANAL_Z_NORTH - CityLayout.CANAL_Z_SOUTH) * ((i + 1).toFloat() / segs)
            val y0 = CityLayout.bridgeDeckY(cx, z0)
            val y1 = CityLayout.bridgeDeckY(cx, z1)
            val midZ = (z0 + z1) * 0.5f
            val midY = (y0 + y1) * 0.5f
            val segLen = z1 - z0
            g.addQuad(cx - hw, y0 + 0.06f, z0, cx + hw, y0 + 0.06f, z0, cx + hw, y1 + 0.06f, z1, cx - hw, y1 + 0.06f, z1, 0.055f, 0.068f, 0.095f)
            // Amber centerline & dashed white lane dividers directly on sloped bridge deck
            g.addQuad(cx - 0.32f, midY + 0.14f, z0, cx + 0.32f, midY + 0.14f, z0, cx + 0.32f, midY + 0.14f, z1, cx - 0.32f, midY + 0.14f, z1, 1.0f, 0.68f, 0.10f, em = 0.55f)
            if (i % 2 == 0) {
                for (lx in floatArrayOf(-6f, 6f)) {
                    g.addQuad(cx + lx - 0.18f, midY + 0.14f, z0, cx + lx + 0.18f, midY + 0.14f, z0, cx + lx + 0.18f, midY + 0.14f, z1, cx + lx - 0.18f, midY + 0.14f, z1, 0.85f, 0.90f, 1.0f, em = 0.45f)
                }
            }
            // Girder tucked cleanly underneath deck
            g.addBox(cx, midY - 1.35f, midZ, hw * 2f + 1f, 1.5f, segLen + 0.25f, 0.06f, 0.08f, 0.12f)
            // Glowing edge rails
            for (rx in floatArrayOf(-hw - 0.35f, hw + 0.35f)) {
                g.addBox(cx + rx, midY + 0.68f, midZ, 0.55f, 1.25f, segLen + 0.2f, 0.09f, 0.12f, 0.18f)
                g.addBox(cx + rx, midY + 1.36f, midZ, 0.36f, 0.26f, segLen + 0.2f, 0.0f, 0.96f, 0.72f, em = 1.65f)
            }
        }
        if (heroPylons) {
            for (pz in floatArrayOf(-312f, -228f)) {
                val py = CityLayout.bridgeDeckY(cx, pz)
                g.addBox(cx, -3f, pz, hw * 2f + 6f, 18f, 10f, 0.08f, 0.10f, 0.14f)
                for (sx in floatArrayOf(-13f, 13f)) {
                    g.addBox(cx + sx, py + 23f, pz, 2.8f, 46f, 3.6f, 0.12f, 0.16f, 0.22f)
                    g.addBox(cx + sx, py + 25f, pz, 3.1f, 36f, 0.55f, 0.0f, 0.94f, 0.85f, em = 1.5f)
                    for (off in floatArrayOf(-42f, -28f, -16f, 16f, 28f, 42f)) {
                        val az = pz + off
                        val ay = CityLayout.bridgeDeckY(cx, az) + 1.2f
                        g.addQuad(cx + sx, py + 38f, pz - 0.2f, cx + sx, py + 38f, pz + 0.2f, cx + sx, ay, az + 0.2f, cx + sx, ay, az - 0.2f, 0.45f, 0.90f, 1.0f, em = 0.75f)
                    }
                }
                g.addBox(cx, py + 40f, pz, 28f, 2.8f, 3.4f, 0.14f, 0.18f, 0.25f)
                g.addBox(cx, py + 46.8f, pz, 2.0f, 2.0f, 2.0f, 1.0f, 0.20f, 0.38f, em = 2.0f)
            }
        }
    }

    private fun addTree(g: GeometryBatch, x: Float, z: Float) {
        g.addBox(x, 1.8f, z, 0.55f, 3.6f, 0.55f, 0.16f, 0.11f, 0.08f, skipBottom = true)
        g.addBox(x, 4.3f, z, 3.6f, 2.2f, 3.6f, 0.04f, 0.26f, 0.18f)
        g.addBox(x, 5.9f, z, 2.5f, 1.8f, 2.5f, 0.05f, 0.36f, 0.24f)
        g.addBox(x, 7.1f, z, 1.3f, 1.1f, 1.3f, 0.06f, 0.44f, 0.30f)
    }

    /** Sculpted sports car exterior + cockpit shell parameterized by the selected [CarSpec]. */
    fun buildPlayerCarBody(car: CarSpec = CarSpec.KAZE_GTX): GlMesh {
        val g = GeometryBatch(16384)
        val br = car.bodyR; val bg = car.bodyG; val bb = car.bodyB
        val ar = car.accentR; val ag = car.accentG; val ab = car.accentB

        // Lower wide chassis & sculpted flanks
        g.addBox(0f, 0.34f, 0f, 1.98f, 0.36f, 4.44f, br * 0.90f, bg * 0.90f, bb * 0.90f)
        // Front low hood sloping forward
        g.addBox(0f, 0.54f, 1.48f, 1.84f, 0.24f, 1.42f, br, bg, bb)
        // Center carbon hood vent
        g.addBox(0f, 0.67f, 1.56f, 0.50f, 0.03f, 0.36f, 0.025f, 0.03f, 0.04f)
        // Muscular rear haunches & fastback deck
        g.addBox(0f, 0.64f, -1.46f, 2.04f, 0.36f, 1.44f, br, bg, bb)
        // Side doors leaving cockpit open for Interior / Cockpit camera
        g.addBox(-0.92f, 0.56f, 0.05f, 0.16f, 0.42f, 1.72f, br * 0.92f, bg * 0.92f, bb * 0.92f)
        g.addBox(0.92f, 0.56f, 0.05f, 0.16f, 0.42f, 1.72f, br * 0.92f, bg * 0.92f, bb * 0.92f)
        // Carbon front splitter + glowing accent leading pinstripe
        g.addBox(0f, 0.13f, 2.24f, 2.04f, 0.05f, 0.24f, 0.03f, 0.035f, 0.045f)
        g.addBox(0f, 0.13f, 2.36f, 1.98f, 0.035f, 0.04f, ar, ag, ab, em = 1.6f)
        // Carbon side skirts + glowing rocker strips
        for (s in floatArrayOf(-1f, 1f)) {
            g.addBox(s * 0.99f, 0.14f, 0.0f, 0.08f, 0.05f, 1.88f, 0.03f, 0.035f, 0.045f)
            g.addBox(s * 1.035f, 0.155f, 0.0f, 0.02f, 0.035f, 1.68f, ar, ag, ab, em = 1.45f)
            g.addBox(s * 1.01f, 0.48f, -0.72f, 0.04f, 0.36f, 0.06f, ar, ag, ab, em = 1.25f)
        }
        // Roof panel & swept A/C pillars (clear open windshield & side windows!)
        g.addBox(0f, 1.135f, -0.18f, 1.14f, 0.045f, 1.02f, br * 0.88f, bg * 0.88f, bb * 0.88f)
        for (s in floatArrayOf(-1f, 1f)) {
            g.addQuad(s * 0.72f, 0.75f, 0.90f, s * 0.64f, 0.75f, 0.90f, s * 0.54f, 1.13f, 0.30f, s * 0.61f, 1.13f, 0.30f, br, bg, bb)
            g.addQuad(s * 0.60f, 1.13f, -0.66f, s * 0.52f, 1.13f, -0.66f, s * 0.68f, 0.80f, -1.55f, s * 0.80f, 0.80f, -1.55f, br, bg, bb)
            g.addBox(s * 1.08f, 0.82f, 0.56f, 0.18f, 0.09f, 0.12f, br, bg, bb)
            g.addBox(s * 1.08f, 0.82f, 0.495f, 0.14f, 0.065f, 0.015f, 0.80f, 0.90f, 1.0f, em = 0.25f)
            g.addBox(s * 1.09f, 0.825f, 0.625f, 0.15f, 0.02f, 0.015f, ar, ag, ab, em = 1.6f)
        }
        // Floating twin-strut GT rear wing + flush endplates
        g.addBox(0f, 1.03f, -2.08f, 1.88f, 0.045f, 0.28f, 0.03f, 0.035f, 0.045f)
        for (s in floatArrayOf(-1f, 1f)) {
            g.addBox(s * 0.32f, 0.90f, -2.04f, 0.04f, 0.26f, 0.16f, 0.03f, 0.035f, 0.045f)
            g.addBox(s * 0.95f, 1.04f, -2.08f, 0.025f, 0.18f, 0.34f, br, bg, bb)
            g.addBox(s * 0.965f, 1.04f, -2.24f, 0.015f, 0.15f, 0.025f, ar, ag, ab, em = 1.55f)
        }
        // Split glowing DRL blades & twin white LED headlight projectors
        for (s in floatArrayOf(-1f, 1f)) {
            g.addBox(s * 0.64f, 0.50f, 2.23f, 0.44f, 0.028f, 0.04f, ar, ag, ab, em = 2.0f)
            g.addBox(s * 0.64f, 0.45f, 2.23f, 0.36f, 0.038f, 0.04f, 0.96f, 0.98f, 1.0f, em = 2.2f)
        }
        // Full-width glowing crimson rear taillight bar + diffuser & quad exhausts
        g.addBox(0f, 0.62f, -2.23f, 1.82f, 0.065f, 0.05f, 1.0f, 0.08f, 0.20f, em = 2.2f)
        g.addBox(0f, 0.22f, -2.22f, 0.05f, 0.13f, 0.03f, 1.0f, 0.08f, 0.20f, em = 2.0f)
        for (ex in floatArrayOf(-0.52f, -0.40f, 0.40f, 0.52f)) {
            g.addBox(ex, 0.30f, -2.22f, 0.09f, 0.07f, 0.12f, 0.16f, 0.35f, 0.85f, em = 0.8f)
        }
        for (fx in floatArrayOf(-0.56f, -0.34f, -0.16f, 0.16f, 0.34f, 0.56f)) {
            g.addBox(fx, 0.19f, -2.14f, 0.03f, 0.14f, 0.22f, 0.025f, 0.03f, 0.04f)
        }

        // Full Cockpit Interior (visible from outside & detailed for Inside camera!)
        val dx = -0.385f
        g.addBox(0f, 0.20f, 0.0f, 1.52f, 0.06f, 1.66f, 0.03f, 0.035f, 0.045f)
        g.addBox(0f, 0.54f, -0.78f, 1.52f, 0.66f, 0.08f, 0.03f, 0.035f, 0.045f)
        g.addBox(0f, 0.42f, 0.12f, 0.26f, 0.36f, 1.32f, 0.04f, 0.045f, 0.06f)
        g.addBox(0f, 0.72f, 0.44f, 0.29f, 0.18f, 0.03f, 0.03f, 0.035f, 0.045f)
        g.addBox(0f, 0.72f, 0.42f, 0.25f, 0.14f, 0.015f, ar * 0.6f, ag * 0.85f, ab, em = 1.25f)
        g.addBox(-0.04f, 0.75f, 0.408f, 0.10f, 0.018f, 0.01f, 1.0f, 0.55f, 0.10f, em = 1.6f)
        g.addBox(0f, 0.68f, 0.68f, 1.56f, 0.24f, 0.38f, 0.035f, 0.04f, 0.052f)
        g.addBox(dx, 0.82f, 0.52f, 0.38f, 0.05f, 0.20f, 0.03f, 0.035f, 0.045f)
        g.addBox(dx, 0.74f, 0.48f, 0.34f, 0.125f, 0.02f, 0.03f, 0.035f, 0.045f)
        g.addBox(dx, 0.74f, 0.466f, 0.30f, 0.095f, 0.012f, 0.08f, 0.86f, 1.0f, em = 1.35f)
        for (k in 0 until 8) {
            val gx = dx - 0.105f + k * 0.030f
            val gy = 0.768f + sin(k / 7.0 * PI).toFloat() * 0.012f
            if (k >= 6) g.addBox(gx, gy, 0.456f, 0.022f, 0.014f, 0.008f, 1.0f, 0.32f, 0.08f, em = 1.9f)
            else g.addBox(gx, gy, 0.456f, 0.022f, 0.012f, 0.008f, ar, ag, ab, em = 1.75f)
        }
        g.addBox(0.36f, 0.675f, 0.485f, 0.56f, 0.014f, 0.016f, ar, ag, ab, em = 1.5f)
        for (sx in floatArrayOf(dx, -dx)) {
            g.addBox(sx, 0.32f, -0.18f, 0.44f, 0.12f, 0.48f, 0.055f, 0.065f, 0.085f)
            g.addBox(sx, 0.60f, -0.44f, 0.44f, 0.52f, 0.12f, 0.055f, 0.065f, 0.085f)
            g.addBox(sx, 0.92f, -0.49f, 0.26f, 0.18f, 0.11f, 0.04f, 0.045f, 0.06f)
            g.addBox(sx - 0.19f, 0.60f, -0.37f, 0.02f, 0.44f, 0.02f, ar, ag, ab, em = 1.15f)
            g.addBox(sx + 0.19f, 0.60f, -0.37f, 0.02f, 0.44f, 0.02f, ar, ag, ab, em = 1.15f)
        }
        // Interior rearview mirror
        g.addBox(0f, 1.07f, 0.32f, 0.03f, 0.08f, 0.03f, 0.04f, 0.045f, 0.06f)
        g.addBox(0f, 1.02f, 0.29f, 0.22f, 0.055f, 0.025f, 0.04f, 0.045f, 0.06f)
        g.addBox(0f, 1.02f, 0.274f, 0.19f, 0.040f, 0.008f, 0.78f, 0.88f, 0.98f, em = 0.25f)
        return g.build()
    }

    /** Rotating flat-bottom steering wheel + driver's gloved hands gripping 9 and 3 o'clock! */
    fun buildSteeringWheelWithHands(): GlMesh {
        val g = GeometryBatch(4096)
        val segs = 28
        val rx = 0.168f
        val ry = 0.158f
        val tubeR = 0.021f
        for (i in 0 until segs) {
            val a0 = (2.0 * PI * i / segs).toFloat()
            val a1 = (2.0 * PI * (i + 1) / segs).toFloat()
            var x0 = cos(a0) * rx; var y0 = sin(a0) * ry
            var x1 = cos(a1) * rx; var y1 = sin(a1) * ry
            if (y0 < -0.118f) y0 = -0.118f
            if (y1 < -0.118f) y1 = -0.118f
            if (y0 > 0.142f) y0 = 0.142f
            if (y1 > 0.142f) y1 = 0.142f
            val isTop = y0 > 0.132f && absOf(x0) < 0.032f
            val r = if (isTop) 0.0f else 0.055f
            val gg = if (isTop) 0.95f else 0.065f
            val b = if (isTop) 1.0f else 0.082f
            val em = if (isTop) 1.65f else 0f
            g.addBox((x0 + x1) * 0.5f, (y0 + y1) * 0.5f, 0f,
                maxOf(tubeR * 1.9f, absOf(x1 - x0) + tubeR), maxOf(tubeR * 1.9f, absOf(y1 - y0) + tubeR), tubeR * 2.0f,
                r, gg, b, em)
        }
        // Three brushed aluminum spokes + clean center hub (no logo) + paddle shifters
        g.addBox(-0.085f, -0.01f, 0.005f, 0.11f, 0.028f, 0.018f, 0.58f, 0.64f, 0.72f)
        g.addBox(0.085f, -0.01f, 0.005f, 0.11f, 0.028f, 0.018f, 0.58f, 0.64f, 0.72f)
        g.addBox(0f, -0.065f, 0.005f, 0.04f, 0.095f, 0.018f, 0.58f, 0.64f, 0.72f)
        g.addBox(0f, -0.008f, -0.006f, 0.095f, 0.082f, 0.042f, 0.045f, 0.055f, 0.07f)
        g.addBox(0f, -0.008f, -0.030f, 0.050f, 0.008f, 0.008f, 0.0f, 0.94f, 1.0f, em = 1.55f)
        // Paddle shifters
        g.addBox(-0.108f, 0.025f, 0.04f, 0.026f, 0.085f, 0.012f, 0.64f, 0.70f, 0.78f)
        g.addBox(0.108f, 0.025f, 0.04f, 0.026f, 0.085f, 0.012f, 0.64f, 0.70f, 0.78f)

        // Driver's gloved hands gripping 9 o'clock & 3 o'clock + sleeves extending back toward shoulders!
        for (s in floatArrayOf(-1f, 1f)) {
            // Gloved palm & wrapped fingers around rim
            g.addBox(s * 0.168f, 0.006f, -0.014f, 0.062f, 0.082f, 0.066f, 0.09f, 0.105f, 0.14f)
            // Cyan knuckle accent seam on racing glove
            g.addBox(s * 0.172f, 0.012f, -0.050f, 0.048f, 0.014f, 0.012f, 0.0f, 0.88f, 1.0f, em = 1.1f)
            // Thumb tucked inside rim
            g.addBox(s * 0.132f, 0.028f, -0.024f, 0.036f, 0.026f, 0.032f, 0.10f, 0.115f, 0.15f)
            // Forearm / racing jacket sleeve angled back toward driver seat
            g.addBox(s * 0.21f, -0.055f, -0.145f, 0.072f, 0.068f, 0.25f, 0.06f, 0.075f, 0.105f)
        }
        return g.build()
    }

    /** Multi-part wheel with tire, concave metallic rim, 5 spokes, and glowing cyan center lock. */
    fun buildWheelMesh(radius: Float = 0.35f, width: Float = 0.29f): GlMesh {
        val g = GeometryBatch(4096)
        val segs = 20
        val rimR = radius * 0.68f
        val hw = width * 0.5f
        for (i in 0 until segs) {
            val a0 = (2.0 * PI * i / segs).toFloat()
            val a1 = (2.0 * PI * (i + 1) / segs).toFloat()
            val y0 = sin(a0) * radius; val z0 = cos(a0) * radius
            val y1 = sin(a1) * radius; val z1 = cos(a1) * radius
            val iy0 = sin(a0) * rimR; val iz0 = cos(a0) * rimR
            val iy1 = sin(a1) * rimR; val iz1 = cos(a1) * rimR
            // Outer tread
            g.addQuad(-hw, y0, z0, -hw, y1, z1, hw, y1, z1, hw, y0, z0, 0.028f, 0.030f, 0.036f)
            // Outer & inner sidewalls
            g.addQuad(hw, y0, z0, hw, y1, z1, hw, iy1, iz1, hw, iy0, iz0, 0.035f, 0.038f, 0.044f)
            g.addQuad(-hw, iy0, iz0, -hw, iy1, iz1, -hw, y1, z1, -hw, y0, z0, 0.035f, 0.038f, 0.044f)
        }
        // 5 metallic alloy spokes + center lock + cyan hub ring
        for (i in 0 until 5) {
            val a = (2.0 * PI * i / 5.0).toFloat()
            val sy = sin(a) * rimR * 0.52f
            val sz = cos(a) * rimR * 0.52f
            g.addBox(0f, sy, sz, width * 0.92f, 0.045f, 0.045f, 0.72f, 0.76f, 0.84f)
        }
        g.addBox(0f, 0f, 0f, width * 0.98f, rimR * 0.42f, rimR * 0.42f, 0.68f, 0.72f, 0.80f)
        g.addBox(0f, 0f, 0f, width * 1.03f, rimR * 0.22f, rimR * 0.22f, 0.0f, 0.94f, 1.0f, em = 1.4f)
        return g.build()
    }

    /** Shared traffic car mesh (white headlights +Z, crimson taillights -Z). */
    fun buildTrafficCarMesh(): GlMesh {
        val g = GeometryBatch(512)
        g.addBox(0f, 0.62f, 0f, 1.92f, 0.68f, 4.30f, 0.20f, 0.26f, 0.36f)
        g.addBox(0f, 1.14f, -0.22f, 1.56f, 0.50f, 2.15f, 0.06f, 0.11f, 0.18f)
        for (wx in floatArrayOf(-0.96f, 0.96f)) {
            for (wz in floatArrayOf(-1.32f, 1.32f)) {
                g.addBox(wx, 0.34f, wz, 0.28f, 0.68f, 0.68f, 0.03f, 0.03f, 0.04f)
            }
        }
        g.addBox(-0.62f, 0.64f, 2.18f, 0.48f, 0.16f, 0.08f, 0.95f, 0.98f, 1.0f, em = 2.1f)
        g.addBox(0.62f, 0.64f, 2.18f, 0.48f, 0.16f, 0.08f, 0.95f, 0.98f, 1.0f, em = 2.1f)
        g.addBox(0f, 0.70f, -2.18f, 1.62f, 0.16f, 0.08f, 1.0f, 0.10f, 0.22f, em = 2.2f)
        return g.build()
    }

    /** Shared pedestrian mesh with rainy-night glowing rim umbrella. */
    fun buildPedestrianMesh(): GlMesh {
        val g = GeometryBatch(512)
        g.addBox(-0.14f, 0.42f, 0f, 0.18f, 0.84f, 0.20f, 0.08f, 0.09f, 0.12f, skipBottom = true)
        g.addBox(0.14f, 0.42f, 0f, 0.18f, 0.84f, 0.20f, 0.08f, 0.09f, 0.12f, skipBottom = true)
        g.addBox(0f, 1.18f, 0f, 0.52f, 0.72f, 0.32f, 0.28f, 0.36f, 0.52f)
        g.addBox(0f, 1.72f, 0f, 0.30f, 0.30f, 0.30f, 0.76f, 0.64f, 0.56f)
        g.addBox(0f, 2.12f, 0f, 1.18f, 0.18f, 1.18f, 0.14f, 0.84f, 1.0f, em = 0.65f)
        return g.build()
    }

    /** Large ground plane quad for the custom analytical wet-road GLSL shader. */
    fun buildGroundQuad(): FloatBuffer {
        val s = CityLayout.WORLD_HALF
        val verts = floatArrayOf(
            -s, 0f, -s,
            s, 0f, -s,
            s, 0f, s,
            -s, 0f, -s,
            s, 0f, s,
            -s, 0f, s,
        )
        return ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(verts); position(0)
        }
    }

    private fun absOf(x: Float): Float = if (x < 0f) -x else x
}
