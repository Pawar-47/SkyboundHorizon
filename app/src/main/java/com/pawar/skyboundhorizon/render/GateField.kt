package com.pawar.skyboundhorizon.render

import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.TransformManager
import com.pawar.skyboundhorizon.game.Route
import kotlin.math.cos
import kotlin.math.sin

/**
 * Draws the [Route] as glowing sky gates: one upright ring per waypoint, the gate being flown
 * to in gold and the ones after it in a dim blue, so the loop reads from the air as a path to
 * follow rather than a list of numbers.
 *
 * The ring is a torus of quads built once and reused by every gate; each gate owns one entity,
 * one transform and its own material instance. Passing a gate restyles it, so the gold ring
 * visibly steps around the loop.
 */
class GateField(
    private val engine: Engine,
    private val scene: Scene,
    private val transforms: TransformManager,
    private val renderables: RenderableManager,
    private val mats: MaterialLibrary,
    private val route: Route,
) {

    companion object {
        private const val RADIUS = Route.GATE_RADIUS
        private const val TUBE = 0.55f
        private const val SEGMENTS = 20
        private const val TUBE_SIDES = 5
    }

    private val entity = IntArray(Route.COUNT)
    private val transform = IntArray(Route.COUNT)
    private val instances = arrayOfNulls<MaterialInstance>(Route.COUNT)
    private val matrix = FloatArray(16)
    private val shown = BooleanArray(Route.COUNT)
    private var mesh: UploadedMesh? = null
    private var built = false
    private var spin = 0f
    private var lastNext = -1

    /** Builds the torus and one entity per gate. Safe to call repeatedly. */
    private fun ensure(): Boolean {
        if (built) return true
        if (!mats.gatesReady) return false
        val data = buildTorus()
        val uploaded = data.upload(engine)
        mesh = uploaded
        for (i in 0 until Route.COUNT) {
            val e = EntityManager.get().create()
            val t = transforms.create(e)
            transforms.setTransform(t, Geo.mat4Identity())
            val mi = mats.createGate(i == route.next) ?: continue
            Geo.createRenderable(
                engine, renderables, e, uploaded, mi,
                castShadows = false, receiveShadows = false, culling = true, priority = 5
            )
            scene.addEntity(e)
            entity[i] = e
            transform[i] = t
            instances[i] = mi
            shown[i] = true
        }
        built = true
        lastNext = route.next
        return true
    }

    /**
     * A ring lying in the gate's own plane: the torus is built facing +Z, so the transform only
     * has to place and gently turn it. The gates turn slowly so they are unmistakable in the air.
     */
    private fun buildTorus(): MeshData {
        val data = MeshData(SEGMENTS * TUBE_SIDES * 4)
        for (s in 0 until SEGMENTS) {
            val a0 = s.toFloat() / SEGMENTS * 6.2831855f
            val a1 = (s + 1).toFloat() / SEGMENTS * 6.2831855f
            for (t in 0 until TUBE_SIDES) {
                val b0 = t.toFloat() / TUBE_SIDES * 6.2831855f
                val b1 = (t + 1).toFloat() / TUBE_SIDES * 6.2831855f
                val p0 = ringPoint(a0, b0)
                val p1 = ringPoint(a1, b0)
                val p2 = ringPoint(a1, b1)
                val p3 = ringPoint(a0, b1)
                // the ring is unlit, so the colour only has to be even around the tube
                Geo.card(data, p0, p1, p2, p3, 1f, 1f, 1f, 1f, 1f)
            }
        }
        return data
    }

    private fun ringPoint(a: Float, b: Float): FloatArray {
        val ca = cos(a)
        val sa = sin(a)
        val rr = RADIUS + TUBE * cos(b)
        return floatArrayOf(rr * ca, rr * sa, TUBE * sin(b))
    }

    /** Turns the gates and steps the gold ring when the route advances. */
    fun update(dt: Float) {
        if (!ensure()) return
        spin += dt * 0.35f
        if (route.next != lastNext) {
            val previous = lastNext
            lastNext = route.next
            if (previous in 0 until Route.COUNT) {
                instances[previous]?.let { mats.restyleGate(it, false) }
            }
            instances[route.next]?.let { mats.restyleGate(it, true) }
        }
        for (i in 0 until Route.COUNT) {
            if (!shown[i]) continue
            val cx = cos(spin + i * 0.6f)
            val sx = sin(spin + i * 0.6f)
            val active = i == route.next
            val s = if (active) 1.0f else 0.82f
            // upright ring, turning about its own vertical axis so it is never edge-on for long
            matrix[0] = cx * s; matrix[1] = 0f; matrix[2] = -sx * s; matrix[3] = 0f
            matrix[4] = 0f; matrix[5] = s; matrix[6] = 0f; matrix[7] = 0f
            matrix[8] = sx * s; matrix[9] = 0f; matrix[10] = cx * s; matrix[11] = 0f
            matrix[12] = route.x[i]
            matrix[13] = route.y[i]
            matrix[14] = route.z[i]
            matrix[15] = 1f
            transforms.setTransform(transform[i], matrix)
        }
    }

    /**
     * Hides the gates behind the player: only the gate being flown to and the next few are
     * drawn, so a long loop never turns into a landscape full of floating rings.
     */
    fun setVisibility(ahead: Int = 4) {
        if (!built) return
        for (i in 0 until Route.COUNT) {
            val delta = (i - route.next + Route.COUNT) % Route.COUNT
            val visible = delta <= ahead
            if (visible == shown[i]) continue
            shown[i] = visible
            if (visible) scene.addEntity(entity[i]) else scene.removeEntity(entity[i])
        }
    }

    fun destroy() {
        if (!built) return
        for (i in 0 until Route.COUNT) {
            renderables.destroy(entity[i])
            transforms.destroy(entity[i])
            scene.removeEntity(entity[i])
            EntityManager.get().destroy(entity[i])
            entity[i] = 0
            transform[i] = 0
            instances[i] = null
        }
        mesh?.destroy(engine)
        mesh = null
        built = false
        lastNext = -1
    }
}