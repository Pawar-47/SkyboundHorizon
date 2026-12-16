package com.pawar.skyboundhorizon

import com.pawar.skyboundhorizon.render.GltfLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure JVM checks for the glTF reader that brings the Poly by Google birds, the Bestiary
 * monsters and the Medieval Village kit into the game: the GLB container, accessors, node
 * transforms, missing normals and bad input.
 */
class GltfLoaderTest {

    private fun glb(json: String, bin: ByteArray): ByteArray {
        val jsonBytes = json.toByteArray(Charsets.UTF_8)
        val jsonPad = (4 - jsonBytes.size % 4) % 4
        val binPad = (4 - bin.size % 4) % 4
        val jsonLen = jsonBytes.size + jsonPad
        val binLen = bin.size + binPad
        val total = 12 + 8 + jsonLen + 8 + binLen
        val buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(0x46546C67)
        buf.putInt(2)
        buf.putInt(total)
        buf.putInt(jsonLen)
        buf.putInt(0x4E4F534A)
        buf.put(jsonBytes)
        repeat(jsonPad) { buf.put(' '.code.toByte()) }
        buf.putInt(binLen)
        buf.putInt(0x004E4942)
        buf.put(bin)
        repeat(binPad) { buf.put(0) }
        return buf.array()
    }

    private fun bin(vararg parts: ByteArray): ByteArray {
        var size = 0
        for (p in parts) size += p.size
        val out = ByteArray(size)
        var at = 0
        for (p in parts) {
            System.arraycopy(p, 0, out, at, p.size)
            at += p.size
        }
        return out
    }

    private fun floats(vararg v: Float): ByteArray {
        val b = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (f in v) b.putFloat(f)
        return b.array()
    }

    private fun shorts(vararg v: Int): ByteArray {
        val b = ByteBuffer.allocate(v.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in v) b.putShort(s.toShort())
        return b.array()
    }

    /** One triangle with positions, UVs and no normals, in a GLB with a BIN chunk. */
    private fun triangleJson(extraNodes: String = ""): String =
        """
        {
          "asset": {"version": "2.0"},
          "scene": 0,
          "scenes": [{"nodes": [0]}],
          "nodes": [{"mesh": 0}$extraNodes],
          "meshes": [{"primitives": [
            {"attributes": {"POSITION": 0, "TEXCOORD_0": 1}, "indices": 2}
          ]}],
          "accessors": [
            {"bufferView": 0, "componentType": 5126, "count": 3, "type": "VEC3"},
            {"bufferView": 0, "byteOffset": 12, "componentType": 5126, "count": 3, "type": "VEC2"},
            {"bufferView": 1, "componentType": 5123, "count": 3, "type": "SCALAR"}
          ],
          "bufferViews": [
            {"buffer": 0, "byteOffset": 0, "byteLength": 60, "byteStride": 20},
            {"buffer": 0, "byteOffset": 60, "byteLength": 6}
          ],
          "buffers": [{"byteLength": 66}]
        }
        """.trimIndent()

    private fun triangleBin(): ByteArray {
        // interleaved VEC3 position + VEC2 uv per vertex, stride 20 bytes
        val b = ByteBuffer.allocate(60).order(ByteOrder.LITTLE_ENDIAN)
        b.putFloat(0f); b.putFloat(0f); b.putFloat(0f); b.putFloat(0f); b.putFloat(0f)
        b.putFloat(1f); b.putFloat(0f); b.putFloat(0f); b.putFloat(1f); b.putFloat(0f)
        b.putFloat(0f); b.putFloat(1f); b.putFloat(0f); b.putFloat(0f); b.putFloat(1f)
        return bin(b.array(), shorts(0, 1, 2))
    }

    @Test
    fun readsATriangleFromGlbWithTheVFlip() {
        val model = GltfLoader.parse(glb(triangleJson(), triangleBin()))
        assertNotNull(model)
        model!!
        assertEquals(9, model.positions.size)
        assertEquals(6, model.uvs.size)
        assertEquals(9, model.normals.size)
        assertEquals(3, model.indices.size)
        assertEquals(0f, model.minY, 1e-5f)
        assertEquals(1f, model.maxY, 1e-5f)
        assertEquals(1f, model.radius, 1e-5f)
        // OBJ is bottom-left origin, Filament samples top-left, so V is flipped: the
        // triangle's UVs are (0,0) (1,0) (0,1) and come out as v = 1, 1, 0
        assertEquals(1f, model.uvs[1], 1e-5f)
        assertEquals(1f, model.uvs[3], 1e-5f)
        assertEquals(0f, model.uvs[5], 1e-5f)
        // no NORMAL accessor: the face normal comes from the triangle itself
        assertEquals(0f, model.normals[0], 1e-5f)
        assertEquals(0f, model.normals[1], 1e-5f)
        assertEquals(1f, model.normals[2], 1e-5f)
    }

    @Test
    fun nodeTranslationMovesTheMesh() {
        val model = GltfLoader.parseText(
            triangleJson("").replace("{\"mesh\": 0}", "{\"mesh\": 0, \"translation\": [10, 0, 0]}"),
            triangleBin()
        )
        assertNotNull(model)
        model!!
        assertEquals(10f, model.positions[0], 1e-4f)
        assertEquals(11f, model.positions[3], 1e-4f)
        assertEquals(10f, model.positions[6], 1e-4f)
    }

    @Test
    fun nodeRotationMatrixTurnsARightHandedQuaternion() {
        // 90 degrees about +Y sends +X to -Z
        val half = kotlin.math.sqrt(0.5f)
        val m = GltfLoader.nodeMatrix(mapOf("rotation" to listOf(0.0, half.toDouble(), 0.0, half.toDouble())))
        val out = FloatArray(3)
        // transform (1,0,0) by hand: x' = m0, y' = m1, z' = m2
        out[0] = m[0]; out[1] = m[1]; out[2] = m[2]
        assertEquals(0f, out[0], 1e-4f)
        assertEquals(0f, out[1], 1e-4f)
        assertEquals(-1f, out[2], 1e-4f)
    }

    @Test
    fun translateThenRotateComposesInOrder() {
        val t = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 5f, 0f, 0f, 1f)
        val s = floatArrayOf(2f, 0f, 0f, 0f, 0f, 2f, 0f, 0f, 0f, 0f, 2f, 0f, 0f, 0f, 0f, 1f)
        // translation * scale, the glTF node order: the point is scaled first, then moved,
        // so the composed translation stays 5 and the scale stays 2
        val m = GltfLoader.mul(t, s)
        assertEquals(5f, m[12], 1e-5f)
        assertEquals(2f, m[0], 1e-5f)
    }

    @Test
    fun malformedInputReturnsNull() {
        assertNull(GltfLoader.parse(ByteArray(0)))
        assertNull(GltfLoader.parse(ByteArray(64)))
        assertNull(GltfLoader.parseText("not json", null))
        assertNull(GltfLoader.parseText("{}", null))
        assertNull(GltfLoader.parseText("{\"meshes\": []}", ByteArray(4)))
        // a truncated GLB chunk header is rejected, never read out of bounds
        val bytes = glb(triangleJson(), triangleBin())
        assertNull(GltfLoader.parse(bytes.copyOf(16)))
    }

    @Test
    fun emptyPrimitiveListIsRejected() {
        val json = """
            {"asset": {"version": "2.0"}, "meshes": [{"primitives": []}], "nodes": [{"mesh": 0}],
             "accessors": [], "bufferViews": [], "buffers": [{"byteLength": 4}]}
        """.trimIndent()
        assertNull(GltfLoader.parseText(json, ByteArray(4)))
    }

    @Test
    fun boundsComeFromTheTransformedVertices() {
        val model = GltfLoader.parseText(
            triangleJson("").replace("{\"mesh\": 0}", "{\"mesh\": 0, \"scale\": [2, 2, 2]}"),
            triangleBin()
        )
        assertNotNull(model)
        model!!
        assertEquals(2f, model.maxY, 1e-4f)
        assertEquals(2f, model.radius, 1e-4f)
        assertTrue(model.indices[1] == 1 && model.indices[2] == 2)
    }
}
