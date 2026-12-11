package com.pawar.skyboundhorizon.render

import kotlin.math.cos
import kotlin.math.sin

/**
 * Minimal OBJ reader for the KayKit forest kit. Faces are emitted as flat-shaded triangles with
 * the OBJ's own UVs (V flipped: OBJ is bottom-left origin, Filament samples top-left), so the
 * models keep their authored look and merge straight into the chunk meshes.
 */
class ObjModel(
    val positions: FloatArray,
    val uvs: FloatArray,
    val normals: FloatArray,
    val indices: IntArray,
    val minY: Float,
    val maxY: Float,
    val radius: Float,
)

object ObjLoader {

    private class FBuf(cap: Int = 1024) {
        var a = FloatArray(cap)
        var n = 0
        fun add(v: Float) {
            if (n == a.size) a = a.copyOf(a.size * 2)
            a[n++] = v
        }
        fun add3(x: Float, y: Float, z: Float) {
            add(x); add(y); add(z)
        }
        fun add2(x: Float, y: Float) {
            add(x); add(y)
        }
    }

    private class IBuf(cap: Int = 1024) {
        var a = IntArray(cap)
        var n = 0
        fun add(v: Int) {
            if (n == a.size) a = a.copyOf(a.size * 2)
            a[n++] = v
        }
    }

    fun parse(text: String): ObjModel? {
        val vs = FBuf(4096)
        val vts = FBuf(2048)
        val vns = FBuf(2048)
        val outP = FBuf(4096)
        val outUv = FBuf(4096)
        val outN = FBuf(4096)
        val outI = IBuf(2048)
        var nextIndex = 0

        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var maxR2 = 0f

        for (line in text.lineSequence()) {
            if (line.isEmpty() || line[0] == '#') continue
            when {
                line.startsWith("v ") -> {
                    val p = split3(line)
                    vs.add3(p[0], p[1], p[2])
                    if (p[1] < minY) minY = p[1]
                    if (p[1] > maxY) maxY = p[1]
                    val r2 = p[0] * p[0] + p[2] * p[2]
                    if (r2 > maxR2) maxR2 = r2
                }
                line.startsWith("vt ") -> {
                    val p = split2(line)
                    vts.add2(p[0], p[1])
                }
                line.startsWith("vn ") -> {
                    val p = split3(line)
                    vns.add3(p[0], p[1], p[2])
                }
                line.startsWith("f ") -> {
                    val parts = line.split(' ', '\t')
                    val corners = ArrayList<IntArray>(4)
                    for (i in 1 until parts.size) {
                        val token = parts[i].trim()
                        if (token.isEmpty()) continue
                        corners.add(parseCorner(token, vs.n / 3, vts.n / 2, vns.n / 3))
                    }
                    if (corners.size < 3) continue
                    // fan triangulation
                    for (i in 1 until corners.size - 1) {
                        emit(corners[0], corners[i], corners[i + 1], vs, vts, vns, outP, outUv, outN, outI)
                        nextIndex += 3
                    }
                }
            }
        }
        if (outI.n == 0) return null
        return ObjModel(
            outP.a.copyOf(outP.n),
            outUv.a.copyOf(outUv.n),
            outN.a.copyOf(outN.n),
            outI.a.copyOf(outI.n),
            if (minY == Float.MAX_VALUE) 0f else minY,
            if (maxY == -Float.MAX_VALUE) 0f else maxY,
            kotlin.math.sqrt(maxR2)
        )
    }

    private fun split3(line: String): FloatArray {
        val parts = line.split(' ', '\t')
        val out = FloatArray(3)
        var k = 0
        for (i in 1 until parts.size) {
            if (k >= 3) break
            val t = parts[i].trim()
            if (t.isEmpty()) continue
            out[k++] = t.toFloatOrNull() ?: 0f
        }
        return out
    }

    private fun split2(line: String): FloatArray {
        val parts = line.split(' ', '\t')
        val out = FloatArray(2)
        var k = 0
        for (i in 1 until parts.size) {
            if (k >= 2) break
            val t = parts[i].trim()
            if (t.isEmpty()) continue
            out[k++] = t.toFloatOrNull() ?: 0f
        }
        return out
    }

    /** Returns {vertex, uv, normal} as 0-based indices, or -1 when absent. */
    private fun parseCorner(token: String, vCount: Int, vtCount: Int, vnCount: Int): IntArray {
        val out = intArrayOf(-1, -1, -1)
        var slot = 0
        var start = 0
        for (i in 0..token.length) {
            if (i == token.length || token[i] == '/') {
                if (i > start && slot < 3) {
                    val raw = token.substring(start, i).toIntOrNull() ?: 0
                    val idx = when (slot) {
                        0 -> if (raw < 0) vCount + raw else raw - 1
                        1 -> if (raw < 0) vtCount + raw else raw - 1
                        else -> if (raw < 0) vnCount + raw else raw - 1
                    }
                    out[slot] = idx
                }
                slot++
                start = i + 1
            }
        }
        return out
    }

    private fun emit(
        a: IntArray, b: IntArray, c: IntArray,
        vs: FBuf, vts: FBuf, vns: FBuf,
        outP: FBuf, outUv: FBuf, outN: FBuf, outI: IBuf,
    ) {
        for (corner in arrayOf(a, b, c)) {
            val vi = corner[0]
            if (vi < 0 || vi * 3 + 2 >= vs.n) {
                outP.add3(0f, 0f, 0f)
            } else {
                outP.add3(vs.a[vi * 3], vs.a[vi * 3 + 1], vs.a[vi * 3 + 2])
            }
            val ti = corner[1]
            if (ti < 0 || ti * 2 + 1 >= vts.n) {
                outUv.add2(0f, 0f)
            } else {
                outUv.add2(vts.a[ti * 2], 1f - vts.a[ti * 2 + 1])
            }
            val ni = corner[2]
            if (ni < 0 || ni * 3 + 2 >= vns.n) {
                // derive a usable normal from the triangle below
                outN.add3(0f, 0f, 0f)
            } else {
                outN.add3(vns.a[ni * 3], vns.a[ni * 3 + 1], vns.a[ni * 3 + 2])
            }
            outI.add(outI.n)
        }
        // fill in any missing normals from the face plane
        val base = outI.n - 3
        val p0 = base * 3
        val ux = outP.a[p0 + 3] - outP.a[p0]
        val uy = outP.a[p0 + 4] - outP.a[p0 + 1]
        val uz = outP.a[p0 + 5] - outP.a[p0 + 2]
        val vx = outP.a[p0 + 6] - outP.a[p0]
        val vy = outP.a[p0 + 7] - outP.a[p0 + 1]
        val vz = outP.a[p0 + 8] - outP.a[p0 + 2]
        var nx = uy * vz - uz * vy
        var ny = uz * vx - ux * vz
        var nz = ux * vy - uy * vx
        val len = kotlin.math.sqrt(nx * nx + ny * ny + nz * nz)
        if (len > 1e-6f) {
            nx /= len; ny /= len; nz /= len
        }
        for (k in 0 until 3) {
            val nOff = (base + k) * 3
            if (outN.a[nOff] == 0f && outN.a[nOff + 1] == 0f && outN.a[nOff + 2] == 0f) {
                outN.a[nOff] = nx
                outN.a[nOff + 1] = ny
                outN.a[nOff + 2] = nz
            }
        }
    }

    /**
     * Appends [model] into [mesh] with a Y rotation, uniform scale and translation.
     */
    fun append(
        mesh: MeshData,
        model: ObjModel,
        px: Float, py: Float, pz: Float,
        scale: Float,
        rotation: Float,
        r: Float, g: Float, b: Float,
    ) {
        val ca = cos(rotation)
        val sa = sin(rotation)
        val base = mesh.vertexCount
        val count = model.positions.size / 3
        for (i in 0 until count) {
            val x = model.positions[i * 3] * scale
            val y = model.positions[i * 3 + 1] * scale
            val z = model.positions[i * 3 + 2] * scale
            val rx = x * ca - z * sa
            val rz = x * sa + z * ca

            val nx0 = model.normals[i * 3]
            val ny0 = model.normals[i * 3 + 1]
            val nz0 = model.normals[i * 3 + 2]
            val nx = nx0 * ca - nz0 * sa
            val nz = nx0 * sa + nz0 * ca

            mesh.vertex(
                px + rx, py + y, pz + rz,
                nx, ny0, nz,
                ca, 0f, sa,
                model.uvs[i * 2], model.uvs[i * 2 + 1],
                r, g, b, 1f
            )
        }
        val idx = model.indices
        var i = 0
        while (i + 2 < idx.size) {
            mesh.tri(base + idx[i], base + idx[i + 1], base + idx[i + 2])
            i += 3
        }
    }
}