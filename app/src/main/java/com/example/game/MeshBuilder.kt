package com.example.game

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Material identifiers encoded per vertex for the GLES 2.0 surface pipeline. */
object MaterialId {
    const val CONCRETE = 0f   // matte concrete, asphalt, cliffs, masonry
    const val PAINT = 1f      // glossy clearcoat automotive paint
    const val METAL = 2f      // brushed steel, cranes, alloy rims, silos, poles
    const val GLASS = 3f      // windows, mirrors, tinted canopies
    const val FOLIAGE = 4f    // tree leaves with subtle backlit SSS
    const val EMISSIVE = 5f   // neon signs, lanterns, LEDs, headlights, taillights
    const val WATER = 6f      // waterfall curtain, pool, wet translucent spray
    const val FABRIC = 7f     // pedestrian clothing & translucent rain umbrellas
}

/**
 * Interleaved vertex layout (11 floats = 44 bytes per vertex):
 *   x, y, z,  nx, ny, nz,  r, g, b,  emissive,  matId
 */
class GlMesh(val vertexBuffer: FloatBuffer, val vertexCount: Int) {
    companion object {
        const val FLOATS_PER_VERTEX = 11
        const val STRIDE_BYTES = FLOATS_PER_VERTEX * 4
    }
}

class GeometryBatch(initialFloats: Int = 65536) {
    private var data = FloatArray(initialFloats)
    var floatCount = 0
        private set

    /** Active material applied to subsequent vertices unless overridden by emissive brightness. */
    var activeMaterial: Float = MaterialId.CONCRETE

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
        mat: Float = if (em > 0.38f && activeMaterial != MaterialId.WATER && activeMaterial != MaterialId.FABRIC && activeMaterial != MaterialId.GLASS) MaterialId.EMISSIVE else activeMaterial,
    ) {
        ensure(11)
        val i = floatCount
        data[i] = x; data[i + 1] = y; data[i + 2] = z
        data[i + 3] = nx; data[i + 4] = ny; data[i + 5] = nz
        data[i + 6] = r; data[i + 7] = g; data[i + 8] = b
        data[i + 9] = em
        data[i + 10] = mat
        floatCount = i + 11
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

    /** Tapered frustum/wedge box for sloped hoods, fastbacks, pitched roofs, crowns, and rocky cliffs. */
    fun addTaperedBox(
        cx: Float, y0: Float, cz: Float,
        botSx: Float, botSz: Float,
        topSx: Float, topSz: Float,
        height: Float,
        r: Float, g: Float, b: Float,
        em: Float = 0f,
        skipBottom: Boolean = false,
        skipTop: Boolean = false,
        topOffsetX: Float = 0f,
        topOffsetZ: Float = 0f,
    ) {
        val bx = botSx * 0.5f; val bz = botSz * 0.5f
        val tx = topSx * 0.5f; val tz = topSz * 0.5f
        val y1 = y0 + height
        val tcx = cx + topOffsetX; val tcz = cz + topOffsetZ

        val b0x = cx - bx; val b0z = cz - bz
        val b1x = cx + bx; val b1z = cz - bz
        val b2x = cx + bx; val b2z = cz + bz
        val b3x = cx - bx; val b3z = cz + bz

        val t0x = tcx - tx; val t0z = tcz - tz
        val t1x = tcx + tx; val t1z = tcz - tz
        val t2x = tcx + tx; val t2z = tcz + tz
        val t3x = tcx - tx; val t3z = tcz + tz

        addQuad(b0x, y0, b0z, t0x, y1, t0z, t1x, y1, t1z, b1x, y0, b1z, r, g, b, em) // -Z
        addQuad(b3x, y0, b3z, b2x, y0, b2z, t2x, y1, t2z, t3x, y1, t3z, r, g, b, em) // +Z
        addQuad(b0x, y0, b0z, b3x, y0, b3z, t3x, y1, t3z, t0x, y1, t0z, r, g, b, em) // -X
        addQuad(b1x, y0, b1z, t1x, y1, t1z, t2x, y1, t2z, b2x, y0, b2z, r, g, b, em) // +X
        if (!skipTop) addQuad(t0x, y1, t0z, t3x, y1, t3z, t2x, y1, t2z, t1x, y1, t1z, r, g, b, em)
        if (!skipBottom) addQuad(b0x, y0, b0z, b1x, y0, b1z, b2x, y0, b2z, b3x, y0, b3z, r, g, b, em)
    }

    /** Multi-sided tapered prism/cone with smooth radial normals for trees, silos, lanterns, trunks & umbrellas. */
    fun addPrism(
        cx: Float, y0: Float, cz: Float,
        botR: Float, topR: Float,
        height: Float,
        sides: Int,
        r: Float, g: Float, b: Float,
        em: Float = 0f,
        skipBottom: Boolean = true,
        skipTop: Boolean = false,
    ) {
        val y1 = y0 + height
        val slopeY = (botR - topR) / height.coerceAtLeast(1e-4f)
        for (i in 0 until sides) {
            val a0 = (2.0 * PI * i / sides).toFloat()
            val a1 = (2.0 * PI * (i + 1) / sides).toFloat()
            val c0 = cos(a0); val s0 = sin(a0)
            val c1 = cos(a1); val s1 = sin(a1)

            val n0Len = sqrt(c0 * c0 + slopeY * slopeY + s0 * s0).coerceAtLeast(1e-4f)
            val n1Len = sqrt(c1 * c1 + slopeY * slopeY + s1 * s1).coerceAtLeast(1e-4f)
            val nx0 = c0 / n0Len; val ny0 = slopeY / n0Len; val nz0 = s0 / n0Len
            val nx1 = c1 / n1Len; val ny1 = slopeY / n1Len; val nz1 = s1 / n1Len

            val x0b = cx + c0 * botR; val z0b = cz + s0 * botR
            val x1b = cx + c1 * botR; val z1b = cz + s1 * botR
            val x0t = cx + c0 * topR; val z0t = cz + s0 * topR
            val x1t = cx + c1 * topR; val z1t = cz + s1 * topR

            if (topR > 0.005f) {
                addVertex(x0b, y0, z0b, nx0, ny0, nz0, r, g, b, em)
                addVertex(x0t, y1, z0t, nx0, ny0, nz0, r, g, b, em)
                addVertex(x1t, y1, z1t, nx1, ny1, nz1, r, g, b, em)
                addVertex(x0b, y0, z0b, nx0, ny0, nz0, r, g, b, em)
                addVertex(x1t, y1, z1t, nx1, ny1, nz1, r, g, b, em)
                addVertex(x1b, y0, z1b, nx1, ny1, nz1, r, g, b, em)
            } else {
                addVertex(x0b, y0, z0b, nx0, ny0, nz0, r, g, b, em)
                addVertex(cx, y1, cz, (nx0 + nx1) * 0.5f, 1f, (nz0 + nz1) * 0.5f, r, g, b, em)
                addVertex(x1b, y0, z1b, nx1, ny1, nz1, r, g, b, em)
            }
            if (!skipTop && topR > 0.005f) {
                addVertex(cx, y1, cz, 0f, 1f, 0f, r, g, b, em)
                addVertex(x0t, y1, z0t, 0f, 1f, 0f, r, g, b, em)
                addVertex(x1t, y1, z1t, 0f, 1f, 0f, r, g, b, em)
            }
            if (!skipBottom && botR > 0.005f) {
                addVertex(cx, y0, cz, 0f, -1f, 0f, r, g, b, em)
                addVertex(x1b, y0, z1b, 0f, -1f, 0f, r, g, b, em)
                addVertex(x0b, y0, z0b, 0f, -1f, 0f, r, g, b, em)
            }
        }
    }

    /** Lightweight angled rectangular beam between two 3D points (crane braces, gooseneck arms, struts). */
    fun addBeam(
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        halfW: Float,
        r: Float, g: Float, b: Float,
        em: Float = 0f,
    ) {
        val dx = x1 - x0; val dy = y1 - y0; val dz = z1 - z0
        val len = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-4f)
        val fx = dx / len; val fy = dy / len; val fz = dz / len
        // Pick stable orthogonal side axis
        var ux = 0f; var uy = 1f; var uz = 0f
        if (kotlin.math.abs(fy) > 0.9f) { ux = 1f; uy = 0f }
        var rx = fy * uz - fz * uy; var ry = fz * ux - fx * uz; var rz = fx * uy - fy * ux
        val rl = sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1e-4f)
        rx = rx / rl * halfW; ry = ry / rl * halfW; rz = rz / rl * halfW
        var vx = ry * fz - rz * fy; var vy = rz * fx - rx * fz; var vz = rx * fy - ry * fx
        val vl = sqrt(vx * vx + vy * vy + vz * vz).coerceAtLeast(1e-4f)
        vx = vx / vl * halfW; vy = vy / vl * halfW; vz = vz / vl * halfW

        addQuad(x0 - rx - vx, y0 - ry - vy, z0 - rz - vz, x1 - rx - vx, y1 - ry - vy, z1 - rz - vz, x1 + rx - vx, y1 + ry - vy, z1 + rz - vz, x0 + rx - vx, y0 + ry - vy, z0 + rz - vz, r, g, b, em)
        addQuad(x0 + rx + vx, y0 + ry + vy, z0 + rz + vz, x1 + rx + vx, y1 + ry + vy, z1 + rz + vz, x1 - rx + vx, y1 - ry + vy, z1 - rz + vz, x0 - rx + vx, y0 - ry + vy, z0 - rz + vz, r, g, b, em)
        addQuad(x0 + rx - vx, y0 + ry - vy, z0 + rz - vz, x1 + rx - vx, y1 + ry - vy, z1 + rz - vz, x1 + rx + vx, y1 + ry + vy, z1 + rz + vz, x0 + rx + vx, y0 + ry + vy, z0 + rz + vz, r, g, b, em)
        addQuad(x0 - rx + vx, y0 - ry + vy, z0 - rz + vz, x1 - rx + vx, y1 - ry + vy, z1 - rz + vz, x1 - rx - vx, y1 - ry - vy, z1 - rz - vz, x0 - rx - vx, y0 - ry - vy, z0 - rz - vz, r, g, b, em)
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
                val prevMat = activeMaterial
                activeMaterial = MaterialId.GLASS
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
                activeMaterial = prevMat
            }
        }
    }

    fun build(): GlMesh {
        val bb = ByteBuffer.allocateDirect(floatCount * 4).order(ByteOrder.nativeOrder())
        val fb = bb.asFloatBuffer()
        fb.put(data, 0, floatCount)
        fb.position(0)
        return GlMesh(fb, floatCount / GlMesh.FLOATS_PER_VERTEX)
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
                    g.activeMaterial = MaterialId.CONCRETE
                    // BP_01 GlassTowerBase
                    g.addBox(cx, 4f, cz, 22f, 8f, 22f, 0.04f, 0.06f, 0.12f, skipBottom = true)
                    g.activeMaterial = MaterialId.GLASS
                    g.addBox(cx, 2.5f, cz, 22.2f, 3.8f, 16f, 0.10f, 0.72f, 0.96f, em = 0.85f, skipBottom = true, skipTop = true)
                    g.addBox(cx, 2.5f, cz, 16f, 3.8f, 22.2f, 0.10f, 0.72f, 0.96f, em = 0.85f, skipBottom = true, skipTop = true)
                    g.addBox(cx, 5.4f, cz, 23.6f, 0.45f, 23.6f, 0.0f, 0.94f, 1.0f, em = 1.25f)
                    // BP_02 GlassTowerMid (2..4 stacks)
                    val floors = rng.nextInt(2, 5)
                    var y = 8f
                    for (f in 0 until floors) {
                        g.activeMaterial = MaterialId.CONCRETE
                        g.addBox(cx, y + 10f, cz, 18f, 20f, 18f, 0.035f, 0.055f, 0.105f, skipBottom = true)
                        g.addWindowBand(cx, y, cz, 18f, 20f, 18f, 4, 3, 0.35f, 0.88f, 1.0f, 0.02f, 0.05f, 0.10f, seed = cx.toInt() + cz.toInt() + f * 7)
                        y += 20f
                    }
                    // BP_03 GlassTowerCrown (tapered setback penthouse crown + spire)
                    g.activeMaterial = MaterialId.GLASS
                    g.addTaperedBox(cx, y, cz, 16.5f, 16.5f, 12.2f, 12.2f, 11.5f, 0.045f, 0.07f, 0.135f, skipBottom = true)
                    g.addBox(cx, y + 11.8f, cz, 13.0f, 0.55f, 13.0f, 0.0f, 0.94f, 1.0f, em = 1.55f)
                    // Corner vertical architectural edge accents on mid-tower
                    g.activeMaterial = MaterialId.METAL
                    val accentH = y - 8f
                    for (sx in floatArrayOf(-9.15f, 9.15f)) {
                        for (sz in floatArrayOf(-9.15f, 9.15f)) {
                            g.addBox(cx + sx, 8f + accentH * 0.5f, cz + sz, 0.55f, accentH, 0.55f, 0.08f, 0.14f, 0.24f, skipBottom = true)
                        }
                    }
                    g.addPrism(cx, y + 12.0f, cz, 0.42f, 0.08f, 13.5f, 6, 0.24f, 0.30f, 0.40f)
                    g.addPrism(cx, y + 25.0f, cz, 0.72f, 0.72f, 1.2f, 6, 1.0f, 0.18f, 0.32f, em = 1.9f)
                    g.activeMaterial = MaterialId.CONCRETE
                    physics.addCollider(cx, cz, 11.2f, 11.2f)
                }
                "LANTERN MARKET" -> {
                    g.activeMaterial = MaterialId.CONCRETE
                    // BP_05 MarketShopGround
                    g.addBox(cx, 3f, cz, 16f, 6f, 14f, 0.07f, 0.05f, 0.07f, skipBottom = true)
                    g.activeMaterial = MaterialId.GLASS
                    g.addBox(cx, 2.2f, cz, 12.6f, 3.2f, 14.2f, 1.0f, 0.58f, 0.18f, em = 0.9f, skipBottom = true, skipTop = true)
                    g.addBox(cx, 2.2f, cz, 16.2f, 3.2f, 10.6f, 1.0f, 0.22f, 0.56f, em = 0.9f, skipBottom = true, skipTop = true)
                    // Sloped projecting shopfront awning canopy
                    g.activeMaterial = MaterialId.FABRIC
                    g.addTaperedBox(cx, 4.1f, cz, 18.6f, 16.6f, 16.2f, 14.2f, 1.15f, 0.10f, 0.05f, 0.09f, skipBottom = true)
                    g.activeMaterial = MaterialId.EMISSIVE
                    g.addBox(cx, 4.05f, cz, 18.4f, 0.28f, 16.4f, 1.0f, 0.20f, 0.54f, em = 1.25f)
                    // BP_06 MarketMidUnit (1..3 stacks)
                    val floors = rng.nextInt(1, 4)
                    var y = 6f
                    g.activeMaterial = MaterialId.CONCRETE
                    for (f in 0 until floors) {
                        g.addBox(cx, y + 6f, cz, 15f, 12f, 13f, 0.08f, 0.055f, 0.085f, skipBottom = true)
                        g.addWindowBand(cx, y, cz, 15f, 12f, 13f, 3, 3, 1.0f, 0.68f, 0.25f, 0.04f, 0.03f, 0.06f, seed = cx.toInt() + f * 13)
                        y += 12f
                    }
                    // BP_07 MarketLanternRoof (sloped tiled hip roof + octagonal glowing paper lanterns)
                    g.addTaperedBox(cx, y, cz, 17.8f, 15.8f, 11.2f, 9.2f, 2.9f, 0.09f, 0.045f, 0.075f, skipBottom = true)
                    g.addBox(cx, y + 0.18f, cz, 17.6f, 0.28f, 15.6f, 1.0f, 0.68f, 0.12f, em = 1.4f)
                    g.activeMaterial = MaterialId.FABRIC
                    for (lx in floatArrayOf(-8.0f, 8.0f)) {
                        for (lz in floatArrayOf(-7.0f, 7.0f)) {
                            g.addPrism(cx + lx, y - 1.35f, cz + lz, 0.44f, 0.56f, 0.72f, 6, 1.0f, 0.22f, 0.18f, em = 1.75f, skipBottom = false)
                            g.addPrism(cx + lx, y - 0.63f, cz + lz, 0.56f, 0.34f, 0.52f, 6, 1.0f, 0.42f, 0.18f, em = 1.8f, skipBottom = true)
                        }
                    }
                    g.activeMaterial = MaterialId.CONCRETE
                    physics.addCollider(cx, cz, 8.2f, 7.2f)
                }
                else -> {
                    // Harbor Docks: BP_09 Ribbed Containers, BP_10 Gabled Warehouse, BP_12 Domed Cylindrical Fuel Silo
                    val pick = rng.nextFloat()
                    g.activeMaterial = MaterialId.METAL
                    if (pick < 0.38f) {
                        val h = rng.nextInt(2, 5)
                        for (k in 0 until h) {
                            g.addBox(cx, k * 3.8f + 1.9f, cz, 12.2f, 3.6f, 4.4f, 0.07f, 0.32f, 0.24f, skipBottom = true)
                            // Corrugated steel container ribs
                            for (rx in floatArrayOf(-4.2f, -1.4f, 1.4f, 4.2f)) {
                                g.addBox(cx + rx, k * 3.8f + 1.9f, cz + 2.24f, 0.32f, 3.3f, 0.12f, 0.05f, 0.24f, 0.19f)
                            }
                            g.addBox(cx, k * 3.8f + 3.5f, cz + 2.26f, 11.8f, 0.22f, 0.12f, 0.0f, 0.94f, 0.50f, em = 1.0f)
                        }
                        physics.addCollider(cx, cz, 6.4f, 2.5f)
                    } else if (pick < 0.72f) {
                        g.activeMaterial = MaterialId.CONCRETE
                        g.addBox(cx, 5.2f, cz, 26f, 10.4f, 18f, 0.06f, 0.08f, 0.105f, skipBottom = true)
                        // Sloped industrial roof
                        g.activeMaterial = MaterialId.METAL
                        g.addTaperedBox(cx, 10.4f, cz, 26.8f, 18.8f, 25.0f, 6.0f, 2.6f, 0.08f, 0.11f, 0.14f, skipBottom = true)
                        g.addBox(cx, 9.6f, cz + 9.1f, 24f, 0.55f, 0.18f, 0.0f, 0.92f, 0.50f, em = 1.3f)
                        g.addBox(cx, 3.0f, cz + 9.1f, 6f, 5.5f, 0.16f, 1.0f, 0.58f, 0.08f, em = 0.75f, skipBottom = true)
                        physics.addCollider(cx, cz, 13.2f, 9.2f)
                    } else {
                        // Octagonal industrial fuel silo with domed cap & safety glow ring
                        g.addPrism(cx, 0f, cz, 5.8f, 5.8f, 13.5f, 10, 0.13f, 0.16f, 0.21f, skipBottom = true)
                        g.addPrism(cx, 13.5f, cz, 5.9f, 2.2f, 2.4f, 10, 0.16f, 0.20f, 0.25f, skipBottom = true)
                        g.addPrism(cx, 12.1f, cz, 6.02f, 6.02f, 0.65f, 10, 1.0f, 0.58f, 0.08f, em = 1.45f, skipBottom = true, skipTop = true)
                        physics.addCollider(cx, cz, 6.0f, 6.0f)
                    }
                    g.activeMaterial = MaterialId.CONCRETE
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
        g.activeMaterial = MaterialId.METAL
        for (mx in CityLayout.MAIN_X) {
            for (z in -620..640 step 56) {
                if (CityLayout.MAIN_Z.any { kotlin.math.abs(z - it) < 22f }) continue
                if (CityLayout.isWater(mx, z.toFloat()) && !CityLayout.isOnBridgeDeck(mx, z.toFloat())) continue
                val y = CityLayout.bridgeDeckY(mx, z.toFloat())
                // Left lamp: tapered pole + angled gooseneck arm + crisp LED hood
                g.addPrism(mx - 13.8f, y, z.toFloat(), 0.20f, 0.13f, 8.2f, 6, 0.14f, 0.18f, 0.26f, skipBottom = true)
                g.addBeam(mx - 13.8f, y + 8.0f, z.toFloat(), mx - 11.0f, y + 8.95f, z.toFloat(), 0.12f, 0.18f, 0.22f, 0.30f)
                g.addBox(mx - 10.9f, y + 8.75f, z.toFloat(), 1.35f, 0.20f, 0.58f, 0.85f, 0.96f, 1.0f, em = 1.9f)
                // Right lamp
                g.addPrism(mx + 13.8f, y, z.toFloat(), 0.20f, 0.13f, 8.2f, 6, 0.14f, 0.18f, 0.26f, skipBottom = true)
                g.addBeam(mx + 13.8f, y + 8.0f, z.toFloat(), mx + 11.0f, y + 8.95f, z.toFloat(), 0.12f, 0.18f, 0.22f, 0.30f)
                g.addBox(mx + 10.9f, y + 8.75f, z.toFloat(), 1.35f, 0.20f, 0.58f, 0.85f, 0.96f, 1.0f, em = 1.9f)
            }
        }
        g.activeMaterial = MaterialId.CONCRETE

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
        g.activeMaterial = MaterialId.CONCRETE
        g.addTaperedBox(cx - 12f, 0f, cz, 0.85f, 0.85f, 0.52f, 0.52f, 10.4f, 0.10f, 0.08f, 0.12f, skipBottom = true)
        g.addTaperedBox(cx + 12f, 0f, cz, 0.85f, 0.85f, 0.52f, 0.52f, 10.4f, 0.10f, 0.08f, 0.12f, skipBottom = true)
        g.addBox(cx, 10.0f, cz, 25.8f, 0.52f, 0.65f, 0.12f, 0.08f, 0.12f)
        g.addTaperedBox(cx, 10.25f, cz, 26.8f, 1.8f, 24.4f, 0.6f, 0.95f, 0.14f, 0.06f, 0.10f, skipBottom = true)
        g.activeMaterial = MaterialId.FABRIC
        for (i in 0 until 7) {
            val lx = -8.4f + i * 2.8f
            val dip = (1f - (lx / 9f) * (lx / 9f)) * 1.1f
            val lr = 1.0f
            val lg = if (i % 2 == 0) 0.22f else 0.68f
            val lb = if (i % 2 == 0) 0.48f else 0.12f
            g.addPrism(cx + lx, 8.55f - dip, cz, 0.34f, 0.48f, 0.62f, 6, lr, lg, lb, em = 1.85f, skipBottom = false)
            g.addPrism(cx + lx, 9.17f - dip, cz, 0.48f, 0.26f, 0.46f, 6, lr, lg, lb, em = 1.85f, skipBottom = true)
        }
        g.activeMaterial = MaterialId.CONCRETE
    }

    private fun addGantryCrane(g: GeometryBatch, cx: Float, cz: Float) {
        g.activeMaterial = MaterialId.METAL
        // Tapered angled steel legs + diagonal cross braces
        for (lx in floatArrayOf(-8f, 8f)) {
            g.addBeam(cx + lx, 0f, cz - 7.5f, cx + lx, 32f, cz - 3.2f, 0.85f, 0.14f, 0.24f, 0.22f)
            g.addBeam(cx + lx, 0f, cz + 7.5f, cx + lx, 32f, cz + 3.2f, 0.85f, 0.14f, 0.24f, 0.22f)
            g.addBeam(cx + lx, 14f, cz - 5.4f, cx + lx, 14f, cz + 5.4f, 0.48f, 0.16f, 0.28f, 0.25f)
            g.addBeam(cx + lx, 2f, cz - 7.0f, cx + lx, 14f, cz + 5.0f, 0.36f, 0.16f, 0.26f, 0.24f)
        }
        g.addBox(cx, 32f, cz, 20f, 2.4f, 10f, 0.20f, 0.34f, 0.28f)
        g.addBox(cx, 26.5f, cz + 10f, 3.8f, 2.2f, 44f, 0.95f, 0.56f, 0.08f)
        g.addTaperedBox(cx, 33.2f, cz, 3.2f, 3.2f, 1.0f, 1.0f, 11.2f, 0.18f, 0.30f, 0.26f, skipBottom = true)
        g.addBeam(cx, 44.0f, cz, cx, 27.6f, cz + 31.0f, 0.26f, 0.28f, 0.36f, 0.40f)
        g.addBeam(cx, 44.0f, cz, cx, 27.6f, cz - 10.5f, 0.26f, 0.28f, 0.36f, 0.40f)
        g.addPrism(cx, 44.2f, cz, 0.95f, 0.95f, 1.4f, 6, 1.0f, 0.56f, 0.05f, em = 2.0f)
        g.addBox(cx, 26.6f, cz + 32.2f, 2.2f, 1.2f, 1.2f, 0.0f, 0.96f, 0.52f, em = 1.8f)
        g.activeMaterial = MaterialId.CONCRETE
    }

    private fun addWaterfallPark(g: GeometryBatch) {
        val wx = CityLayout.WATERFALL_X; val wz = CityLayout.WATERFALL_Z
        g.activeMaterial = MaterialId.CONCRETE
        // Layered beveled rocky cliff terraces instead of sheer flat slabs
        g.addTaperedBox(wx - 12f, 0f, wz, 26f, 60f, 18f, 48f, 32f, 0.045f, 0.056f, 0.082f, skipBottom = true)
        g.addTaperedBox(wx - 2f, 0f, wz, 15f, 52f, 9f, 42f, 21f, 0.058f, 0.072f, 0.105f, skipBottom = true)
        g.activeMaterial = MaterialId.WATER
        for (i in 0 until 6) {
            val zs = wz - 17f + i * 6.8f
            val r = if (i % 2 == 0) 0.28f else 0.72f
            g.addBox(wx + 0.4f, 26f, zs, 1.2f, 11f, 5.2f, r, 0.96f, 1.0f, em = 1.55f)
            g.addBox(wx + 4.9f, 10.5f, zs, 1.3f, 20.5f, 5.4f, r, 0.96f, 1.0f, em = 1.65f)
        }
        g.addBox(wx + 18f, 0.35f, wz, 28f, 0.7f, 50f, 0.05f, 0.30f, 0.48f, em = 0.65f)
        g.addTaperedBox(wx + 7.2f, 0.35f, wz, 8.5f, 46f, 3.8f, 38f, 1.45f, 0.75f, 0.98f, 1.0f, em = 1.85f, skipBottom = true)
        g.activeMaterial = MaterialId.CONCRETE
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
            g.activeMaterial = MaterialId.CONCRETE
            g.addQuad(cx - hw, y0 + 0.06f, z0, cx + hw, y0 + 0.06f, z0, cx + hw, y1 + 0.06f, z1, cx - hw, y1 + 0.06f, z1, 0.055f, 0.068f, 0.095f)
            // Amber centerline & dashed white lane dividers directly on sloped bridge deck
            g.addQuad(cx - 0.32f, midY + 0.14f, z0, cx + 0.32f, midY + 0.14f, z0, cx + 0.32f, midY + 0.14f, z1, cx - 0.32f, midY + 0.14f, z1, 1.0f, 0.68f, 0.10f, em = 0.55f)
            if (i % 2 == 0) {
                for (lx in floatArrayOf(-6f, 6f)) {
                    g.addQuad(cx + lx - 0.18f, midY + 0.14f, z0, cx + lx + 0.18f, midY + 0.14f, z0, cx + lx + 0.18f, midY + 0.14f, z1, cx + lx - 0.18f, midY + 0.14f, z1, 0.85f, 0.90f, 1.0f, em = 0.45f)
                }
            }
            // Girder tucked cleanly underneath deck
            g.activeMaterial = MaterialId.METAL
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
                g.activeMaterial = MaterialId.CONCRETE
                g.addTaperedBox(cx, -12f, pz, hw * 2f + 9f, 13f, hw * 2f + 5f, 9f, 18f, 0.08f, 0.10f, 0.15f, skipBottom = true)
                g.activeMaterial = MaterialId.METAL
                for (sx in floatArrayOf(-13f, 13f)) {
                    // Tapered A-frame leaning pylon towers
                    val lean = if (sx < 0f) 2.2f else -2.2f
                    g.addTaperedBox(cx + sx, py, pz, 3.6f, 4.4f, 1.9f, 2.4f, 46f, 0.12f, 0.16f, 0.23f, skipBottom = true, topOffsetX = lean)
                    g.addBeam(cx + sx, py + 2f, pz, cx + sx + lean * 0.9f, py + 43f, pz, 0.28f, 0.0f, 0.94f, 0.85f, em = 1.55f)
                    for (off in floatArrayOf(-42f, -28f, -16f, 16f, 28f, 42f)) {
                        val az = pz + off
                        val ay = CityLayout.bridgeDeckY(cx, az) + 1.2f
                        g.addQuad(cx + sx + lean * 0.8f, py + 38f, pz - 0.2f, cx + sx + lean * 0.8f, py + 38f, pz + 0.2f, cx + sx, ay, az + 0.2f, cx + sx, ay, az - 0.2f, 0.45f, 0.90f, 1.0f, em = 0.78f)
                    }
                }
                g.addBox(cx, py + 40f, pz, 23.5f, 2.5f, 3.2f, 0.14f, 0.18f, 0.25f)
                g.addPrism(cx, py + 46.0f, pz, 1.0f, 0.8f, 1.6f, 6, 1.0f, 0.20f, 0.38f, em = 2.0f)
            }
        }
        g.activeMaterial = MaterialId.CONCRETE
    }

    private fun addTree(g: GeometryBatch, x: Float, z: Float) {
        // Tapered hexagonal bark trunk + 3 smooth conical foliage tiers tagged MAT_FOLIAGE for SSS!
        g.activeMaterial = MaterialId.CONCRETE
        g.addPrism(x, 0f, z, 0.34f, 0.20f, 3.5f, 6, 0.17f, 0.11f, 0.08f, skipBottom = true)
        g.activeMaterial = MaterialId.FOLIAGE
        g.addPrism(x, 2.9f, z, 2.35f, 0.65f, 2.6f, 7, 0.04f, 0.26f, 0.18f, skipBottom = false)
        g.addPrism(x, 4.7f, z, 1.85f, 0.45f, 2.3f, 7, 0.05f, 0.36f, 0.24f, skipBottom = false)
        g.addPrism(x, 6.3f, z, 1.25f, 0.0f, 2.0f, 7, 0.07f, 0.45f, 0.31f, skipBottom = false)
        g.activeMaterial = MaterialId.CONCRETE
    }

    /** Distinct sculpted exterior + interior per [CarSpec] category (including SUV, Formula F1, and RHD GT). */
    fun buildPlayerCarBody(car: CarSpec = CarSpec.KAZE_GTX): GlMesh {
        return when (car.category) {
            VehicleCategory.LUXURY_SUV -> buildLuxurySuvBody(car)
            VehicleCategory.FORMULA -> buildFormulaBody(car)
            else -> buildSportsCarBody(car)
        }
    }

    private fun buildSportsCarBody(car: CarSpec): GlMesh {
        val g = GeometryBatch(24576)
        g.activeMaterial = MaterialId.PAINT
        val br = car.bodyR; val bg = car.bodyG; val bb = car.bodyB
        val ar = car.accentR; val ag = car.accentG; val ab = car.accentB
        val isExotic = car.category == VehicleCategory.EXOTIC
        val isHyper = car.category == VehicleCategory.HYPERCAR
        val isBritish = car.category == VehicleCategory.BRITISH_GT

        // Lower wide sculpted tub chassis
        g.addTaperedBox(0f, 0.16f, 0f, 1.98f, 4.44f, 2.08f, 4.30f, 0.34f, br * 0.90f, bg * 0.90f, bb * 0.90f)
        // Sloped aerodynamic front hood wedge
        val hoodDrop = if (isExotic || isHyper) 0.42f else 0.46f
        g.addTaperedBox(0f, hoodDrop, 1.48f, 1.90f, 1.44f, 1.62f, 1.02f, 0.22f, br, bg, bb, topOffsetZ = -0.18f)
        // Hood intake vent / aero duct
        g.addTaperedBox(0f, hoodDrop + 0.18f, 1.44f, if (isHyper) 0.72f else 0.54f, 0.42f, 0.42f, 0.28f, 0.04f, 0.025f, 0.03f, 0.042f)
        // Muscular sculpted rear haunches
        g.addTaperedBox(0f, 0.48f, -1.46f, 2.08f, 1.48f, 1.76f, 1.22f, 0.36f, br, bg, bb, topOffsetZ = 0.12f)
        for (s in floatArrayOf(-1f, 1f)) {
            g.addTaperedBox(s * 0.96f, 0.48f, 1.36f, 0.22f, 0.88f, 0.16f, 0.62f, 0.20f, br * 1.06f, bg * 1.06f, bb * 1.06f)
            g.addTaperedBox(s * 0.98f, 0.52f, -1.34f, 0.24f, 0.96f, 0.18f, 0.66f, 0.24f, br * 1.06f, bg * 1.06f, bb * 1.06f)
        }
        // Sculpted side doors leaving cockpit open
        g.addTaperedBox(-0.92f, 0.36f, 0.05f, 0.18f, 1.72f, 0.13f, 1.56f, 0.42f, br * 0.93f, bg * 0.93f, bb * 0.93f)
        g.addTaperedBox(0.92f, 0.36f, 0.05f, 0.18f, 1.72f, 0.13f, 1.56f, 0.42f, br * 0.93f, bg * 0.93f, bb * 0.93f)
        // Front splitter + accent blade
        g.addTaperedBox(0f, 0.11f, 2.24f, 2.08f, 0.28f, 1.96f, 0.20f, 0.05f, 0.03f, 0.035f, 0.045f)
        g.addBox(0f, 0.13f, 2.38f, 1.96f, 0.034f, 0.04f, ar, ag, ab, em = 1.65f)
        // Side skirts + glowing rocker strips + intakes
        for (s in floatArrayOf(-1f, 1f)) {
            g.addBox(s * 0.99f, 0.14f, 0.0f, 0.08f, 0.05f, 1.88f, 0.03f, 0.035f, 0.045f)
            g.addBox(s * 1.04f, 0.155f, 0.0f, 0.02f, 0.035f, 1.68f, ar, ag, ab, em = 1.55f)
            g.addBox(s * 0.88f, 0.105f, 0.0f, 0.04f, 0.02f, 1.84f, ar, ag, ab, em = 1.35f)
            g.addBeam(s * 0.98f, 0.32f, -0.58f, s * 1.01f, 0.68f, -0.88f, 0.032f, ar, ag, ab, em = 1.25f)
            if (isExotic || isBritish) {
                // Sculpted side air intake blade
                g.addBox(s * 1.01f, 0.50f, -0.96f, 0.08f, 0.28f, 0.52f, 0.03f, 0.035f, 0.045f)
            }
        }
        // Roof canopy + optional hypercar dorsal scoop
        val roofY = if (isHyper || isExotic) 1.08f else 1.115f
        g.addTaperedBox(0f, roofY, -0.18f, 1.18f, 1.06f, 1.04f, 0.88f, 0.055f, br * 0.88f, bg * 0.88f, bb * 0.88f)
        if (isHyper) {
            g.addTaperedBox(0f, roofY + 0.05f, -0.55f, 0.28f, 0.65f, 0.14f, 0.45f, 0.11f, 0.04f, 0.045f, 0.06f)
            g.addBox(0f, roofY + 0.08f, -1.25f, 0.05f, 0.26f, 1.05f, 0.04f, 0.045f, 0.06f)
        }
        for (s in floatArrayOf(-1f, 1f)) {
            g.addQuad(s * 0.72f, 0.75f, 0.90f, s * 0.64f, 0.75f, 0.90f, s * 0.54f, roofY + 0.015f, 0.30f, s * 0.61f, roofY + 0.015f, 0.30f, br, bg, bb)
            g.addQuad(s * 0.60f, roofY + 0.015f, -0.66f, s * 0.52f, roofY + 0.015f, -0.66f, s * 0.68f, 0.80f, -1.55f, s * 0.80f, 0.80f, -1.55f, br, bg, bb)
            g.addTaperedBox(s * 1.07f, 0.78f, 0.56f, 0.19f, 0.14f, 0.14f, 0.10f, 0.09f, br, bg, bb, topOffsetX = -s * 0.02f)
            g.activeMaterial = MaterialId.GLASS
            g.addBox(s * 1.07f, 0.82f, 0.495f, 0.14f, 0.065f, 0.015f, 0.80f, 0.90f, 1.0f, em = 0.25f)
            g.activeMaterial = MaterialId.PAINT
            g.addBox(s * 1.08f, 0.825f, 0.63f, 0.15f, 0.02f, 0.015f, ar, ag, ab, em = 1.6f)
        }
        // Category-specific rear aero wing
        val wingY = when {
            isHyper -> 1.12f
            isExotic -> 0.98f
            isBritish -> 0.90f
            else -> 1.02f
        }
        val wingWidth = if (isBritish) 1.68f else if (isHyper) 2.02f else 1.90f
        g.addTaperedBox(0f, wingY, -2.08f, wingWidth, 0.28f, wingWidth - 0.06f, 0.20f, 0.048f, 0.03f, 0.035f, 0.045f, topOffsetZ = -0.04f)
        for (s in floatArrayOf(-1f, 1f)) {
            g.addBeam(s * 0.34f, 0.78f, -1.94f, s * 0.30f, wingY + 0.02f, -2.08f, 0.032f, 0.035f, 0.04f, 0.05f)
            g.addTaperedBox(s * (wingWidth * 0.5f), wingY - 0.07f, -2.08f, 0.028f, 0.36f, 0.024f, 0.26f, 0.19f, br, bg, bb)
            g.addBox(s * (wingWidth * 0.5f + 0.018f), wingY + 0.02f, -2.25f, 0.015f, 0.15f, 0.025f, ar, ag, ab, em = 1.55f)
        }
        // Headlights
        for (s in floatArrayOf(-1f, 1f)) {
            g.addBox(s * 0.64f, hoodDrop + 0.04f, 2.22f, 0.44f, 0.028f, 0.04f, ar, ag, ab, em = 2.0f)
            g.addBox(s * 0.64f, hoodDrop - 0.01f, 2.22f, 0.36f, 0.038f, 0.04f, 0.96f, 0.98f, 1.0f, em = 2.2f)
        }
        // Taillight bar + rain light + exhausts + diffuser
        g.addBox(0f, 0.62f, -2.22f, 1.82f, 0.065f, 0.05f, 1.0f, 0.08f, 0.20f, em = 2.2f)
        g.addBox(0f, 0.22f, -2.21f, 0.05f, 0.13f, 0.03f, 1.0f, 0.08f, 0.20f, em = 2.0f)
        for (ex in floatArrayOf(-0.52f, -0.40f, 0.40f, 0.52f)) {
            g.addBox(ex, 0.30f, -2.21f, 0.09f, 0.07f, 0.12f, 0.16f, 0.35f, 0.85f, em = 0.85f)
        }
        for (fx in floatArrayOf(-0.56f, -0.34f, -0.16f, 0.16f, 0.34f, 0.56f)) {
            g.addTaperedBox(fx, 0.11f, -2.14f, 0.032f, 0.26f, 0.024f, 0.16f, 0.15f, 0.025f, 0.03f, 0.04f)
        }

        // Distinct per-car interior placed around car.cockpitDriverX (supports LHD & RHD!)
        addSportsInterior(g, car)
        return g.build()
    }

    private fun addSportsInterior(g: GeometryBatch, car: CarSpec) {
        g.activeMaterial = MaterialId.CONCRETE
        val dx = car.cockpitDriverX
        val dar = car.dashAccentR; val dag = car.dashAccentG; val dab = car.dashAccentB
        g.addBox(0f, 0.20f, 0.0f, 1.52f, 0.06f, 1.66f, 0.03f, 0.035f, 0.045f)
        g.addBox(0f, 0.54f, -0.78f, 1.52f, 0.66f, 0.08f, 0.03f, 0.035f, 0.045f)
        g.addBox(0f, 0.42f, 0.12f, 0.26f, 0.36f, 1.32f, 0.04f, 0.045f, 0.06f)
        // Infotainment center screen
        g.addBox(0f, 0.72f, 0.44f, 0.29f, 0.18f, 0.03f, 0.03f, 0.035f, 0.045f)
        g.addBox(0f, 0.72f, 0.42f, 0.25f, 0.14f, 0.015f, dar * 0.6f, dag * 0.85f, dab, em = 1.25f)
        g.addBox(-0.04f, 0.75f, 0.408f, 0.10f, 0.018f, 0.01f, 1.0f, 0.55f, 0.10f, em = 1.6f)
        // Dashboard cowl & driver binnacle positioned on driver side
        g.addBox(0f, 0.68f, 0.68f, 1.56f, 0.24f, 0.38f, 0.035f, 0.04f, 0.052f)
        g.addBox(dx, 0.82f, 0.52f, 0.38f, 0.05f, 0.20f, 0.03f, 0.035f, 0.045f)
        g.addBox(dx, 0.74f, 0.48f, 0.34f, 0.125f, 0.02f, 0.03f, 0.035f, 0.045f)
        g.addBox(dx, 0.74f, 0.466f, 0.30f, 0.095f, 0.012f, dar, dag, dab, em = 1.30f)
        for (k in 0 until 8) {
            val gx = dx - 0.105f + k * 0.030f
            val gy = 0.768f + sin(k / 7.0 * PI).toFloat() * 0.012f
            if (k >= 6) g.addBox(gx, gy, 0.456f, 0.022f, 0.014f, 0.008f, 1.0f, 0.32f, 0.08f, em = 1.9f)
            else g.addBox(gx, gy, 0.456f, 0.022f, 0.012f, 0.008f, dar, dag, dab, em = 1.75f)
        }
        // Passenger trim strip opposite driver side
        val passX = if (dx < 0f) 0.36f else -0.36f
        g.addBox(passX, 0.675f, 0.485f, 0.56f, 0.014f, 0.016f, dar, dag, dab, em = 1.5f)
        for (sx in floatArrayOf(dx, -dx)) {
            g.addBox(sx, 0.32f, -0.18f, 0.44f, 0.12f, 0.48f, 0.055f, 0.065f, 0.085f)
            g.addBox(sx, 0.60f, -0.44f, 0.44f, 0.52f, 0.12f, 0.055f, 0.065f, 0.085f)
            g.addBox(sx, 0.92f, -0.49f, 0.26f, 0.18f, 0.11f, 0.04f, 0.045f, 0.06f)
            g.addBox(sx - 0.19f, 0.60f, -0.37f, 0.02f, 0.44f, 0.02f, dar, dag, dab, em = 1.15f)
            g.addBox(sx + 0.19f, 0.60f, -0.37f, 0.02f, 0.44f, 0.02f, dar, dag, dab, em = 1.15f)
        }
        // Rearview mirror
        g.addBox(0f, 1.07f, 0.32f, 0.03f, 0.08f, 0.03f, 0.04f, 0.045f, 0.06f)
        g.addBox(0f, 1.02f, 0.29f, 0.22f, 0.055f, 0.025f, 0.04f, 0.045f, 0.06f)
        g.activeMaterial = MaterialId.GLASS
        g.addBox(0f, 1.02f, 0.274f, 0.19f, 0.040f, 0.008f, 0.78f, 0.88f, 0.98f, em = 0.25f)
    }

    /** Bold luxury off-road SUV silhouette with elevated stance, roof lightbar, wide arches & spare wheel. */
    private fun buildLuxurySuvBody(car: CarSpec): GlMesh {
        val g = GeometryBatch(24576)
        val br = car.bodyR; val bg = car.bodyG; val bb = car.bodyB
        val ar = car.accentR; val ag = car.accentG; val ab = car.accentB
        val dar = car.dashAccentR; val dag = car.dashAccentG; val dab = car.dashAccentB

        g.activeMaterial = MaterialId.PAINT
        // High-clearance lower armored chassis
        g.addBox(0f, 0.48f, 0f, 2.12f, 0.48f, 4.76f, br * 0.88f, bg * 0.88f, bb * 0.88f)
        // Bold upright hood & radiator grille
        g.addBox(0f, 0.96f, 1.54f, 2.02f, 0.42f, 1.60f, br, bg, bb)
        g.addBox(0f, 0.84f, 2.38f, 1.38f, 0.46f, 0.08f, 0.05f, 0.055f, 0.07f)
        g.addBox(0f, 0.86f, 2.42f, 1.24f, 0.05f, 0.03f, ar, ag, ab, em = 1.4f)
        // Front skid plate / bullbar
        g.activeMaterial = MaterialId.METAL
        g.addBox(0f, 0.34f, 2.44f, 1.56f, 0.14f, 0.16f, 0.56f, 0.60f, 0.66f)
        // Wide off-road fender flares
        g.activeMaterial = MaterialId.CONCRETE
        for (s in floatArrayOf(-1f, 1f)) {
            g.addBox(s * 1.10f, 0.68f, 1.45f, 0.18f, 0.42f, 1.02f, 0.05f, 0.055f, 0.065f)
            g.addBox(s * 1.10f, 0.68f, -1.42f, 0.18f, 0.42f, 1.06f, 0.05f, 0.055f, 0.065f)
            g.addBox(s * 1.12f, 0.36f, 0f, 0.14f, 0.06f, 2.00f, 0.38f, 0.42f, 0.48f) // running board
            g.addBox(s * 1.06f, 0.39f, 0f, 0.03f, 0.03f, 1.92f, ar, ag, ab, em = 1.35f)
        }
        // Tall SUV side doors & rear cargo quarter
        g.activeMaterial = MaterialId.PAINT
        for (s in floatArrayOf(-1f, 1f)) {
            g.addBox(s * 0.99f, 0.92f, 0.02f, 0.16f, 0.52f, 1.80f, br * 0.94f, bg * 0.94f, bb * 0.94f)
            g.addBox(s * 0.99f, 1.24f, -1.46f, 0.16f, 1.08f, 1.48f, br, bg, bb)
            // A/B/C pillars
            g.addBeam(s * 0.92f, 1.18f, 0.92f, s * 0.86f, 1.78f, 0.46f, 0.075f, br, bg, bb)
            g.addBeam(s * 0.92f, 1.18f, -0.52f, s * 0.88f, 1.78f, -0.56f, 0.065f, 0.04f, 0.045f, 0.06f)
            g.addBeam(s * 0.94f, 1.20f, -2.08f, s * 0.88f, 1.78f, -2.04f, 0.08f, br, bg, bb)
        }
        // Flat tall SUV roof + tinted rear & quarter glass + roof rack + glowing LED lightbar
        g.addBox(0f, 1.80f, -0.68f, 1.82f, 0.09f, 2.74f, br * 0.92f, bg * 0.92f, bb * 0.92f)
        g.activeMaterial = MaterialId.GLASS
        g.addBox(0f, 1.50f, -2.14f, 1.66f, 0.48f, 0.05f, 0.08f, 0.14f, 0.22f)
        for (s in floatArrayOf(-1f, 1f)) {
            g.addBox(s * 0.94f, 1.48f, -1.32f, 0.04f, 0.46f, 1.24f, 0.08f, 0.14f, 0.22f)
        }
        g.activeMaterial = MaterialId.METAL
        for (s in floatArrayOf(-0.82f, 0.82f)) {
            g.addBox(s, 1.90f, -0.78f, 0.06f, 0.10f, 2.18f, 0.12f, 0.14f, 0.18f)
        }
        g.addBox(0f, 1.93f, -1.60f, 1.68f, 0.05f, 0.08f, 0.12f, 0.14f, 0.18f)
        g.addBox(0f, 1.91f, 0.56f, 1.54f, 0.07f, 0.08f, 0.98f, 0.98f, 1.0f, em = 2.0f)
        // Rear cargo wall + tailgate spare wheel
        g.activeMaterial = MaterialId.PAINT
        g.addBox(0f, 0.88f, -2.26f, 2.02f, 0.88f, 0.16f, br, bg, bb)
        g.activeMaterial = MaterialId.CONCRETE
        g.addPrism(0f, 0.96f, -2.42f, 0.44f, 0.44f, 0.24f, 10, 0.04f, 0.045f, 0.055f)
        // Lights
        g.activeMaterial = MaterialId.EMISSIVE
        for (s in floatArrayOf(-1f, 1f)) {
            g.addBox(s * 0.78f, 0.92f, 2.40f, 0.34f, 0.14f, 0.06f, 1.0f, 0.98f, 0.94f, em = 2.2f)
            g.addBox(s * 0.82f, 0.94f, -2.38f, 0.18f, 0.46f, 0.05f, 1.0f, 0.12f, 0.18f, em = 2.1f)
        }
        // Luxury elevated SUV interior with twin wide cockpit displays
        g.activeMaterial = MaterialId.CONCRETE
        val dx = car.cockpitDriverX
        g.addBox(0f, 0.62f, 0.0f, 1.72f, 0.08f, 1.90f, 0.06f, 0.055f, 0.05f)
        g.addBox(0f, 1.12f, 0.78f, 1.76f, 0.30f, 0.42f, 0.08f, 0.065f, 0.055f)
        g.addBox(dx * 0.5f, 1.24f, 0.58f, 0.96f, 0.16f, 0.03f, 0.04f, 0.04f, 0.05f)
        g.addBox(dx * 0.5f, 1.24f, 0.56f, 0.90f, 0.12f, 0.015f, dar, dag, dab, em = 1.25f)
        g.addBox(0f, 0.86f, 0.14f, 0.36f, 0.38f, 1.38f, 0.08f, 0.065f, 0.055f)
        for (sx in floatArrayOf(dx, -dx)) {
            g.addBox(sx, 0.82f, -0.18f, 0.52f, 0.16f, 0.52f, 0.12f, 0.09f, 0.07f)
            g.addBox(sx, 1.14f, -0.46f, 0.52f, 0.56f, 0.14f, 0.12f, 0.09f, 0.07f)
            g.addBox(sx, 1.50f, -0.48f, 0.30f, 0.20f, 0.12f, 0.09f, 0.07f, 0.06f)
        }
        return g.build()
    }

    /** Sleek open-wheel Formula F1 racer with nose cone, multi-element front wing, halo bar, sidepods & GP rear wing. */
    private fun buildFormulaBody(car: CarSpec): GlMesh {
        val g = GeometryBatch(24576)
        val br = car.bodyR; val bg = car.bodyG; val bb = car.bodyB
        val ar = car.accentR; val ag = car.accentG; val ab = car.accentB
        val dar = car.dashAccentR; val dag = car.dashAccentG; val dab = car.dashAccentB

        g.activeMaterial = MaterialId.PAINT
        // Narrow central carbon monocoque + nose cone
        g.addTaperedBox(0f, 0.18f, 0.10f, 0.72f, 3.20f, 0.62f, 2.80f, 0.34f, br, bg, bb)
        g.addTaperedBox(0f, 0.18f, 1.98f, 0.52f, 1.44f, 0.24f, 1.18f, 0.22f, br, bg, bb, topOffsetZ = -0.16f)
        g.addBox(0f, 0.22f, 2.68f, 0.24f, 0.08f, 0.16f, ar, ag, ab, em = 1.65f)
        // Multi-element wide front wing + endplates
        g.addBox(0f, 0.12f, 2.48f, 2.02f, 0.05f, 0.44f, 0.04f, 0.045f, 0.06f)
        g.addBox(0f, 0.20f, 2.38f, 1.96f, 0.04f, 0.20f, ar, ag, ab, em = 1.15f)
        for (s in floatArrayOf(-1f, 1f)) {
            g.addBox(s * 1.02f, 0.24f, 2.44f, 0.04f, 0.32f, 0.52f, br, bg, bb)
            g.addBox(s * 1.05f, 0.34f, 2.44f, 0.02f, 0.06f, 0.46f, ar, ag, ab, em = 1.65f)
        }
        // Sculpted aero sidepods & floor plank
        g.addBox(0f, 0.10f, -0.36f, 1.72f, 0.04f, 2.18f, 0.03f, 0.035f, 0.045f)
        for (s in floatArrayOf(-1f, 1f)) {
            g.addTaperedBox(s * 0.62f, 0.16f, -0.46f, 0.56f, 1.72f, 0.44f, 1.38f, 0.34f, br, bg, bb)
            g.addBox(s * 0.89f, 0.30f, -0.46f, 0.03f, 0.05f, 1.48f, ar, ag, ab, em = 1.5f)
            // Exposed suspension wishbones
            g.addBeam(s * 0.32f, 0.30f, 1.42f, s * 0.96f, 0.34f, 1.42f, 0.035f, 0.14f, 0.16f, 0.20f)
            g.addBeam(s * 0.32f, 0.26f, -1.46f, s * 0.96f, 0.34f, -1.46f, 0.040f, 0.14f, 0.16f, 0.20f)
        }
        // Overhead roll hoop airbox + dorsal shark fin
        g.addTaperedBox(0f, 0.52f, -0.68f, 0.48f, 0.88f, 0.26f, 0.62f, 0.44f, br, bg, bb)
        g.addBox(0f, 0.66f, -1.32f, 0.05f, 0.36f, 1.16f, ar, ag, ab, em = 0.85f)
        // Titanium Halo cockpit protection bar + slim aero glass windscreen visor
        g.activeMaterial = MaterialId.METAL
        g.addBeam(0f, 0.52f, 0.48f, 0f, 0.78f, 0.16f, 0.038f, 0.24f, 0.26f, 0.30f)
        g.addBeam(0f, 0.78f, 0.16f, -0.30f, 0.62f, -0.48f, 0.036f, 0.24f, 0.26f, 0.30f)
        g.addBeam(0f, 0.78f, 0.16f, 0.30f, 0.62f, -0.48f, 0.036f, 0.24f, 0.26f, 0.30f)
        g.activeMaterial = MaterialId.GLASS
        g.addTaperedBox(0f, 0.52f, 0.40f, 0.52f, 0.22f, 0.44f, 0.10f, 0.10f, 0.14f, 0.24f, 0.36f, topOffsetZ = -0.06f)
        // Tall double-plane DRS rear wing + rain light
        g.activeMaterial = MaterialId.PAINT
        g.addBox(0f, 0.86f, -2.14f, 1.48f, 0.05f, 0.38f, 0.035f, 0.04f, 0.055f)
        g.addBox(0f, 0.98f, -2.22f, 1.48f, 0.045f, 0.22f, ar, ag, ab, em = 1.15f)
        for (s in floatArrayOf(-0.74f, 0.74f)) {
            g.addBox(s, 0.68f, -2.16f, 0.04f, 0.64f, 0.46f, br, bg, bb)
        }
        g.addBeam(0f, 0.36f, -1.94f, 0f, 0.86f, -2.14f, 0.04f, 0.14f, 0.16f, 0.20f)
        g.activeMaterial = MaterialId.EMISSIVE
        g.addBox(0f, 0.28f, -2.24f, 0.08f, 0.18f, 0.05f, 1.0f, 0.08f, 0.14f, em = 2.5f)
        // Center cockpit seat & slim dash LED display
        g.activeMaterial = MaterialId.CONCRETE
        g.addBox(0f, 0.28f, -0.22f, 0.42f, 0.10f, 0.56f, 0.05f, 0.055f, 0.07f)
        g.addBox(0f, 0.54f, 0.28f, 0.32f, 0.09f, 0.02f, dar, dag, dab, em = 1.45f)
        return g.build()
    }

    /** Distinct rotating steering wheel + driver's gloved hands customized per [CarSpec]. */
    fun buildSteeringWheelWithHands(car: CarSpec = CarSpec.KAZE_GTX): GlMesh {
        val g = GeometryBatch(4096)
        val ar = car.dashAccentR; val ag = car.dashAccentG; val ab = car.dashAccentB

        if (car.category == VehicleCategory.FORMULA) {
            // F1 butterfly carbon yoke with integrated telemetry screen & shift LEDs
            g.addBox(0f, 0f, 0f, 0.24f, 0.14f, 0.032f, 0.045f, 0.05f, 0.065f)
            g.addBox(0f, 0.015f, -0.020f, 0.13f, 0.072f, 0.012f, ar, ag, ab, em = 1.45f)
            for (k in 0 until 7) {
                val lx = -0.06f + k * 0.02f
                val lr = if (k >= 5) 1.0f else if (k >= 3) 1.0f else 0.1f
                val lg = if (k >= 5) 0.12f else if (k >= 3) 0.85f else 1.0f
                val lb = if (k >= 5) 0.16f else 0.25f
                g.addBox(lx, 0.062f, -0.020f, 0.014f, 0.010f, 0.008f, lr, lg, lb, em = 2.0f)
            }
            for (s in floatArrayOf(-1f, 1f)) {
                g.addBox(s * 0.135f, 0f, 0f, 0.046f, 0.135f, 0.036f, 0.08f, 0.09f, 0.11f)
                g.addBox(s * 0.140f, 0.006f, -0.022f, 0.052f, 0.080f, 0.058f, 0.10f, 0.11f, 0.14f)
                g.addBox(s * 0.180f, -0.045f, -0.14f, 0.068f, 0.064f, 0.24f, 0.06f, 0.07f, 0.095f)
            }
            return g.build()
        }

        val isSuv = car.category == VehicleCategory.LUXURY_SUV
        val segs = 28
        val rx = if (isSuv) 0.186f else 0.168f
        val ry = if (isSuv) 0.180f else 0.158f
        val tubeR = if (isSuv) 0.023f else 0.021f
        for (i in 0 until segs) {
            val a0 = (2.0 * PI * i / segs).toFloat()
            val a1 = (2.0 * PI * (i + 1) / segs).toFloat()
            var x0 = cos(a0) * rx; var y0 = sin(a0) * ry
            var x1 = cos(a1) * rx; var y1 = sin(a1) * ry
            if (!isSuv) {
                if (y0 < -0.118f) y0 = -0.118f
                if (y1 < -0.118f) y1 = -0.118f
                if (y0 > 0.142f) y0 = 0.142f
                if (y1 > 0.142f) y1 = 0.142f
            }
            val isTop = y0 > (ry * 0.82f) && absOf(x0) < 0.032f
            val r = if (isTop) ar else if (isSuv) 0.16f else 0.055f
            val gg = if (isTop) ag else if (isSuv) 0.12f else 0.065f
            val b = if (isTop) ab else if (isSuv) 0.09f else 0.082f
            val em = if (isTop) 1.65f else 0f
            g.addBox((x0 + x1) * 0.5f, (y0 + y1) * 0.5f, 0f,
                maxOf(tubeR * 1.9f, absOf(x1 - x0) + tubeR), maxOf(tubeR * 1.9f, absOf(y1 - y0) + tubeR), tubeR * 2.0f,
                r, gg, b, em)
        }
        // Spokes & center hub
        g.addBox(-0.088f, -0.01f, 0.005f, 0.115f, 0.028f, 0.018f, if (isSuv) 0.68f else 0.58f, if (isSuv) 0.60f else 0.64f, if (isSuv) 0.44f else 0.72f)
        g.addBox(0.088f, -0.01f, 0.005f, 0.115f, 0.028f, 0.018f, if (isSuv) 0.68f else 0.58f, if (isSuv) 0.60f else 0.64f, if (isSuv) 0.44f else 0.72f)
        g.addBox(0f, -0.068f, 0.005f, 0.042f, 0.095f, 0.018f, 0.58f, 0.64f, 0.72f)
        g.addBox(0f, -0.008f, -0.006f, 0.095f, 0.082f, 0.042f, 0.045f, 0.055f, 0.07f)
        g.addBox(0f, -0.008f, -0.030f, 0.050f, 0.008f, 0.008f, ar, ag, ab, em = 1.55f)
        g.addBox(-0.108f, 0.025f, 0.04f, 0.026f, 0.085f, 0.012f, 0.64f, 0.70f, 0.78f)
        g.addBox(0.108f, 0.025f, 0.04f, 0.026f, 0.085f, 0.012f, 0.64f, 0.70f, 0.78f)
        // Driver's gloved hands gripping 9 and 3 o'clock
        for (s in floatArrayOf(-1f, 1f)) {
            g.addBox(s * rx, 0.006f, -0.014f, 0.062f, 0.082f, 0.066f, 0.09f, 0.105f, 0.14f)
            g.addBox(s * (rx + 0.004f), 0.012f, -0.050f, 0.048f, 0.014f, 0.012f, ar, ag, ab, em = 1.1f)
            g.addBox(s * (rx - 0.036f), 0.028f, -0.024f, 0.036f, 0.026f, 0.032f, 0.10f, 0.115f, 0.15f)
            g.addBox(s * (rx + 0.042f), -0.055f, -0.145f, 0.072f, 0.068f, 0.25f, 0.06f, 0.075f, 0.105f)
        }
        return g.build()
    }

    /** Multi-part wheel customized per car (wide F1 slicks, beefy SUV off-road tires, sport alloy rims). */
    fun buildWheelMesh(radius: Float = 0.35f, width: Float = 0.29f, car: CarSpec = CarSpec.KAZE_GTX): GlMesh {
        val g = GeometryBatch(4096)
        val effRadius = when (car.category) {
            VehicleCategory.LUXURY_SUV -> radius * 1.24f
            VehicleCategory.FORMULA -> radius * 0.98f
            else -> radius
        }
        val effWidth = when (car.category) {
            VehicleCategory.LUXURY_SUV -> width * 1.15f
            VehicleCategory.FORMULA -> width * 1.38f
            else -> width
        }
        val segs = 20
        val rimR = effRadius * if (car.category == VehicleCategory.LUXURY_SUV) 0.56f else 0.68f
        val hw = effWidth * 0.5f
        for (i in 0 until segs) {
            val a0 = (2.0 * PI * i / segs).toFloat()
            val a1 = (2.0 * PI * (i + 1) / segs).toFloat()
            val y0 = sin(a0) * effRadius; val z0 = cos(a0) * effRadius
            val y1 = sin(a1) * effRadius; val z1 = cos(a1) * effRadius
            val iy0 = sin(a0) * rimR; val iz0 = cos(a0) * rimR
            val iy1 = sin(a1) * rimR; val iz1 = cos(a1) * rimR
            g.activeMaterial = MaterialId.CONCRETE
            g.addQuad(-hw, y0, z0, -hw, y1, z1, hw, y1, z1, hw, y0, z0, 0.028f, 0.030f, 0.036f)
            g.activeMaterial = MaterialId.METAL
            g.addQuad(hw * 0.90f, iy0, iz0, hw * 0.90f, iy1, iz1, -hw * 0.90f, iy1, iz1, -hw * 0.90f, iy0, iz0, 0.14f, 0.17f, 0.22f)
            g.activeMaterial = MaterialId.CONCRETE
            g.addQuad(hw, y0, z0, hw, y1, z1, hw, iy1, iz1, hw, iy0, iz0, 0.035f, 0.038f, 0.044f)
            g.addQuad(-hw, iy0, iz0, -hw, iy1, iz1, -hw, y1, z1, -hw, y0, z0, 0.035f, 0.038f, 0.044f)
        }
        g.activeMaterial = MaterialId.METAL
        for (i in 0 until 5) {
            val a = (2.0 * PI * i / 5.0).toFloat()
            val sy = sin(a) * rimR * 0.52f
            val sz = cos(a) * rimR * 0.52f
            g.addBox(0f, sy, sz, effWidth * 0.92f, 0.045f, 0.045f, 0.72f, 0.76f, 0.84f)
        }
        g.addBox(0f, 0f, 0f, effWidth * 0.98f, rimR * 0.42f, rimR * 0.42f, 0.68f, 0.72f, 0.80f)
        g.addBox(0f, rimR * 0.46f, -rimR * 0.25f, effWidth * 0.55f, rimR * 0.30f, rimR * 0.24f, 0.92f, 0.16f, 0.24f, em = 0.45f)
        g.addBox(0f, 0f, 0f, effWidth * 1.03f, rimR * 0.22f, rimR * 0.22f, car.accentR, car.accentG, car.accentB, em = 1.45f)
        return g.build()
    }

    /** Layered glowing cyan/blue/white exhaust flame cone pointing along -Z for Nitro boosts. */
    fun buildNosFlameMesh(): GlMesh {
        val g = GeometryBatch(512)
        g.activeMaterial = MaterialId.EMISSIVE
        val segs = 8
        for (i in 0 until segs) {
            val a0 = (2.0 * PI * i / segs).toFloat()
            val a1 = (2.0 * PI * (i + 1) / segs).toFloat()
            val x0 = cos(a0) * 0.11f; val y0 = sin(a0) * 0.09f
            val x1 = cos(a1) * 0.11f; val y1 = sin(a1) * 0.09f
            g.addQuad(x0, y0, 0f, x1, y1, 0f, x1 * 0.08f, y1 * 0.08f, -1.65f, x0 * 0.08f, y0 * 0.08f, -1.65f, 0.08f, 0.88f, 1.0f, em = 2.8f)
            val ix0 = cos(a0) * 0.055f; val iy0 = sin(a0) * 0.048f
            val ix1 = cos(a1) * 0.055f; val iy1 = sin(a1) * 0.048f
            g.addQuad(ix0, iy0, 0f, ix1, iy1, 0f, ix1 * 0.06f, iy1 * 0.06f, -0.95f, ix0 * 0.06f, iy0 * 0.06f, -0.95f, 0.92f, 0.98f, 1.0f, em = 3.2f)
        }
        return g.build()
    }

    /** Glowing futuristic checkpoint & finish-line arch spanning the road. */
    fun buildCheckpointGateMesh(): GlMesh {
        val g = GeometryBatch(1024)
        g.activeMaterial = MaterialId.METAL
        g.addBox(-11.5f, 5.2f, 0f, 1.1f, 10.4f, 1.1f, 0.08f, 0.12f, 0.18f)
        g.addBox(11.5f, 5.2f, 0f, 1.1f, 10.4f, 1.1f, 0.08f, 0.12f, 0.18f)
        g.addBox(0f, 10.2f, 0f, 24.1f, 0.9f, 1.2f, 0.08f, 0.12f, 0.18f)
        g.activeMaterial = MaterialId.EMISSIVE
        g.addBox(-10.8f, 5.2f, 0f, 0.35f, 9.6f, 0.35f, 0.0f, 0.94f, 1.0f, em = 2.4f)
        g.addBox(10.8f, 5.2f, 0f, 0.35f, 9.6f, 0.35f, 0.0f, 0.94f, 1.0f, em = 2.4f)
        g.addBox(0f, 9.65f, 0f, 21.8f, 0.42f, 0.42f, 1.0f, 0.72f, 0.14f, em = 2.4f)
        g.addBox(0f, 0.14f, 0f, 22.0f, 0.08f, 1.4f, 0.0f, 0.94f, 1.0f, em = 1.8f)
        return g.build()
    }

    /** Sleek sculpted traffic sedan mesh (tapered hood & greenhouse, white headlights +Z, crimson taillights -Z). */
    fun buildTrafficCarMesh(): GlMesh {
        val g = GeometryBatch(1024)
        g.activeMaterial = MaterialId.PAINT
        // Lower body tub
        g.addTaperedBox(0f, 0.26f, 0f, 1.94f, 4.30f, 1.88f, 4.02f, 0.56f, 0.22f, 0.28f, 0.40f)
        // Sloped front hood & rear deck taper
        g.addTaperedBox(0f, 0.80f, 1.25f, 1.80f, 1.38f, 1.56f, 0.92f, 0.12f, 0.24f, 0.30f, 0.44f, topOffsetZ = -0.14f)
        // Tapered tinted greenhouse cabin
        g.activeMaterial = MaterialId.GLASS
        g.addTaperedBox(0f, 0.82f, -0.22f, 1.66f, 2.28f, 1.34f, 1.32f, 0.54f, 0.055f, 0.105f, 0.185f, skipBottom = true)
        // Roof panel highlight
        g.activeMaterial = MaterialId.PAINT
        g.addBox(0f, 1.36f, -0.22f, 1.28f, 0.04f, 1.26f, 0.20f, 0.27f, 0.39f)
        // Side mirrors
        for (s in floatArrayOf(-1f, 1f)) {
            g.addBox(s * 0.94f, 0.86f, 0.48f, 0.18f, 0.10f, 0.12f, 0.22f, 0.28f, 0.40f)
        }
        // Rounded dark wheels
        g.activeMaterial = MaterialId.CONCRETE
        for (wx in floatArrayOf(-0.92f, 0.92f)) {
            for (wz in floatArrayOf(-1.32f, 1.32f)) {
                g.addBox(wx, 0.34f, wz, 0.28f, 0.64f, 0.64f, 0.03f, 0.035f, 0.045f)
            }
        }
        g.activeMaterial = MaterialId.EMISSIVE
        g.addBox(-0.62f, 0.60f, 2.16f, 0.48f, 0.14f, 0.08f, 0.95f, 0.98f, 1.0f, em = 2.1f)
        g.addBox(0.62f, 0.60f, 2.16f, 0.48f, 0.14f, 0.08f, 0.95f, 0.98f, 1.0f, em = 2.1f)
        g.addBox(0f, 0.66f, -2.16f, 1.62f, 0.14f, 0.08f, 1.0f, 0.10f, 0.22f, em = 2.2f)
        return g.build()
    }

    /** Shared pedestrian mesh with smooth octagonal glowing rim umbrella (SSS translucent fabric). */
    fun buildPedestrianMesh(): GlMesh {
        val g = GeometryBatch(1024)
        g.activeMaterial = MaterialId.FABRIC
        g.addPrism(-0.14f, 0f, 0f, 0.10f, 0.09f, 0.84f, 5, 0.08f, 0.09f, 0.12f, skipBottom = true)
        g.addPrism(0.14f, 0f, 0f, 0.10f, 0.09f, 0.84f, 5, 0.08f, 0.09f, 0.12f, skipBottom = true)
        g.addTaperedBox(0f, 0.82f, 0f, 0.48f, 0.28f, 0.54f, 0.32f, 0.72f, 0.28f, 0.36f, 0.52f)
        g.addPrism(0f, 1.56f, 0f, 0.16f, 0.14f, 0.30f, 6, 0.76f, 0.64f, 0.56f)
        // Curved glowing rain umbrella dome
        g.addPrism(0f, 2.02f, 0f, 0.68f, 0.12f, 0.24f, 8, 0.14f, 0.84f, 1.0f, em = 0.68f, skipBottom = true)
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
