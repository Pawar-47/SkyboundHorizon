package com.pawar.skyboundhorizon.render

import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.TransformManager
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The player's bird: a lofted body with a sculpted skull and beak, a fanned tail and two jointed
 * wings carrying layered primaries. Wings are separate nodes (shoulder -> elbow) so the flap is
 * a real two segment motion instead of a skinned approximation.
 *
 * Local space: +X right, +Y up, -Z forward (nose).
 */
class BirdModel(
    private val engine: Engine,
    private val scene: Scene,
    private val transforms: TransformManager,
    private val renderables: RenderableManager,
    private val material: MaterialInstance,
    private val scale: Float = 1.0f,
) {

    private var rootEntity = 0
    private var bodyEntity = 0
    private var innerLeft = 0
    private var innerRight = 0
    private var outerLeft = 0
    private var outerRight = 0

    private var bodyMesh: UploadedMesh? = null
    private var innerMesh: UploadedMesh? = null
    private var innerMeshL: UploadedMesh? = null
    private var outerMesh: UploadedMesh? = null
    private var outerMeshL: UploadedMesh? = null

    private val matrix = FloatArray(16)
    private val innerMatrix = FloatArray(16)
    private val outerMatrix = FloatArray(16)

    private val shoulderX = 0.135f
    private val elbowX = 0.455f

    private val belly = floatArrayOf(0.80f, 0.70f, 0.52f)
    private val back = floatArrayOf(0.27f, 0.185f, 0.105f)
    private val flank = floatArrayOf(0.50f, 0.36f, 0.20f)
    private val gold = floatArrayOf(0.66f, 0.49f, 0.24f)
    private val primaryDark = floatArrayOf(0.16f, 0.135f, 0.115f)
    private val primaryTip = floatArrayOf(0.62f, 0.55f, 0.46f)

    var visible = true
        set(value) {
            if (field == value && rootEntity != 0) return
            field = value
            if (rootEntity != 0) {
                if (value) scene.addEntity(rootEntity) else scene.removeEntity(rootEntity)
            }
        }

    fun create() {
        rootEntity = EntityManager.get().create()
        transforms.create(rootEntity)
        transforms.setTransform(rootEntity, Geo.mat4Identity())
        scene.addEntity(rootEntity)
        com.pawar.skyboundhorizon.Diag.log("bird: root")

        val body = buildPart(buildBody(), rootEntity, Geo.mat4Identity())
        bodyEntity = body.first
        bodyMesh = body.second
        com.pawar.skyboundhorizon.Diag.log("bird: body")

        val right = buildPart(buildWing(1f, true), rootEntity, Geo.mat4Translation(FloatArray(16), shoulderX, 0f, 0f))
        innerRight = right.first
        innerMesh = right.second
        com.pawar.skyboundhorizon.Diag.log("bird: inner right")

        val left = buildPart(buildWing(-1f, true), rootEntity, Geo.mat4Translation(FloatArray(16), -shoulderX, 0f, 0f))
        innerLeft = left.first
        innerMeshL = left.second
        com.pawar.skyboundhorizon.Diag.log("bird: inner left")

        val outerR = buildPart(buildWing(1f, false), innerRight, Geo.mat4Translation(FloatArray(16), elbowX, 0f, 0f))
        outerRight = outerR.first
        outerMesh = outerR.second
        com.pawar.skyboundhorizon.Diag.log("bird: outer right")

        val outerL = buildPart(buildWing(-1f, false), innerLeft, Geo.mat4Translation(FloatArray(16), -elbowX, 0f, 0f))
        outerLeft = outerL.first
        outerMeshL = outerL.second
        com.pawar.skyboundhorizon.Diag.log("bird: outer left")
    }

    private fun buildPart(mesh: MeshData, parent: Int, local: FloatArray): Pair<Int, UploadedMesh> {
        val entity = EntityManager.get().create()
        transforms.create(entity)
        transforms.setParent(entity, parent)
        transforms.setTransform(entity, local)
        com.pawar.skyboundhorizon.Diag.log("part: entity")
        val uploaded = mesh.upload(engine)
        com.pawar.skyboundhorizon.Diag.log("part: mesh ${mesh.vertexCount}v ${mesh.indexCount}i")
        Geo.createRenderable(engine, renderables, entity, uploaded, material, castShadows = true, receiveShadows = true)
        com.pawar.skyboundhorizon.Diag.log("part: renderable")
        return entity to uploaded
    }

    // ---------------------------------------------------------------- body

    private fun buildBody(): MeshData {
        val mesh = MeshData(512)
        val stations = arrayOf(
            floatArrayOf(0.62f, 0.020f, 0.010f),
            floatArrayOf(0.52f, 0.070f, 0.012f),
            floatArrayOf(0.38f, 0.140f, 0.018f),
            floatArrayOf(0.20f, 0.195f, 0.024f),
            floatArrayOf(0.02f, 0.215f, 0.026f),
            floatArrayOf(-0.14f, 0.195f, 0.040f),
            floatArrayOf(-0.28f, 0.150f, 0.075f),
            floatArrayOf(-0.38f, 0.120f, 0.115f),
            floatArrayOf(-0.48f, 0.135f, 0.150f),
            floatArrayOf(-0.56f, 0.090f, 0.148f),
        )
        val seg = 12
        val base = mesh.vertexCount

        for (s in stations.indices) {
            val z = stations[s][0]
            val r = stations[s][1]
            val cy = stations[s][2]
            val slope = if (s == 0) 0f else if (s == stations.size - 1) 0f
            else (stations[s - 1][1] - stations[s + 1][1]) / 0.2f
            for (k in 0 until seg) {
                val a = k.toFloat() / seg * 6.2831855f
                val cs = cos(a)
                val sn = sin(a)
                val x = cs * r * 0.86f
                val y = cy + sn * r
                var nx = cs
                var ny = sn
                var nz = -slope
                val len = sqrt(nx * nx + ny * ny + nz * nz)
                nx /= len; ny /= len; nz /= len

                val up = (sn * 0.5f + 0.5f).coerceIn(0f, 1f)
                val col = if (s >= 7) gold else lerp3(belly, back, up)
                val side = 0.25f * (1f - up)
                val r0 = col[0] * (1f - side) + flank[0] * side
                val g0 = col[1] * (1f - side) + flank[1] * side
                val b0 = col[2] * (1f - side) + flank[2] * side

                mesh.vertex(
                    x, y, z, nx, ny, nz,
                    0f, sn, cs,
                    k.toFloat() / seg * 3f, s.toFloat() / stations.size.toFloat() * 4f,
                    r0, g0, b0, 1f
                )
            }
        }
        for (s in 0 until stations.size - 1) {
            for (k in 0 until seg) {
                val k1 = (k + 1) % seg
                val a = base + s * seg + k
                val b = base + s * seg + k1
                val c = base + (s + 1) * seg + k1
                val d = base + (s + 1) * seg + k
                mesh.tri(a, d, c)
                mesh.tri(a, c, b)
            }
        }

        addBeak(mesh)
        addTail(mesh)
        return mesh
    }

    private fun addBeak(mesh: MeshData) {
        val zBase = -0.545f
        val yBase = 0.150f
        val tipZ = -0.74f
        val tipY = 0.135f
        val base = mesh.vertexCount
        val ring = 4
        for (k in 0 until ring) {
            val a = k.toFloat() / ring * 6.2831855f
            val cs = cos(a)
            val sn = sin(a)
            mesh.vertex(
                cs * 0.055f, yBase + sn * 0.050f, zBase + 0.01f,
                cs, sn, -0.35f,
                0f, sn, cs,
                (k + 0.5f) / ring, 0f,
                0.88f, 0.68f, 0.22f, 1f
            )
        }
        val centre = mesh.vertexCount
        mesh.vertex(0f, tipY, tipZ, 0f, 0f, -1f, 1f, 0f, 0f, 0.5f, 1f, 0.92f, 0.74f, 0.26f, 1f)
        for (k in 0 until ring) {
            val k1 = (k + 1) % ring
            // ring is wound backwards from the body, so flip to face outwards
            mesh.tri(base + k1, base + k, centre)
        }
    }

    private fun addTail(mesh: MeshData) {
        val rootZ = 0.50f
        val feathers = 5
        for (f in 0 until feathers) {
            val t = if (feathers == 1) 0f else f.toFloat() / (feathers - 1) * 2f - 1f
            val spread = t * 0.26f
            val length = 0.62f - kotlin.math.abs(t) * 0.12f
            val width = 0.075f
            val p0 = floatArrayOf(spread * 0.4f - width, 0.015f, rootZ)
            val p1 = floatArrayOf(spread * 0.4f + width, 0.015f, rootZ)
            val p2 = floatArrayOf(spread * 1.6f + width * 0.5f, -0.02f, rootZ + length)
            val p3 = floatArrayOf(spread * 1.6f - width * 0.5f, -0.02f, rootZ + length)
            val col = lerp3(primaryDark, gold, 0.35f)
            quad(mesh, p0, p1, p2, p3, col[0], col[1], col[2])
        }
    }

    // ---------------------------------------------------------------- wings

    private fun buildWing(side: Float, inner: Boolean): MeshData {
        val mesh = MeshData(512)
        if (inner) {
            val stations = arrayOf(
                floatArrayOf(0.00f, -0.20f, 0.30f, 0.010f),
                floatArrayOf(0.14f, -0.245f, 0.335f, 0.030f),
                floatArrayOf(0.28f, -0.225f, 0.300f, 0.042f),
                floatArrayOf(0.455f, -0.165f, 0.205f, 0.050f),
            )
            buildMembrane(mesh, stations, side)
            // secondaries along the trailing edge
            val count = 6
            for (i in 0 until count) {
                val t = i.toFloat() / (count - 1)
                val x = 0.06f + t * 0.36f
                val rootZ = 0.24f + t * 0.02f
                val len = 0.30f - t * 0.06f
                addFeather(mesh, side, x, 0.02f, rootZ, 0.06f, len, 0.10f, 0.25f, primaryDark, primaryTip, t)
            }
        } else {
            val stations = arrayOf(
                floatArrayOf(0.00f, -0.150f, 0.195f, 0.000f),
                floatArrayOf(0.16f, -0.130f, 0.165f, 0.010f),
                floatArrayOf(0.34f, -0.090f, 0.115f, 0.018f),
                floatArrayOf(0.48f, -0.020f, 0.030f, 0.020f),
            )
            buildMembrane(mesh, stations, side)
            val count = 9
            for (i in 0 until count) {
                val t = i.toFloat() / (count - 1)
                val x = 0.03f + t * 0.42f
                val rootZ = 0.17f - t * 0.14f
                val len = 0.30f + t * 0.26f
                val ang = 0.16f + t * 0.30f
                addFeather(mesh, side, x, 0.02f, rootZ, 0.055f, len, ang, 0.16f, primaryDark, primaryTip, t)
            }
        }
        return mesh
    }

    private fun buildMembrane(mesh: MeshData, stations: Array<FloatArray>, side: Float) {
        for (s in 0 until stations.size - 1) {
            val a = stations[s]
            val b = stations[s + 1]
            val p0 = floatArrayOf(a[0] * side, a[3], a[1])
            val p1 = floatArrayOf(b[0] * side, b[3], b[1])
            val p2 = floatArrayOf(b[0] * side, b[3], b[2])
            val p3 = floatArrayOf(a[0] * side, a[3], a[2])
            val shade = 0.62f + 0.18f * s
            val col = lerp3(flank, back, 0.45f)
            quad(mesh, p0, p1, p2, p3, col[0] * shade, col[1] * shade, col[2] * shade)
        }
        // leading edge thickness strip
        for (s in 0 until stations.size - 1) {
            val a = stations[s]
            val b = stations[s + 1]
            val p0 = floatArrayOf(a[0] * side, a[3] - 0.012f, a[1])
            val p1 = floatArrayOf(b[0] * side, b[3] - 0.012f, b[1])
            val p2 = floatArrayOf(b[0] * side, b[3], b[1])
            val p3 = floatArrayOf(a[0] * side, a[3], a[1])
            quad(mesh, p0, p1, p2, p3, gold[0] * 0.7f, gold[1] * 0.7f, gold[2] * 0.7f)
        }
    }

    private fun addFeather(
        mesh: MeshData,
        side: Float,
        x: Float,
        y: Float,
        rootZ: Float,
        halfWidth: Float,
        length: Float,
        angle: Float,
        droop: Float,
        colA: FloatArray,
        colB: FloatArray,
        t: Float,
    ) {
        val dx = sin(angle)
        val dz = cos(angle)
        val px = -dz
        val pz = dx
        val col = lerp3(colA, colB, t * 0.35f)
        val segments = 2
        var prevW = halfWidth
        val prev = FloatArray(8)
        val cur = FloatArray(8)
        for (i in 0..segments) {
            val f = i.toFloat() / segments
            val w = halfWidth * (1f - f * 0.72f)
            val cx = x + dx * length * f
            val cz = rootZ + dz * length * f
            val cy = y - droop * f * f + 0.02f * f
            cur[0] = (cx + px * w) * side; cur[1] = cy; cur[2] = cz + pz * w
            cur[3] = (cx - px * w) * side; cur[4] = cy; cur[5] = cz - pz * w
            if (i > 0) {
                val p0 = floatArrayOf(prev[0], prev[1], prev[2])
                val p1 = floatArrayOf(prev[3], prev[4], prev[5])
                val p2 = floatArrayOf(cur[3], cur[4], cur[5])
                val p3 = floatArrayOf(cur[0], cur[1], cur[2])
                val mixT = 0.55f + 0.45f * f
                quad(
                    mesh, p0, p1, p2, p3,
                    col[0] * mixT + colB[0] * (1f - mixT),
                    col[1] * mixT + colB[1] * (1f - mixT),
                    col[2] * mixT + colB[2] * (1f - mixT)
                )
            }
            System.arraycopy(cur, 0, prev, 0, 6)
            prevW = w
        }
        if (prevW < 0f) Unit
    }

    private fun quad(mesh: MeshData, p0: FloatArray, p1: FloatArray, p2: FloatArray, p3: FloatArray, r: Float, g: Float, b: Float) {
        val ux = p1[0] - p0[0]; val uy = p1[1] - p0[1]; val uz = p1[2] - p0[2]
        val vx = p2[0] - p0[0]; val vy = p2[1] - p0[1]; val vz = p2[2] - p0[2]
        var nx = uy * vz - uz * vy
        var ny = uz * vx - ux * vz
        var nz = ux * vy - uy * vx
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len > 1e-6f) {
            nx /= len; ny /= len; nz /= len
        }
        val base = mesh.vertexCount
        val uu = 1f
        mesh.vertex(p0[0], p0[1], p0[2], nx, ny, nz, ux, uy, uz, 0f, 0f, r, g, b)
        mesh.vertex(p1[0], p1[1], p1[2], nx, ny, nz, ux, uy, uz, uu, 0f, r, g, b)
        mesh.vertex(p2[0], p2[1], p2[2], nx, ny, nz, ux, uy, uz, uu, uu, r, g, b)
        mesh.vertex(p3[0], p3[1], p3[2], nx, ny, nz, ux, uy, uz, 0f, uu, r, g, b)
        mesh.quad(base, base + 1, base + 2, base + 3)
    }

    private fun lerp3(a: FloatArray, b: FloatArray, t: Float): FloatArray {
        val k = t.coerceIn(0f, 1f)
        return floatArrayOf(a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k, a[2] + (b[2] - a[2]) * k)
    }

    // ---------------------------------------------------------------- pose

    /**
     * Places the bird using a right/up/forward basis, and animates the two segment flap.
     */
    fun pose(
        px: Float, py: Float, pz: Float,
        rx: Float, ry: Float, rz: Float,
        ux: Float, uy: Float, uz: Float,
        fx: Float, fy: Float, fz: Float,
        flapPhase: Float,
        bank: Float = 0f,
    ) {
        if (rootEntity == 0) return
        val s = scale
        matrix[0] = rx * s; matrix[1] = ry * s; matrix[2] = rz * s; matrix[3] = 0f
        matrix[4] = ux * s; matrix[5] = uy * s; matrix[6] = uz * s; matrix[7] = 0f
        matrix[8] = -fx * s; matrix[9] = -fy * s; matrix[10] = -fz * s; matrix[11] = 0f
        matrix[12] = px; matrix[13] = py; matrix[14] = pz; matrix[15] = 1f
        transforms.setTransform(rootEntity, matrix)

        val innerAngle = 0.62f * sin(flapPhase) + 0.04f
        val outerAngle = 0.78f * sin(flapPhase - 0.55f) + 0.10f

        Geo.mat4RotationZ(innerMatrix, innerAngle, shoulderX * s)
        innerMatrix[0] *= s; innerMatrix[1] *= s; innerMatrix[2] *= s
        innerMatrix[4] *= s; innerMatrix[5] *= s; innerMatrix[6] *= s
        innerMatrix[8] *= s; innerMatrix[9] *= s; innerMatrix[10] *= s
        innerMatrix[12] = shoulderX * s
        transforms.setTransform(innerRight, innerMatrix)

        Geo.mat4RotationZ(innerMatrix, -innerAngle, -shoulderX * s)
        innerMatrix[0] *= s; innerMatrix[1] *= s; innerMatrix[2] *= s
        innerMatrix[4] *= s; innerMatrix[5] *= s; innerMatrix[6] *= s
        innerMatrix[8] *= s; innerMatrix[9] *= s; innerMatrix[10] *= s
        innerMatrix[12] = -shoulderX * s
        transforms.setTransform(innerLeft, innerMatrix)

        Geo.mat4RotationZ(outerMatrix, outerAngle, elbowX * s)
        outerMatrix[0] *= s; outerMatrix[1] *= s; outerMatrix[2] *= s
        outerMatrix[4] *= s; outerMatrix[5] *= s; outerMatrix[6] *= s
        outerMatrix[8] *= s; outerMatrix[9] *= s; outerMatrix[10] *= s
        outerMatrix[12] = elbowX * s
        transforms.setTransform(outerRight, outerMatrix)

        Geo.mat4RotationZ(outerMatrix, -outerAngle, -elbowX * s)
        outerMatrix[0] *= s; outerMatrix[1] *= s; outerMatrix[2] *= s
        outerMatrix[4] *= s; outerMatrix[5] *= s; outerMatrix[6] *= s
        outerMatrix[8] *= s; outerMatrix[9] *= s; outerMatrix[10] *= s
        outerMatrix[12] = -elbowX * s
        transforms.setTransform(outerLeft, outerMatrix)

        if (bank != 0f) Unit
    }

    fun destroy() {
        for (e in intArrayOf(outerLeft, outerRight, innerLeft, innerRight, bodyEntity, rootEntity)) {
            if (e != 0) {
                renderables.destroy(e)
                transforms.destroy(e)
                scene.removeEntity(e)
                EntityManager.get().destroy(e)
            }
        }
        rootEntity = 0
        bodyEntity = 0
        innerLeft = 0
        innerRight = 0
        outerLeft = 0
        outerRight = 0
        bodyMesh?.destroy(engine)
        innerMesh?.destroy(engine)
        innerMeshL?.destroy(engine)
        outerMesh?.destroy(engine)
        outerMeshL?.destroy(engine)
        bodyMesh = null
        innerMesh = null
        innerMeshL = null
        outerMesh = null
        outerMeshL = null
    }
}