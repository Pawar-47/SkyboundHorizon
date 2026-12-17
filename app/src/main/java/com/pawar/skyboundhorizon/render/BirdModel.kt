package com.pawar.skyboundhorizon.render

import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.TransformManager
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The player's bird, sculpted at high density: a Catmull-Rom lofted body with smooth per-vertex
 * normals, a fuller belly, a sculpted skull with a raised brow and eyes, a hooked two-part beak,
 * a fanned seven feather tail and two jointed wings carrying layered primaries, secondaries and
 * an alula. Wings are separate nodes (shoulder -> elbow) so the flap is a real two segment motion.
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
) : BirdActor {

    /**
     * Filament's TransformManager addresses components by *instance*, not by entity, so both are
     * kept: the entity for the scene and the renderable, the instance for every transform call.
     */
    private class Part(val entity: Int, val transform: Int, val mesh: UploadedMesh)

    private var rootEntity = 0
    private var rootTransform = 0
    private var body: Part? = null
    private var innerLeft: Part? = null
    private var innerRight: Part? = null
    private var outerLeft: Part? = null
    private var outerRight: Part? = null

    private val matrix = FloatArray(16)
    private val innerMatrix = FloatArray(16)
    private val outerMatrix = FloatArray(16)

    private val shoulderX = 0.135f
    private val elbowX = 0.455f

    // A bright golden eagle against the green valley: the camera always sees the bird's back,
    // so the back and tail are the colours that must read, not a dark silhouette.
    private val belly = floatArrayOf(0.94f, 0.84f, 0.62f)
    private val back = floatArrayOf(0.56f, 0.37f, 0.20f)
    private val flank = floatArrayOf(0.76f, 0.56f, 0.30f)
    private val gold = floatArrayOf(0.88f, 0.68f, 0.32f)
    private val crest = floatArrayOf(0.76f, 0.24f, 0.15f)
    private val primaryDark = floatArrayOf(0.30f, 0.24f, 0.19f)
    private val primaryTip = floatArrayOf(0.84f, 0.76f, 0.64f)

    override var visible = true
        set(value) {
            if (field == value && rootEntity != 0) return
            field = value
            if (rootEntity != 0) {
                if (value) scene.addEntity(rootEntity) else scene.removeEntity(rootEntity)
            }
        }

    fun create() {
        rootEntity = EntityManager.get().create()
        rootTransform = transforms.create(rootEntity)
        transforms.setTransform(rootTransform, Geo.mat4Identity())
        scene.addEntity(rootEntity)

        body = buildPart(buildBody(), rootTransform, Geo.mat4Identity())
        val innerR = buildPart(buildWing(1f, true), rootTransform, Geo.mat4Translation(FloatArray(16), shoulderX, 0f, 0f))
        val innerL = buildPart(buildWing(-1f, true), rootTransform, Geo.mat4Translation(FloatArray(16), -shoulderX, 0f, 0f))
        innerRight = innerR
        innerLeft = innerL
        outerRight = buildPart(buildWing(1f, false), innerR.transform, Geo.mat4Translation(FloatArray(16), elbowX, 0f, 0f))
        outerLeft = buildPart(buildWing(-1f, false), innerL.transform, Geo.mat4Translation(FloatArray(16), -elbowX, 0f, 0f))
    }

    private fun buildPart(mesh: MeshData, parentTransform: Int, local: FloatArray): Part {
        val entity = EntityManager.get().create()
        val instance = transforms.create(entity)
        transforms.setParent(instance, parentTransform)
        transforms.setTransform(instance, local)
        val uploaded = mesh.upload(engine)
        Geo.createRenderable(engine, renderables, entity, uploaded, material, castShadows = true, receiveShadows = true)
        return Part(entity, instance, uploaded)
    }

    // ---------------------------------------------------------------- body

    /**
     * Body control stations: z (nose to tail), radius, vertical centre, cross-section squash.
     * A Catmull-Rom pass resamples these into [bodyStations] rings, so the silhouette is smooth
     * instead of faceted at the control points.
     */
    private val bodyControls = arrayOf(
        floatArrayOf(-0.470f, 0.048f, 0.150f, 0.85f),  // base of the beak
        floatArrayOf(-0.430f, 0.076f, 0.152f, 0.88f),
        floatArrayOf(-0.380f, 0.106f, 0.152f, 0.92f),  // skull
        floatArrayOf(-0.320f, 0.136f, 0.140f, 0.96f),
        floatArrayOf(-0.250f, 0.166f, 0.120f, 1.00f),  // nape
        floatArrayOf(-0.160f, 0.199f, 0.085f, 1.04f),  // shoulders
        floatArrayOf(-0.060f, 0.220f, 0.045f, 1.06f),
        floatArrayOf(0.040f, 0.223f, 0.020f, 1.05f),   // breast, widest
        floatArrayOf(0.140f, 0.209f, 0.010f, 1.02f),
        floatArrayOf(0.240f, 0.181f, 0.012f, 0.98f),   // belly
        floatArrayOf(0.340f, 0.143f, 0.026f, 0.94f),
        floatArrayOf(0.430f, 0.105f, 0.048f, 0.90f),   // hips
        floatArrayOf(0.500f, 0.073f, 0.070f, 0.86f),
        floatArrayOf(0.545f, 0.047f, 0.086f, 0.82f),   // tail root
    )

    private val bodySegments = 28
    private val bodyStations = 40

    private fun buildBody(): MeshData {
        val mesh = MeshData(4096)

        // Catmull-Rom resample of the control stations into a dense loft
        val ring = Array(bodyStations) { FloatArray(4) }
        for (i in 0 until bodyStations) {
            val t = i.toFloat() / (bodyStations - 1) * (bodyControls.size - 1)
            val i1 = t.toInt().coerceIn(0, bodyControls.size - 1)
            val i0 = (i1 - 1).coerceAtLeast(0)
            val i2 = (i1 + 1).coerceAtMost(bodyControls.size - 1)
            val i3 = (i1 + 2).coerceAtMost(bodyControls.size - 1)
            val f = t - i1
            for (k in 0 until 4) {
                ring[i][k] = catmull(
                    bodyControls[i0][k], bodyControls[i1][k],
                    bodyControls[i2][k], bodyControls[i3][k], f
                )
            }
        }

        // positions first, so the smooth normals can use real neighbours
        val pos = Array(bodyStations) { FloatArray(bodySegments * 3) }
        for (s in 0 until bodyStations) {
            val z = ring[s][0]
            val r = ring[s][1]
            val cy = ring[s][2]
            val squash = ring[s][3]
            for (k in 0 until bodySegments) {
                val a = k.toFloat() / bodySegments * 6.2831855f
                val cs = cos(a)
                val sn = sin(a)
                // the belly is deliberately fuller than the back, like a real bird
                val under = if (sn < 0f) 1.0f + 0.14f * (-sn) else 1.0f
                pos[s][k * 3] = cs * r * 0.88f * squash
                pos[s][k * 3 + 1] = cy + sn * r * under
                pos[s][k * 3 + 2] = z
            }
        }

        val base = mesh.vertexCount
        for (s in 0 until bodyStations) {
            val z = ring[s][0]
            for (k in 0 until bodySegments) {
                val a = k.toFloat() / bodySegments * 6.2831855f
                val cs = cos(a)
                val sn = sin(a)
                val px = pos[s][k * 3]
                val py = pos[s][k * 3 + 1]
                val pz = pos[s][k * 3 + 2]

                // smooth normal from the neighbouring rings around this vertex
                val sPrev = (s - 1).coerceAtLeast(0)
                val sNext = (s + 1).coerceAtMost(bodyStations - 1)
                val kPrev = (k - 1 + bodySegments) % bodySegments
                val kNext = (k + 1) % bodySegments
                val ax = pos[sNext][k * 3] - pos[sPrev][k * 3]
                val ay = pos[sNext][k * 3 + 1] - pos[sPrev][k * 3 + 1]
                val az = pos[sNext][k * 3 + 2] - pos[sPrev][k * 3 + 2]
                val bx = pos[s][kNext * 3] - pos[s][kPrev * 3]
                val by = pos[s][kNext * 3 + 1] - pos[s][kPrev * 3 + 1]
                val bz = pos[s][kNext * 3 + 2] - pos[s][kPrev * 3 + 2]
                var nx = ay * bz - az * by
                var ny = az * bx - ax * bz
                var nz = ax * by - ay * bx
                var nlen = sqrt(nx * nx + ny * ny + nz * nz)
                if (nlen < 1e-6f) { nx = cs; ny = sn; nz = 0f; nlen = 1f }
                nx /= nlen; ny /= nlen; nz /= nlen
                // the winding of the loft faces inward, so flip
                if (nx * cs + ny * sn < 0f) { nx = -nx; ny = -ny; nz = -nz }

                val up = (sn * 0.5f + 0.5f).coerceIn(0f, 1f)
                val col = if (z < -0.30f) {
                    // the head keeps the warm gold of a crowned eagle
                    lerp3(gold, crest, ((-z - 0.30f) / 0.20f).coerceIn(0f, 1f) * 0.55f)
                } else {
                    lerp3(belly, back, up)
                }
                val side = 0.28f * (1f - up)
                val r0 = col[0] * (1f - side) + flank[0] * side
                val g0 = col[1] * (1f - side) + flank[1] * side
                val b0 = col[2] * (1f - side) + flank[2] * side

                // fine plumage banding so the body reads as feathers, not plastic
                val band = 0.94f + 0.10f * sin(a * 7f + z * 46f)
                mesh.vertex(
                    px, py, pz, nx, ny, nz,
                    0f, sn, cs,
                    k.toFloat() / bodySegments * 4f, s.toFloat() / bodyStations * 6f,
                    r0 * band, g0 * band, b0 * band, 1f
                )
            }
        }
        for (s in 0 until bodyStations - 1) {
            for (k in 0 until bodySegments) {
                val k1 = (k + 1) % bodySegments
                val a = base + s * bodySegments + k
                val b = base + s * bodySegments + k1
                val c = base + (s + 1) * bodySegments + k1
                val d = base + (s + 1) * bodySegments + k
                mesh.tri(a, d, c)
                mesh.tri(a, c, b)
            }
        }

        addBeak(mesh)
        addBrow(mesh)
        addTail(mesh)
        addFeet(mesh)
        return mesh
    }

    /** Cubic Catmull-Rom between p1 and p2. */
    private fun catmull(p0: Float, p1: Float, p2: Float, p3: Float, t: Float): Float {
        val t2 = t * t
        val t3 = t2 * t
        return 0.5f * (
            (2f * p1) +
                (-p0 + p2) * t +
                (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 +
                (-p0 + 3f * p1 - 3f * p2 + p3) * t3
            )
    }

    private fun addBeak(mesh: MeshData) {
        // a ridged upper mandible tapering to a hooked tip
        val ring = 12
        val base = mesh.vertexCount
        val stationsZ = floatArrayOf(-0.470f, -0.545f, -0.620f, -0.690f, -0.735f)
        val stationsY = floatArrayOf(0.150f, 0.152f, 0.148f, 0.138f, 0.112f)
        val stationsR = floatArrayOf(0.048f, 0.044f, 0.036f, 0.026f, 0.008f)
        for (s in stationsZ.indices) {
            for (k in 0 until ring) {
                val a = k.toFloat() / ring * 6.2831855f
                val cs = cos(a)
                val sn = sin(a)
                mesh.vertex(
                    cs * stationsR[s], stationsY[s] + sn * stationsR[s] * 1.15f, stationsZ[s],
                    cs, sn, -0.30f,
                    0f, sn, cs,
                    (k + 0.5f) / ring, s.toFloat() / stationsZ.size,
                    0.90f, 0.70f, 0.24f, 1f
                )
            }
        }
        for (s in 0 until stationsZ.size - 1) {
            for (k in 0 until ring) {
                val k1 = (k + 1) % ring
                val a = base + s * ring + k
                val b = base + s * ring + k1
                val c = base + (s + 1) * ring + k1
                val d = base + (s + 1) * ring + k
                mesh.tri(a, c, d)
                mesh.tri(a, b, c)
            }
        }
        // hooked tip
        val tip = mesh.vertexCount
        mesh.vertex(0f, 0.078f, -0.760f, 0f, -0.4f, -1f, 1f, 0f, 0f, 0.5f, 1f, 0.82f, 0.62f, 0.20f, 1f)
        val last = base + (stationsZ.size - 1) * ring
        for (k in 0 until ring) {
            val k1 = (k + 1) % ring
            mesh.tri(last + k, last + k1, tip)
        }
    }

    /** A raised brow ridge and an eye: reads as a raptor's scowl at any distance. */
    private fun addBrow(mesh: MeshData) {
        for (side in intArrayOf(-1, 1)) {
            val s = side.toFloat()
            val base = mesh.vertexCount
            mesh.vertex(0.055f * s, 0.196f, -0.352f, 0.35f * s, 0.9f, -0.25f, 1f, 0f, 0f, 0f, 0f, crest[0], crest[1], crest[2])
            mesh.vertex(0.120f * s, 0.176f, -0.300f, 0.55f * s, 0.8f, -0.20f, 1f, 0f, 0f, 1f, 0f, crest[0] * 0.9f, crest[1] * 0.9f, crest[2] * 0.9f)
            mesh.vertex(0.118f * s, 0.150f, -0.290f, 0.6f * s, 0.6f, -0.3f, 1f, 0f, 0f, 1f, 1f, crest[0] * 0.7f, crest[1] * 0.7f, crest[2] * 0.7f)
            mesh.vertex(0.050f * s, 0.168f, -0.340f, 0.4f * s, 0.7f, -0.3f, 1f, 0f, 0f, 0f, 1f, crest[0] * 0.7f, crest[1] * 0.7f, crest[2] * 0.7f)
            mesh.quad(base, base + 1, base + 2, base + 3)

            val e = mesh.vertexCount
            val ex = 0.098f * s
            mesh.vertex(ex - 0.020f, 0.152f, -0.322f, 0.5f * s, 0.4f, -0.7f, 1f, 0f, 0f, 0f, 0f, 0.95f, 0.80f, 0.22f)
            mesh.vertex(ex + 0.022f, 0.156f, -0.316f, 0.6f * s, 0.4f, -0.7f, 1f, 0f, 0f, 1f, 0f, 0.92f, 0.74f, 0.18f)
            mesh.vertex(ex + 0.020f, 0.132f, -0.312f, 0.6f * s, 0.2f, -0.7f, 1f, 0f, 0f, 1f, 1f, 0.10f, 0.06f, 0.04f)
            mesh.vertex(ex - 0.018f, 0.130f, -0.318f, 0.5f * s, 0.2f, -0.7f, 1f, 0f, 0f, 0f, 1f, 0.10f, 0.06f, 0.04f)
            mesh.quad(e, e + 1, e + 2, e + 3)
        }
    }

    private fun addTail(mesh: MeshData) {
        val feathers = 7
        for (f in 0 until feathers) {
            val t = if (feathers == 1) 0f else f.toFloat() / (feathers - 1) * 2f - 1f
            val spread = t * 0.30f
            // outer feathers are shorter, so the fan has a rounded trailing edge
            val length = 0.68f - abs(t) * 0.17f
            val col = lerp3(primaryDark, gold, 0.40f)
            feather(mesh, spread, 0.515f, length, 0.062f, t * 0.22f, 0.012f, col, primaryTip, 0.55f)
        }
    }

    /** Small tucked feet, so the bird is not a floating lozenge from below. */
    private fun addFeet(mesh: MeshData) {
        for (side in intArrayOf(-1, 1)) {
            val s = side.toFloat()
            val base = mesh.vertexCount
            val cx = 0.062f * s
            val top = floatArrayOf(cx, 0.030f, 0.180f)
            val bottom = floatArrayOf(cx, -0.052f, 0.235f)
            val w = 0.030f
            mesh.vertex(top[0] - w, top[1], top[2], 0f, 0.3f, -1f, 1f, 0f, 0f, 0f, 0f, 0.42f, 0.28f, 0.12f)
            mesh.vertex(top[0] + w, top[1], top[2], 0f, 0.3f, -1f, 1f, 0f, 0f, 1f, 0f, 0.42f, 0.28f, 0.12f)
            mesh.vertex(bottom[0] + w * 0.7f, bottom[1], bottom[2], 0f, -0.4f, -1f, 1f, 0f, 0f, 1f, 1f, 0.30f, 0.20f, 0.09f)
            mesh.vertex(bottom[0] - w * 0.7f, bottom[1], bottom[2], 0f, -0.4f, -1f, 1f, 0f, 0f, 0f, 1f, 0.30f, 0.20f, 0.09f)
            mesh.quad(base, base + 1, base + 2, base + 3)
        }
    }

    // ---------------------------------------------------------------- wings

    private fun buildWing(side: Float, inner: Boolean): MeshData {
        val mesh = MeshData(4096)
        if (inner) {
            // shoulder to elbow: a deep, cambered inner wing
            val stations = arrayOf(
                floatArrayOf(0.000f, -0.215f, 0.315f, 0.008f),
                floatArrayOf(0.070f, -0.252f, 0.348f, 0.022f),
                floatArrayOf(0.150f, -0.258f, 0.340f, 0.032f),
                floatArrayOf(0.240f, -0.243f, 0.312f, 0.040f),
                floatArrayOf(0.330f, -0.212f, 0.268f, 0.046f),
                floatArrayOf(0.400f, -0.180f, 0.222f, 0.050f),
                floatArrayOf(0.455f, -0.150f, 0.180f, 0.052f),
            )
            buildMembrane(mesh, stations, side)
            // secondaries: a dense row along the trailing edge, each a curved blade
            val count = 10
            for (i in 0 until count) {
                val t = i.toFloat() / (count - 1)
                val x = 0.045f + t * 0.375f
                val rootZ = 0.255f + t * 0.030f
                val len = 0.335f - t * 0.075f
                addFeather(mesh, side, x, 0.020f, rootZ, 0.062f, len, 0.10f, 0.115f, primaryDark, primaryTip, t, 3)
            }
        } else {
            // elbow to tip: a swept, tapering hand with long primaries
            val stations = arrayOf(
                floatArrayOf(0.000f, -0.155f, 0.205f, 0.000f),
                floatArrayOf(0.080f, -0.148f, 0.190f, 0.006f),
                floatArrayOf(0.170f, -0.132f, 0.165f, 0.010f),
                floatArrayOf(0.270f, -0.110f, 0.130f, 0.014f),
                floatArrayOf(0.370f, -0.080f, 0.088f, 0.018f),
                floatArrayOf(0.450f, -0.045f, 0.045f, 0.020f),
                floatArrayOf(0.490f, -0.018f, 0.018f, 0.020f),
            )
            buildMembrane(mesh, stations, side)
            val count = 12
            for (i in 0 until count) {
                val t = i.toFloat() / (count - 1)
                val x = 0.025f + t * 0.455f
                val rootZ = 0.180f - t * 0.150f
                val len = 0.300f + t * 0.300f
                val ang = 0.14f + t * 0.34f
                addFeather(mesh, side, x, 0.018f, rootZ, 0.058f, len, ang, 0.155f, primaryDark, primaryTip, t, 4)
            }
            // alula, the small tuft on the leading edge
            addFeather(mesh, side, 0.10f, 0.024f, -0.115f, 0.038f, 0.150f, 0.28f, 0.070f, flank, gold, 0.5f, 2)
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
            val shade = 0.60f + 0.20f * s / stations.size
            val col = lerp3(flank, back, 0.45f)
            quad(mesh, p0, p1, p2, p3, col[0] * shade, col[1] * shade, col[2] * shade)
        }
        // leading edge thickness strip
        for (s in 0 until stations.size - 1) {
            val a = stations[s]
            val b = stations[s + 1]
            val p0 = floatArrayOf(a[0] * side, a[3] - 0.013f, a[1])
            val p1 = floatArrayOf(b[0] * side, b[3] - 0.013f, b[1])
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
        segments: Int,
    ) {
        val dx = sin(angle)
        val dz = cos(angle)
        val px = -dz
        val pz = dx
        val col = lerp3(colA, colB, t * 0.35f)
        val prev = FloatArray(6)
        val cur = FloatArray(6)
        for (i in 0..segments) {
            val f = i.toFloat() / segments
            // a real feather narrows toward the tip but keeps a soft, rounded end
            val w = halfWidth * (1f - f * f * 0.80f)
            val cx = x + dx * length * f
            val cz = rootZ + dz * length * f
            val cy = y - droop * f * f + 0.02f * f
            cur[0] = (cx + px * w) * side
            cur[1] = cy
            cur[2] = cz + pz * w
            cur[3] = (cx - px * w) * side
            cur[4] = cy
            cur[5] = cz - pz * w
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
        }
    }

    /** A single tapered tail feather whose width swells then rounds off at the tip. */
    private fun feather(
        mesh: MeshData,
        spread: Float,
        rootZ: Float,
        length: Float,
        halfWidth: Float,
        skew: Float,
        lift: Float,
        colA: FloatArray,
        colB: FloatArray,
        mid: Float,
    ) {
        val segments = 3
        var prevL = 0f
        var prevR = 0f
        var prevZ = rootZ
        var prevY = 0.015f
        for (i in 0..segments) {
            val f = i.toFloat() / segments
            // width swells at the middle and rounds off at the tip, like a real rectrix
            val width = halfWidth * if (f < mid) {
                1f - (1f - f / mid) * 0.55f
            } else {
                1f - (f - mid) / (1f - mid) * 0.96f
            }
            val cx = spread * (0.4f + f * 1.25f) + skew * f * f
            val cz = rootZ + length * f
            val cy = 0.015f - lift * f * f
            val l = cx - width
            val r = cx + width
            if (i > 0) {
                val col = lerp3(colA, colB, f * 0.7f)
                val p0 = floatArrayOf(prevL, prevY, prevZ)
                val p1 = floatArrayOf(prevR, prevY, prevZ)
                val p2 = floatArrayOf(r, cy, cz)
                val p3 = floatArrayOf(l, cy, cz)
                quad(mesh, p0, p1, p2, p3, col[0], col[1], col[2])
            }
            prevL = l; prevR = r; prevZ = cz; prevY = cy
        }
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
    override fun pose(
        px: Float, py: Float, pz: Float,
        rx: Float, ry: Float, rz: Float,
        ux: Float, uy: Float, uz: Float,
        fx: Float, fy: Float, fz: Float,
        flapPhase: Float,
        bank: Float,
    ) {
        if (rootEntity == 0) return
        val s = scale
        matrix[0] = rx * s; matrix[1] = ry * s; matrix[2] = rz * s; matrix[3] = 0f
        matrix[4] = ux * s; matrix[5] = uy * s; matrix[6] = uz * s; matrix[7] = 0f
        matrix[8] = -fx * s; matrix[9] = -fy * s; matrix[10] = -fz * s; matrix[11] = 0f
        matrix[12] = px; matrix[13] = py; matrix[14] = pz; matrix[15] = 1f
        transforms.setTransform(rootTransform, matrix)

        val innerAngle = 0.62f * sin(flapPhase) + 0.04f
        val outerAngle = 0.78f * sin(flapPhase - 0.55f) + 0.10f

        Geo.mat4RotationZ(innerMatrix, innerAngle, shoulderX * s)
        scaleBasis(innerMatrix, s)
        innerMatrix[12] = shoulderX * s
        innerRight?.let { transforms.setTransform(it.transform, innerMatrix) }

        Geo.mat4RotationZ(innerMatrix, -innerAngle, -shoulderX * s)
        scaleBasis(innerMatrix, s)
        innerMatrix[12] = -shoulderX * s
        innerLeft?.let { transforms.setTransform(it.transform, innerMatrix) }

        Geo.mat4RotationZ(outerMatrix, outerAngle, elbowX * s)
        scaleBasis(outerMatrix, s)
        outerMatrix[12] = elbowX * s
        outerRight?.let { transforms.setTransform(it.transform, outerMatrix) }

        Geo.mat4RotationZ(outerMatrix, -outerAngle, -elbowX * s)
        scaleBasis(outerMatrix, s)
        outerMatrix[12] = -elbowX * s
        outerLeft?.let { transforms.setTransform(it.transform, outerMatrix) }

        if (bank != 0f) Unit
    }

    private fun scaleBasis(m: FloatArray, s: Float) {
        m[0] *= s; m[1] *= s; m[2] *= s
        m[4] *= s; m[5] *= s; m[6] *= s
        m[8] *= s; m[9] *= s; m[10] *= s
    }

    override fun destroy() {
        for (p in arrayOf(outerLeft, outerRight, innerLeft, innerRight, body)) {
            if (p == null) continue
            renderables.destroy(p.entity)
            transforms.destroy(p.entity)
            scene.removeEntity(p.entity)
            EntityManager.get().destroy(p.entity)
            p.mesh.destroy(engine)
        }
        if (rootEntity != 0) {
            transforms.destroy(rootEntity)
            scene.removeEntity(rootEntity)
            EntityManager.get().destroy(rootEntity)
        }
        rootEntity = 0
        rootTransform = 0
        body = null
        innerLeft = null
        innerRight = null
        outerLeft = null
        outerRight = null
    }
}