package com.pawar.skyboundhorizon.render

import android.content.res.AssetManager
import kotlin.math.sqrt

/**
 * Minimal glTF 2.0 reader for the packs that ship models as glTF: the Poly by Google bird
 * GLBs, the Bestiary monster GLBs and the Medieval Village `.gltf` + `.bin` kit.
 *
 * Only what the game draws is read - triangle meshes with positions, normals and UVs, placed
 * by their node transforms - and the result is a flat-shaded [ObjModel], so the same merge
 * path ([ObjLoader.append]) places it in a chunk. Skins, animation and extensions are
 * ignored: the model is placed as a static mesh. Malformed data returns null, never throws.
 */
object GltfLoader {

    private const val MAGIC = 0x46546C67 // "glTF", little endian
    private const val CHUNK_JSON = 0x4E4F534A
    private const val CHUNK_BIN = 0x004E4942

    /** Reads a `.glb` (binary glTF) file. Null when it is not a readable GLB. */
    fun parse(bytes: ByteArray): ObjModel? {
        if (bytes.size < 20) return null
        if (readI32(bytes, 0) != MAGIC) return null
        var pos = 12
        var json: String? = null
        var bin: ByteArray? = null
        while (pos + 8 <= bytes.size) {
            val len = readI32(bytes, pos)
            val type = readI32(bytes, pos + 4)
            val start = pos + 8
            if (len < 0 || start + len > bytes.size) break
            if (type == CHUNK_JSON && json == null) {
                json = String(bytes, start, len, Charsets.UTF_8).trim { it <= ' ' || it == '\u0000' }
            } else if (type == CHUNK_BIN && bin == null) {
                bin = bytes.copyOfRange(start, start + len)
            }
            pos = start + len
        }
        val text = json ?: return null
        return parseText(text, bin)
    }

    /** Reads a `.gltf` JSON document; [bin] is the buffer the document leaves without a uri. */
    fun parseText(jsonText: String, bin: ByteArray?): ObjModel? {
        return try {
            val root = Json(jsonText).parse() as? Map<*, *> ?: return null
            build(root, bin)
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * Reads a model from the APK assets: a `.glb` directly, or a `.gltf` whose buffer sits
     * next to it under the file name the document's uri gives.
     */
    fun open(assets: AssetManager, path: String): ObjModel? {
        val bytes = try {
            assets.open(path).use { it.readBytes() }
        } catch (t: Throwable) {
            return null
        }
        if (bytes.size >= 4 && readI32(bytes, 0) == MAGIC) return parse(bytes)
        val root = try {
            Json(String(bytes, Charsets.UTF_8)).parse() as? Map<*, *> ?: return null
        } catch (t: Throwable) {
            return null
        }
        val first = obj(list(root["buffers"]).firstOrNull()) ?: return null
        val uri = str(first["uri"]) ?: return null
        if (uri.startsWith("data:")) return null
        val dir = path.substringBeforeLast('/', "")
        val binPath = if (dir.isEmpty()) uri else "$dir/$uri"
        val bin = try {
            assets.open(binPath).use { it.readBytes() }
        } catch (t: Throwable) {
            null
        }
        return try {
            build(root, bin)
        } catch (t: Throwable) {
            null
        }
    }

    // ------------------------------------------------------------------ build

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

    private fun build(root: Map<*, *>, bin: ByteArray?): ObjModel? {
        val accessors = list(root["accessors"])
        val views = list(root["bufferViews"])
        val meshes = list(root["meshes"])
        val nodes = list(root["nodes"])
        val scenes = list(root["scenes"])
        val buffer = bin ?: ByteArray(0)
        if (meshes.isEmpty() || buffer.isEmpty()) return null

        val outP = FBuf(2048)
        val outN = FBuf(2048)
        val outUv = FBuf(2048)
        val outI = IBuf(2048)

        fun read(accessorIndex: Int): FloatArray? {
            val acc = obj(accessors.getOrNull(accessorIndex)) ?: return null
            val comps = when (str(acc["type"])) {
                "VEC2" -> 2
                "VEC3" -> 3
                "VEC4" -> 4
                "MAT4" -> 16
                else -> 1
            }
            val count = num(acc["count"]).toInt()
            if (count <= 0) return FloatArray(0)
            val out = FloatArray(count * comps)
            val viewIndex = num(acc["bufferView"], -1.0).toInt()
            if (viewIndex < 0) return out
            val view = obj(views.getOrNull(viewIndex)) ?: return out
            val compType = num(acc["componentType"]).toInt()
            val compSize = when (compType) {
                5120, 5121 -> 1
                5122, 5123 -> 2
                5125, 5126 -> 4
                else -> return null
            }
            val tight = comps * compSize
            val rawStride = num(view["byteStride"], tight.toDouble()).toInt()
            val stride = if (rawStride <= 0) tight else rawStride
            val base = num(view["byteOffset"]).toInt() + num(acc["byteOffset"]).toInt()
            val normalized = acc["normalized"] == true
            for (c in 0 until count) {
                val off = base + c * stride
                for (k in 0 until comps) {
                    val at = off + k * compSize
                    if (at < 0 || at + compSize > buffer.size) continue
                    out[c * comps + k] = when (compType) {
                        5120 -> {
                            val v = buffer[at].toFloat()
                            if (normalized) v / 127f else v
                        }
                        5121 -> {
                            val v = (buffer[at].toInt() and 0xFF).toFloat()
                            if (normalized) v / 255f else v
                        }
                        5122 -> {
                            val v = readI16(buffer, at).toFloat()
                            if (normalized) v / 32767f else v
                        }
                        5123 -> {
                            val v = (readI16(buffer, at) and 0xFFFF).toFloat()
                            if (normalized) v / 65535f else v
                        }
                        5125 -> {
                            val v = (readI32(buffer, at).toLong() and 0xFFFFFFFFL).toFloat()
                            if (normalized) v / 4294967295f else v
                        }
                        else -> readF32(buffer, at)
                    }
                }
            }
            return out
        }

        val tmp = FloatArray(3)

        fun emitMesh(meshIndex: Int, m: FloatArray) {
            val mesh = obj(meshes.getOrNull(meshIndex)) ?: return
            for (raw in list(mesh["primitives"])) {
                val prim = obj(raw) ?: continue
                if (num(prim["mode"], 4.0).toInt() != 4) continue // triangles only
                val attrs = obj(prim["attributes"]) ?: continue
                val posAcc = num(attrs["POSITION"], -1.0).toInt()
                if (posAcc < 0) continue
                val pos = read(posAcc) ?: continue
                val verts = pos.size / 3
                if (verts == 0) continue
                val nrmAcc = num(attrs["NORMAL"], -1.0).toInt()
                val nrm = if (nrmAcc >= 0) read(nrmAcc) else null
                val hasNrm = nrm != null && nrm.size >= verts * 3
                val uvAcc = num(attrs["TEXCOORD_0"], -1.0).toInt()
                val uv = if (uvAcc >= 0) read(uvAcc) else null
                val hasUv = uv != null && uv.size >= verts * 2
                val idxAcc = num(prim["indices"], -1.0).toInt()
                val rawIdx = if (idxAcc >= 0) read(idxAcc) else null
                val count = if (rawIdx != null) rawIdx.size else verts
                val tris = (count / 3) * 3
                if (tris == 0) continue

                val c0 = FloatArray(3)
                val c1 = FloatArray(3)
                val c2 = FloatArray(3)
                for (t in 0 until tris step 3) {
                    val i0 = if (rawIdx != null) rawIdx[t].toInt() else t
                    val i1 = if (rawIdx != null) rawIdx[t + 1].toInt() else t + 1
                    val i2 = if (rawIdx != null) rawIdx[t + 2].toInt() else t + 2
                    if (i0 < 0 || i1 < 0 || i2 < 0 || i0 >= verts || i1 >= verts || i2 >= verts) continue
                    transform(m, pos[i0 * 3], pos[i0 * 3 + 1], pos[i0 * 3 + 2], c0)
                    transform(m, pos[i1 * 3], pos[i1 * 3 + 1], pos[i1 * 3 + 2], c1)
                    transform(m, pos[i2 * 3], pos[i2 * 3 + 1], pos[i2 * 3 + 2], c2)
                    val ux = c1[0] - c0[0]; val uy = c1[1] - c0[1]; val uz = c1[2] - c0[2]
                    val vx = c2[0] - c0[0]; val vy = c2[1] - c0[1]; val vz = c2[2] - c0[2]
                    var fx = uy * vz - uz * vy
                    var fy = uz * vx - ux * vz
                    var fz = ux * vy - uy * vx
                    val flen = sqrt(fx * fx + fy * fy + fz * fz)
                    if (flen < 1e-9f) continue
                    fx /= flen; fy /= flen; fz /= flen
                    val corners = intArrayOf(i0, i1, i2)
                    val points = arrayOf(c0, c1, c2)
                    for (k in 0..2) {
                        val src = corners[k]
                        val p = points[k]
                        outP.add3(p[0], p[1], p[2])
                        if (hasNrm) {
                            transformNormal(m, nrm!![src * 3], nrm[src * 3 + 1], nrm[src * 3 + 2], tmp)
                            outN.add3(tmp[0], tmp[1], tmp[2])
                        } else {
                            outN.add3(fx, fy, fz)
                        }
                        if (hasUv) outUv.add2(uv!![src * 2], 1f - uv[src * 2 + 1]) else outUv.add2(0f, 0f)
                        outI.add(outI.n)
                    }
                }
            }
        }

        fun walk(nodeIndex: Int, parent: FloatArray, depth: Int) {
            if (depth > 32) return
            val node = obj(nodes.getOrNull(nodeIndex)) ?: return
            val world = mul(parent, nodeMatrix(node))
            val meshIndex = num(node["mesh"], -1.0).toInt()
            if (meshIndex >= 0) emitMesh(meshIndex, world)
            for (child in list(node["children"])) walk(num(child).toInt(), world, depth + 1)
        }

        val identity = FloatArray(16).also { it[0] = 1f; it[5] = 1f; it[10] = 1f; it[15] = 1f }
        if (scenes.isNotEmpty()) {
            val scene = obj(scenes.getOrNull(num(root["scene"], 0.0).toInt()) ?: scenes[0])
            for (n in list(scene?.get("nodes"))) walk(num(n).toInt(), identity, 0)
        } else if (nodes.isNotEmpty()) {
            val children = HashSet<Int>()
            for (raw in nodes) {
                val node = obj(raw) ?: continue
                for (c in list(node["children"])) children.add(num(c).toInt())
            }
            for (i in nodes.indices) if (!children.contains(i)) walk(i, identity, 0)
        } else {
            for (i in meshes.indices) emitMesh(i, identity)
        }

        val tris = outI.n / 3
        if (tris == 0) return null
        val count = tris * 3
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var maxR2 = 0f
        for (i in 0 until count) {
            val y = outP.a[i * 3 + 1]
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            val x = outP.a[i * 3]
            val z = outP.a[i * 3 + 2]
            val r2 = x * x + z * z
            if (r2 > maxR2) maxR2 = r2
        }
        return ObjModel(
            outP.a.copyOf(outP.n),
            outUv.a.copyOf(outUv.n),
            outN.a.copyOf(outN.n),
            outI.a.copyOf(outI.n),
            if (minY == Float.MAX_VALUE) 0f else minY,
            if (maxY == -Float.MAX_VALUE) 0f else maxY,
            sqrt(maxR2),
        )
    }

    // ------------------------------------------------------------- transforms

    private fun transform(m: FloatArray, x: Float, y: Float, z: Float, out: FloatArray) {
        out[0] = m[0] * x + m[4] * y + m[8] * z + m[12]
        out[1] = m[1] * x + m[5] * y + m[9] * z + m[13]
        out[2] = m[2] * x + m[6] * y + m[10] * z + m[14]
    }

    private fun transformNormal(m: FloatArray, x: Float, y: Float, z: Float, out: FloatArray) {
        val nx = m[0] * x + m[4] * y + m[8] * z
        val ny = m[1] * x + m[5] * y + m[9] * z
        val nz = m[2] * x + m[6] * y + m[10] * z
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len > 1e-6f) {
            out[0] = nx / len; out[1] = ny / len; out[2] = nz / len
        } else {
            out[0] = 0f; out[1] = 1f; out[2] = 0f
        }
    }

    /** Column-major `a * b`: the result applies b first, then a. */
    internal fun mul(a: FloatArray, b: FloatArray): FloatArray {
        val out = FloatArray(16)
        for (c in 0 until 4) {
            for (r in 0 until 4) {
                var v = 0f
                for (k in 0 until 4) v += a[k * 4 + r] * b[c * 4 + k]
                out[c * 4 + r] = v
            }
        }
        return out
    }

    /** A node's local matrix: its 16 float `matrix`, or its T * R * S. */
    internal fun nodeMatrix(node: Map<*, *>): FloatArray {
        val raw = list(node["matrix"])
        if (raw.size == 16) return FloatArray(16) { num(raw[it]).toFloat() }
        val t = list(node["translation"])
        val r = list(node["rotation"])
        val s = list(node["scale"])
        val tx = if (t.size == 3) num(t[0]).toFloat() else 0f
        val ty = if (t.size == 3) num(t[1]).toFloat() else 0f
        val tz = if (t.size == 3) num(t[2]).toFloat() else 0f
        val sx = if (s.size == 3) num(s[0]).toFloat() else 1f
        val sy = if (s.size == 3) num(s[1]).toFloat() else 1f
        val sz = if (s.size == 3) num(s[2]).toFloat() else 1f
        var qx = 0f; var qy = 0f; var qz = 0f; var qw = 1f
        if (r.size == 4) {
            qx = num(r[0]).toFloat(); qy = num(r[1]).toFloat()
            qz = num(r[2]).toFloat(); qw = num(r[3]).toFloat()
        }
        val x2 = qx + qx; val y2 = qy + qy; val z2 = qz + qz
        val xx = qx * x2; val xy = qx * y2; val xz = qx * z2
        val yy = qy * y2; val yz = qy * z2; val zz = qz * z2
        val wx = qw * x2; val wy = qw * y2; val wz = qw * z2
        val out = FloatArray(16)
        out[0] = (1f - (yy + zz)) * sx
        out[1] = (xy + wz) * sx
        out[2] = (xz - wy) * sx
        out[3] = 0f
        out[4] = (xy - wz) * sy
        out[5] = (1f - (xx + zz)) * sy
        out[6] = (yz + wx) * sy
        out[7] = 0f
        out[8] = (xz + wy) * sz
        out[9] = (yz - wx) * sz
        out[10] = (1f - (xx + yy)) * sz
        out[11] = 0f
        out[12] = tx
        out[13] = ty
        out[14] = tz
        out[15] = 1f
        return out
    }

    // ----------------------------------------------------------------- buffered

    private fun readI16(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun readI32(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or
            ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or
            ((b[o + 3].toInt() and 0xFF) shl 24)

    private fun readF32(b: ByteArray, o: Int): Float = Float.fromBits(readI32(b, o))

    // -------------------------------------------------------------------- json

    private fun obj(v: Any?): Map<*, *>? = v as? Map<*, *>

    private fun list(v: Any?): List<*> = (v as? List<*>) ?: emptyList<Any?>()

    private fun str(v: Any?): String? = v as? String

    private fun num(v: Any?, fallback: Double = 0.0): Double = (v as? Number)?.toDouble() ?: fallback

    /** A tiny JSON reader: objects, arrays, strings, numbers, true/false/null. */
    private class Json(private val s: String) {
        private var i = 0

        fun parse(): Any? {
            skip()
            return value()
        }

        private fun skip() {
            while (i < s.length && s[i] <= ' ') i++
        }

        private fun value(): Any? {
            skip()
            if (i >= s.length) return null
            return when (s[i]) {
                '{' -> objectValue()
                '[' -> arrayValue()
                '"' -> stringValue()
                't' -> { i += 4; true }
                'f' -> { i += 5; false }
                'n' -> { i += 4; null }
                else -> numberValue()
            }
        }

        private fun objectValue(): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            i++ // {
            while (i < s.length) {
                skip()
                if (i >= s.length) break
                if (s[i] == '}') { i++; break }
                if (s[i] == ',') { i++; continue }
                val key = stringValue()
                skip()
                if (i < s.length && s[i] == ':') i++
                map[key] = value()
            }
            return map
        }

        private fun arrayValue(): List<Any?> {
            val out = ArrayList<Any?>()
            i++ // [
            while (i < s.length) {
                skip()
                if (i >= s.length) break
                if (s[i] == ']') { i++; break }
                if (s[i] == ',') { i++; continue }
                out.add(value())
            }
            return out
        }

        private fun stringValue(): String {
            val sb = StringBuilder()
            if (i < s.length && s[i] == '"') i++
            while (i < s.length) {
                val c = s[i++]
                if (c == '"') break
                if (c != '\\') {
                    sb.append(c)
                    continue
                }
                if (i >= s.length) break
                when (val e = s[i++]) {
                    'n' -> sb.append('\n')
                    't' -> sb.append('\t')
                    'r' -> sb.append('\r')
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    'u' -> {
                        if (i + 4 <= s.length) {
                            val code = s.substring(i, i + 4).toIntOrNull(16)
                            if (code != null) sb.append(code.toChar())
                            i += 4
                        }
                    }
                    else -> sb.append(e)
                }
            }
            return sb.toString()
        }

        private fun numberValue(): Double {
            val start = i
            while (i < s.length) {
                val c = s[i]
                if ((c in '0'..'9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') i++ else break
            }
            if (i == start) { i++; return 0.0 }
            return s.substring(start, i).toDoubleOrNull() ?: 0.0
        }
    }
}
