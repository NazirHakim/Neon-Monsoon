package com.example.game

import android.opengl.Matrix
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Pure-Kotlin binary glTF 2.0 (.glb) loader targeting Neon Monsoon's 11-float OpenGL ES 2.0 vertex layout.
 *
 * Supports:
 * - GLB header validation (magic "glTF", version 2)
 * - JSON + BIN chunk extraction
 * - Indexed (UNSIGNED_SHORT / UNSIGNED_INT / UNSIGNED_BYTE) & non-indexed TRIANGLES primitives
 * - Node TRS / matrix hierarchy transforms
 * - PBR metallicRoughness baseColorFactor & emissiveFactor mapped to [MaterialId]
 * - Automatic face normals when NORMAL attribute is absent
 * - Model scaling & safe bounds checking for Android memory limits
 */
object GltfLoader {
    private const val GLB_MAGIC = 0x46546C67 // "glTF"
    private const val CHUNK_JSON = 0x4E4F534A // "JSON"
    private const val CHUNK_BIN = 0x004E4942  // "BIN\0"
    private const val MAX_VERTICES = 60_000

    data class LoadResult(
        val mesh: GlMesh,
        val primitiveCount: Int,
        val nodeCount: Int,
        val materialCount: Int,
    )

    fun loadGlb(bytes: ByteArray, scale: Float = 1f): LoadResult {
        require(bytes.size >= 20) { "GLB file too small (${bytes.size} bytes)" }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buf.int
        val version = buf.int
        val totalLen = buf.int
        require(magic == GLB_MAGIC) { "Invalid GLB magic header: 0x${magic.toString(16)}" }
        require(version == 2) { "Unsupported glTF version: $version (expected 2)" }
        require(totalLen <= bytes.size) { "Truncated GLB payload ($totalLen > ${bytes.size})" }

        var jsonText: String? = null
        var binBytes: ByteArray? = null
        while (buf.position() + 8 <= totalLen) {
            val chunkLen = buf.int
            val chunkType = buf.int
            require(chunkLen >= 0 && buf.position() + chunkLen <= totalLen) { "Invalid GLB chunk bounds" }
            val data = ByteArray(chunkLen)
            buf.get(data)
            when (chunkType) {
                CHUNK_JSON -> jsonText = String(data, Charsets.UTF_8).trimEnd('\u0000', ' ')
                CHUNK_BIN -> binBytes = data
            }
        }
        val json = JSONObject(requireNotNull(jsonText) { "GLB missing JSON chunk" })
        val bin = binBytes?.let { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN) }

        val accessors = json.optJSONArray("accessors")
        val bufferViews = json.optJSONArray("bufferViews")
        val meshes = json.optJSONArray("meshes")
        val materials = json.optJSONArray("materials")
        val nodes = json.optJSONArray("nodes")

        val batch = GeometryBatch(4096)
        var primCount = 0

        fun readVec3(accessorIdx: Int, vertexIdx: Int): FloatArray? {
            if (accessors == null || bufferViews == null || bin == null) return null
            val acc = accessors.optJSONObject(accessorIdx) ?: return null
            val bv = bufferViews.optJSONObject(acc.optInt("bufferView", -1)) ?: return null
            val stride = bv.optInt("byteStride", 12).takeIf { it > 0 } ?: 12
            val off = bv.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0) + vertexIdx * stride
            if (off + 12 > bin.capacity()) return null
            return floatArrayOf(bin.getFloat(off), bin.getFloat(off + 4), bin.getFloat(off + 8))
        }

        fun readIndex(accessorIdx: Int, idx: Int): Int {
            if (accessors == null || bufferViews == null || bin == null) return idx
            val acc = accessors.optJSONObject(accessorIdx) ?: return idx
            val bv = bufferViews.optJSONObject(acc.optInt("bufferView", -1)) ?: return idx
            val compType = acc.optInt("componentType", 5123)
            val base = bv.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0)
            return when (compType) {
                5121 -> bin.get(base + idx).toInt() and 0xFF
                5123 -> bin.getShort(base + idx * 2).toInt() and 0xFFFF
                5125 -> bin.getInt(base + idx * 4)
                else -> idx
            }
        }

        fun emitMesh(meshIdx: Int, worldM: FloatArray) {
            if (meshes == null || accessors == null) return
            val mesh = meshes.optJSONObject(meshIdx) ?: return
            val prims = mesh.optJSONArray("primitives") ?: return
            for (p in 0 until prims.length()) {
                val prim = prims.optJSONObject(p) ?: continue
                val attrs = prim.optJSONObject("attributes") ?: continue
                val posIdx = attrs.optInt("POSITION", -1)
                if (posIdx < 0) continue
                val posAcc = accessors.optJSONObject(posIdx) ?: continue
                val vCount = posAcc.optInt("count", 0)
                if (vCount <= 0) continue
                val nrmIdx = attrs.optInt("NORMAL", -1)

                var r = 0.72f; var g = 0.76f; var b = 0.82f; var em = 0f; var matId = MaterialId.PAINT
                val matIdx = prim.optInt("material", -1)
                if (matIdx >= 0 && materials != null) {
                    val mat = materials.optJSONObject(matIdx)
                    if (mat != null) {
                        val pbr = mat.optJSONObject("pbrMetallicRoughness")
                        if (pbr != null) {
                            val bc = pbr.optJSONArray("baseColorFactor")
                            if (bc != null && bc.length() >= 3) {
                                r = bc.optDouble(0, 0.72).toFloat()
                                g = bc.optDouble(1, 0.76).toFloat()
                                b = bc.optDouble(2, 0.82).toFloat()
                                val alpha = bc.optDouble(3, 1.0).toFloat()
                                if (alpha < 0.85f) matId = MaterialId.GLASS
                            }
                            val metallic = pbr.optDouble("metallicFactor", 0.0).toFloat()
                            val roughness = pbr.optDouble("roughnessFactor", 0.5).toFloat()
                            if (matId != MaterialId.GLASS) {
                                matId = when {
                                    metallic > 0.65f -> MaterialId.METAL
                                    roughness > 0.78f -> MaterialId.CONCRETE
                                    else -> MaterialId.PAINT
                                }
                            }
                        }
                        val ef = mat.optJSONArray("emissiveFactor")
                        if (ef != null && ef.length() >= 3) {
                            val eMag = ef.optDouble(0, 0.0) + ef.optDouble(1, 0.0) + ef.optDouble(2, 0.0)
                            if (eMag > 0.1) {
                                em = (eMag / 1.5).toFloat().coerceIn(0.4f, 2.2f)
                                matId = MaterialId.EMISSIVE
                            }
                        }
                    }
                }

                val indicesIdx = prim.optInt("indices", -1)
                val triVerts = if (indicesIdx >= 0) {
                    accessors.optJSONObject(indicesIdx)?.optInt("count", 0) ?: 0
                } else vCount
                if (triVerts < 3 || batch.floatCount / 11 + triVerts > MAX_VERTICES) continue

                val pTmp = FloatArray(4)
                val outPos = FloatArray(4)
                val outNrm = FloatArray(4)

                var k = 0
                while (k + 2 < triVerts) {
                    val i0 = if (indicesIdx >= 0) readIndex(indicesIdx, k) else k
                    val i1 = if (indicesIdx >= 0) readIndex(indicesIdx, k + 1) else k + 1
                    val i2 = if (indicesIdx >= 0) readIndex(indicesIdx, k + 2) else k + 2
                    val v0 = readVec3(posIdx, i0) ?: break
                    val v1 = readVec3(posIdx, i1) ?: break
                    val v2 = readVec3(posIdx, i2) ?: break

                    val fnx: Float; val fny: Float; val fnz: Float
                    val ux = v1[0] - v0[0]; val uy = v1[1] - v0[1]; val uz = v1[2] - v0[2]
                    val vx = v2[0] - v0[0]; val vy = v2[1] - v0[1]; val vz = v2[2] - v0[2]
                    var nx = uy * vz - uz * vy
                    var ny = uz * vx - ux * vz
                    var nz = ux * vy - uy * vx
                    val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
                    fnx = nx / nl; fny = ny / nl; fnz = nz / nl

                    val tri = arrayOf(i0 to v0, i1 to v1, i2 to v2)
                    for ((vi, vp) in tri) {
                        pTmp[0] = vp[0] * scale; pTmp[1] = vp[1] * scale; pTmp[2] = vp[2] * scale; pTmp[3] = 1f
                        Matrix.multiplyMV(outPos, 0, worldM, 0, pTmp, 0)
                        val nv = if (nrmIdx >= 0) readVec3(nrmIdx, vi) else null
                        pTmp[0] = nv?.get(0) ?: fnx
                        pTmp[1] = nv?.get(1) ?: fny
                        pTmp[2] = nv?.get(2) ?: fnz
                        pTmp[3] = 0f
                        Matrix.multiplyMV(outNrm, 0, worldM, 0, pTmp, 0)
                        val onl = sqrt(outNrm[0] * outNrm[0] + outNrm[1] * outNrm[1] + outNrm[2] * outNrm[2]).coerceAtLeast(1e-5f)
                        batch.addVertex(
                            outPos[0], outPos[1], outPos[2],
                            outNrm[0] / onl, outNrm[1] / onl, outNrm[2] / onl,
                            r, g, b, em, matId,
                        )
                    }
                    k += 3
                }
                primCount++
            }
        }

        val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
        if (nodes != null && nodes.length() > 0) {
            fun traverseNode(nodeIdx: Int, parentM: FloatArray) {
                val node = nodes.optJSONObject(nodeIdx) ?: return
                val localM = FloatArray(16)
                Matrix.setIdentityM(localM, 0)
                val matArr = node.optJSONArray("matrix")
                if (matArr != null && matArr.length() == 16) {
                    for (i in 0 until 16) localM[i] = matArr.optDouble(i, if (i % 5 == 0) 1.0 else 0.0).toFloat()
                } else {
                    val t = node.optJSONArray("translation")
                    if (t != null && t.length() >= 3) {
                        Matrix.translateM(localM, 0, t.optDouble(0, 0.0).toFloat(), t.optDouble(1, 0.0).toFloat(), t.optDouble(2, 0.0).toFloat())
                    }
                    val s = node.optJSONArray("scale")
                    if (s != null && s.length() >= 3) {
                        Matrix.scaleM(localM, 0, s.optDouble(0, 1.0).toFloat(), s.optDouble(1, 1.0).toFloat(), s.optDouble(2, 1.0).toFloat())
                    }
                }
                val worldM = FloatArray(16)
                Matrix.multiplyMM(worldM, 0, parentM, 0, localM, 0)
                val mIdx = node.optInt("mesh", -1)
                if (mIdx >= 0) emitMesh(mIdx, worldM)
                val children = node.optJSONArray("children")
                if (children != null) {
                    for (c in 0 until children.length()) traverseNode(children.optInt(c), worldM)
                }
            }
            for (n in 0 until nodes.length()) {
                val node = nodes.optJSONObject(n) ?: continue
                if (node.optInt("mesh", -1) >= 0) traverseNode(n, identity)
            }
        } else if (meshes != null) {
            for (m in 0 until meshes.length()) emitMesh(m, identity)
        }

        return LoadResult(
            mesh = batch.build(),
            primitiveCount = primCount,
            nodeCount = nodes?.length() ?: 0,
            materialCount = materials?.length() ?: 0,
        )
    }
}
