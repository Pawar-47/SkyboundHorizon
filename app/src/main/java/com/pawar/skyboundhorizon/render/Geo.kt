package com.pawar.skyboundhorizon.render

import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.IndexBuffer
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.VertexBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * CPU side geometry builder. Vertices are interleaved as
 *   position(3f) | tangent frame quaternion(4f) | uv0(2f) | colour(4f)  = 52 bytes
 * which is what every Skybound material expects (`uv0, color, tangents`).
 */
class MeshData(capacity: Int = 512) {

    var verts = FloatArray(capacity * STRIDE_FLOATS)
        private set
    var vcount = 0
        private set
    var indices = IntArray(capacity * 2)
        private set
    var icount = 0
        private set

    var minX = Float.MAX_VALUE; private set
    var minY = Float.MAX_VALUE; private set
    var minZ = Float.MAX_VALUE; private set
    var maxX = -Float.MAX_VALUE; private set
    var maxY = -Float.MAX_VALUE; private set
    var maxZ = -Float.MAX_VALUE; private set

    fun reset() {
        vcount = 0
        icount = 0
        minX = Float.MAX_VALUE; minY = Float.MAX_VALUE; minZ = Float.MAX_VALUE
        maxX = -Float.MAX_VALUE; maxY = -Float.MAX_VALUE; maxZ = -Float.MAX_VALUE
    }

    private fun ensureVerts(extra: Int) {
        val need = (vcount + extra) * STRIDE_FLOATS
        if (need > verts.size) {
            var size = verts.size
            while (size < need) size *= 2
            verts = verts.copyOf(size)
        }
    }

    private fun ensureIndices(extra: Int) {
        val need = icount + extra
        if (need > indices.size) {
            var size = indices.size
            while (size < need) size *= 2
            indices = indices.copyOf(size)
        }
    }

    fun vertex(
        px: Float, py: Float, pz: Float,
        nx: Float, ny: Float, nz: Float,
        tx: Float, ty: Float, tz: Float,
        u: Float, v: Float,
        r: Float, g: Float, b: Float, a: Float = 1.0f
    ) {
        ensureVerts(1)
        var qx = 0.0f
        var qy = 0.0f
        var qz = 0.0f
        var qw = 1.0f
        // orthonormalise the frame: N, T', B = N x T'
        val nlen = sqrt(nx * nx + ny * ny + nz * nz)
        if (nlen > 1e-6f) {
            val nnx = nx / nlen
            val nny = ny / nlen
            val nnz = nz / nlen
            var ttx = tx
            var tty = ty
            var ttz = tz
            val dot = ttx * nnx + tty * nny + ttz * nnz
            ttx -= nnx * dot
            tty -= nny * dot
            ttz -= nnz * dot
            var tlen = sqrt(ttx * ttx + tty * tty + ttz * ttz)
            if (tlen < 1e-5f) {
                // pick any tangent perpendicular to the normal
                if (kotlin.math.abs(nny) < 0.9f) {
                    ttx = nnz; tty = 0.0f; ttz = -nnx
                } else {
                    ttx = 0.0f; tty = -nnz; ttz = nny
                }
                tlen = sqrt(ttx * ttx + tty * tty + ttz * ttz)
                if (tlen < 1e-6f) tlen = 1.0f
            }
            ttx /= tlen; tty /= tlen; ttz /= tlen

            val bx = nny * ttz - nnz * tty
            val by = nnz * ttx - nnx * ttz
            val bz = nnx * tty - nny * ttx

            // rotation matrix columns: T, B, N
            val r00 = ttx; val r01 = bx; val r02 = nnx
            val r10 = tty; val r11 = by; val r12 = nny
            val r20 = ttz; val r21 = bz; val r22 = nnz

            val trace = r00 + r11 + r22
            if (trace > 0.0f) {
                val s = 2.0f * sqrt(trace + 1.0f)
                qw = 0.25f * s
                qx = (r21 - r12) / s
                qy = (r02 - r20) / s
                qz = (r10 - r01) / s
            } else if (r00 > r11 && r00 > r22) {
                val s = 2.0f * sqrt(1.0f + r00 - r11 - r22)
                qw = (r21 - r12) / s
                qx = 0.25f * s
                qy = (r01 + r10) / s
                qz = (r02 + r20) / s
            } else if (r11 > r22) {
                val s = 2.0f * sqrt(1.0f + r11 - r00 - r22)
                qw = (r02 - r20) / s
                qx = (r01 + r10) / s
                qy = 0.25f * s
                qz = (r12 + r21) / s
            } else {
                val s = 2.0f * sqrt(1.0f + r22 - r00 - r11)
                qw = (r10 - r01) / s
                qx = (r02 + r20) / s
                qy = (r12 + r21) / s
                qz = 0.25f * s
            }
        }

        var o = vcount * STRIDE_FLOATS
        verts[o++] = px; verts[o++] = py; verts[o++] = pz
        verts[o++] = qx; verts[o++] = qy; verts[o++] = qz; verts[o++] = qw
        verts[o++] = u; verts[o++] = v
        verts[o++] = r; verts[o++] = g; verts[o++] = b; verts[o++] = a
        vcount++

        if (px < minX) minX = px
        if (py < minY) minY = py
        if (pz < minZ) minZ = pz
        if (px > maxX) maxX = px
        if (py > maxY) maxY = py
        if (pz > maxZ) maxZ = pz
    }

    fun tri(a: Int, b: Int, c: Int) {
        ensureIndices(3)
        indices[icount++] = a
        indices[icount++] = b
        indices[icount++] = c
    }

    fun quad(a: Int, b: Int, c: Int, d: Int) {
        tri(a, b, c)
        tri(a, c, d)
    }

    val vertexCount: Int get() = vcount
    val indexCount: Int get() = icount
    val isEmpty: Boolean get() = icount == 0

    fun bounds(): FloatArray = floatArrayOf(minX, minY, minZ, maxX, maxY, maxZ)

    fun upload(engine: Engine): UploadedMesh {
        val strideBytes = STRIDE_FLOATS * 4
        val vb = VertexBuffer.Builder()
            .vertexCount(vcount)
            .bufferCount(1)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, strideBytes)
            .attribute(VertexBuffer.VertexAttribute.TANGENTS, 0, VertexBuffer.AttributeType.FLOAT4, 12, strideBytes)
            .attribute(VertexBuffer.VertexAttribute.UV0, 0, VertexBuffer.AttributeType.FLOAT2, 28, strideBytes)
            .attribute(VertexBuffer.VertexAttribute.COLOR, 0, VertexBuffer.AttributeType.FLOAT4, 36, strideBytes)
            .build(engine)

        val vbytes = ByteBuffer.allocateDirect(vcount * strideBytes).order(ByteOrder.nativeOrder())
        val vf = vbytes.asFloatBuffer()
        vf.put(verts, 0, vcount * STRIDE_FLOATS)
        vbytes.position(0)
        vbytes.limit(vcount * strideBytes)
        vb.setBufferAt(engine, 0, vbytes)

        val useShort = vcount < 65536
        val ib = IndexBuffer.Builder()
            .indexCount(icount)
            .bufferType(if (useShort) IndexBuffer.Builder.IndexType.USHORT else IndexBuffer.Builder.IndexType.UINT)
            .build(engine)

        if (useShort) {
            val ibytes = ByteBuffer.allocateDirect(icount * 2).order(ByteOrder.nativeOrder())
            val sb = ibytes.asShortBuffer()
            for (i in 0 until icount) sb.put(indices[i].toShort())
            ibytes.position(0)
            ibytes.limit(icount * 2)
            ib.setBuffer(engine, ibytes)
        } else {
            val ibytes = ByteBuffer.allocateDirect(icount * 4).order(ByteOrder.nativeOrder())
            val sb = ibytes.asIntBuffer()
            sb.put(indices, 0, icount)
            ibytes.position(0)
            ibytes.limit(icount * 4)
            ib.setBuffer(engine, ibytes)
        }

        return UploadedMesh(vb, ib, icount, bounds())
    }

    companion object {
        const val STRIDE_FLOATS = 13
        const val STRIDE_BYTES = STRIDE_FLOATS * 4
    }
}

class UploadedMesh(
    val vertexBuffer: VertexBuffer,
    val indexBuffer: IndexBuffer,
    val indexCount: Int,
    val bounds: FloatArray,
) {
    fun destroy(engine: Engine) {
        engine.destroyVertexBuffer(vertexBuffer)
        engine.destroyIndexBuffer(indexBuffer)
    }
}

object Geo {
    /** Adds a flat (optionally tilted) alpha card spanning p0..p3, wound CCW. */
    fun card(
        mesh: MeshData,
        p0: FloatArray, p1: FloatArray, p2: FloatArray, p3: FloatArray,
        uScale: Float, vScale: Float,
        r: Float, g: Float, b: Float,
    ) {
        val nx = (p1[1] - p0[1]) * (p2[2] - p0[2]) - (p1[2] - p0[2]) * (p2[1] - p0[1])
        val ny = (p1[2] - p0[2]) * (p2[0] - p0[0]) - (p1[0] - p0[0]) * (p2[2] - p0[2])
        val nz = (p1[0] - p0[0]) * (p2[1] - p0[1]) - (p1[1] - p0[1]) * (p2[0] - p0[0])
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        val inv = if (len > 1e-6f) 1.0f / len else 0.0f
        val n0x = nx * inv; val n0y = ny * inv; val n0z = nz * inv
        // tangent along p0 -> p1, lifted toward +Y so foliage normals stay soft
        val tx = p1[0] - p0[0]
        val ty = p1[1] - p0[1]
        val tz = p1[2] - p0[2]
        val base = mesh.vertexCount
        mesh.vertex(p0[0], p0[1], p0[2], n0x, n0y * 0.55f + 0.45f, n0z, tx, ty, tz, 0.0f, 0.0f, r, g, b)
        mesh.vertex(p1[0], p1[1], p1[2], n0x, n0y * 0.55f + 0.45f, n0z, tx, ty, tz, uScale, 0.0f, r, g, b)
        mesh.vertex(p2[0], p2[1], p2[2], n0x, n0y * 0.55f + 0.45f, n0z, tx, ty, tz, uScale, vScale, r, g, b)
        mesh.vertex(p3[0], p3[1], p3[2], n0x, n0y * 0.55f + 0.45f, n0z, tx, ty, tz, 0.0f, vScale, r, g, b)
        mesh.quad(base, base + 1, base + 2, base + 3)
    }

    fun createRenderable(
        engine: Engine,
        renderableManager: RenderableManager,
        entity: Int,
        mesh: UploadedMesh,
        material: MaterialInstance,
        castShadows: Boolean = true,
        receiveShadows: Boolean = true,
        culling: Boolean = true,
        priority: Int = 4,
    ) {
        val b = mesh.bounds
        val box = Box(
            floatArrayOf((b[0] + b[3]) * 0.5f, (b[1] + b[4]) * 0.5f, (b[2] + b[5]) * 0.5f),
            floatArrayOf(
                (b[3] - b[0]) * 0.5f + 0.01f,
                (b[4] - b[1]) * 0.5f + 0.01f,
                (b[5] - b[2]) * 0.5f + 0.01f
            )
        )
        RenderableManager.Builder(1)
            .boundingBox(box)
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, mesh.vertexBuffer, mesh.indexBuffer)
            .material(0, material)
            .priority(priority)
            .castShadows(castShadows)
            .receiveShadows(receiveShadows)
            .culling(culling)
            .build(engine, entity)
    }

    fun mat4Identity(): FloatArray = FloatArray(16).also {
        it[0] = 1f; it[5] = 1f; it[10] = 1f; it[15] = 1f
    }

    /** Column-major transform from a right/up/forward basis and origin. */
    fun mat4FromBasis(
        out: FloatArray,
        rx: Float, ry: Float, rz: Float,
        ux: Float, uy: Float, uz: Float,
        fx: Float, fy: Float, fz: Float,
        px: Float, py: Float, pz: Float,
    ): FloatArray {
        out[0] = rx; out[1] = ry; out[2] = rz; out[3] = 0f
        out[4] = ux; out[5] = uy; out[6] = uz; out[7] = 0f
        out[8] = fx; out[9] = fy; out[10] = fz; out[11] = 0f
        out[12] = px; out[13] = py; out[14] = pz; out[15] = 1f
        return out
    }

    fun mat4RotationZ(out: FloatArray, angle: Float, translationX: Float = 0f): FloatArray {
        val c = kotlin.math.cos(angle)
        val s = kotlin.math.sin(angle)
        out[0] = c; out[1] = s; out[2] = 0f; out[3] = 0f
        out[4] = -s; out[5] = c; out[6] = 0f; out[7] = 0f
        out[8] = 0f; out[9] = 0f; out[10] = 1f; out[11] = 0f
        out[12] = translationX; out[13] = 0f; out[14] = 0f; out[15] = 1f
        return out
    }

    fun mat4Translation(out: FloatArray, x: Float, y: Float, z: Float): FloatArray {
        java.util.Arrays.fill(out, 0f)
        out[0] = 1f; out[5] = 1f; out[10] = 1f; out[15] = 1f
        out[12] = x; out[13] = y; out[14] = z
        return out
    }

    fun mat4Scale(out: FloatArray, s: Float): FloatArray {
        java.util.Arrays.fill(out, 0f)
        out[0] = s; out[5] = s; out[10] = s; out[15] = 1f
        return out
    }
}