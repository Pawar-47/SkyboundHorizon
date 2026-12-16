package com.pawar.skyboundhorizon.render

import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.TransformManager
import com.pawar.skyboundhorizon.game.Motes
import kotlin.math.min

/**
 * Draws the flight [Motes]: one tiny quad mesh shared by the whole pool, one entity per
 * mote with its own transform (billboarded to the camera) and its own additive material
 * instance so each mote fades alone. A dead mote is taken out of the scene, so a calm sky
 * costs nothing at all.
 */
class MoteField(
    private val engine: Engine,
    private val scene: Scene,
    private val transforms: TransformManager,
    private val renderables: RenderableManager,
    private val mats: MaterialLibrary,
) {

    val motes = Motes()

    private val entity = IntArray(Motes.DEFAULT_CAPACITY)
    private val transform = IntArray(Motes.DEFAULT_CAPACITY)
    private val instance = arrayOfNulls<MaterialInstance>(Motes.DEFAULT_CAPACITY)
    private val shown = BooleanArray(Motes.DEFAULT_CAPACITY)
    private val lastAlpha = FloatArray(Motes.DEFAULT_CAPACITY) { -1f }
    private val matrix = FloatArray(16)
    private var mesh: UploadedMesh? = null
    private var ready = false
    private var warned = false

    /** Sheds a gold trail mote off the tail, carried back along the flight path. */
    fun emitTrail(x: Float, y: Float, z: Float, vx: Float, vy: Float, vz: Float) {
        motes.spawn(
            Motes.TRAIL, x, y, z, vx, vy, vz,
            TRAIL_LIFE, TRAIL_SIZE,
            1.55f, 1.18f, 0.62f
        )
    }

    /** Sheds a pale dust mote off a wing tip. */
    fun emitDust(x: Float, y: Float, z: Float, vx: Float, vy: Float, vz: Float) {
        motes.spawn(
            Motes.DUST, x, y, z, vx, vy, vz,
            DUST_LIFE, DUST_SIZE,
            1.10f, 1.30f, 1.55f
        )
    }

    /**
     * Advances the motes and billboards the live ones with the camera basis: [rx..rz] is the
     * camera right, [ux..uz] its up and [fx..fz] its forward axis.
     */
    fun update(
        dt: Float,
        rx: Float, ry: Float, rz: Float,
        ux: Float, uy: Float, uz: Float,
        fx: Float, fy: Float, fz: Float,
    ) {
        motes.update(dt)
        if (!ensure()) return
        for (i in 0 until motes.capacity) {
            if (!motes.isAlive(i)) {
                if (shown[i]) {
                    scene.removeEntity(entity[i])
                    shown[i] = false
                    lastAlpha[i] = -1f
                }
                continue
            }
            if (!shown[i]) {
                scene.addEntity(entity[i])
                shown[i] = true
                lastAlpha[i] = -1f
                instance[i]?.setParameter("color", motes.r[i], motes.g[i], motes.b[i])
            }
            val fade = motes.fade(i)
            // the mote swells quickly off the wing and then thins away to nothing
            val grow = 0.55f + 0.85f * min(fade / 0.35f, 1f)
            val s = motes.size[i] * grow
            matrix[0] = rx * s; matrix[1] = ry * s; matrix[2] = rz * s; matrix[3] = 0f
            matrix[4] = ux * s; matrix[5] = uy * s; matrix[6] = uz * s; matrix[7] = 0f
            matrix[8] = fx * s; matrix[9] = fy * s; matrix[10] = fz * s; matrix[11] = 0f
            matrix[12] = motes.x[i]
            matrix[13] = motes.y[i]
            matrix[14] = motes.z[i]
            matrix[15] = 1f
            transforms.setTransform(transform[i], matrix)

            val rem = 1f - fade
            val alpha = rem * rem
            if (kotlin.math.abs(alpha - lastAlpha[i]) > 0.02f) {
                lastAlpha[i] = alpha
                instance[i]?.setParameter("alpha", alpha)
            }
        }
    }

    /** Allocates the shared quad and the per-mote resources once, on the first live mote. */
    private fun ensure(): Boolean {
        if (ready) return true
        val material = mats.createMote()
        if (material == null) {
            if (!warned) {
                warned = true
                com.pawar.skyboundhorizon.Diag.log("motes: no mote.filamat in the APK")
            }
            return false
        }
        // one quad, centred on the origin, in the plane the transform billboards
        val data = MeshData(8)
        val base = data.vertexCount
        data.vertex(-0.5f, -0.5f, 0f, 0f, 0f, 1f, 1f, 0f, 0f, 0f, 1f, 1f, 1f, 1f)
        data.vertex(0.5f, -0.5f, 0f, 0f, 0f, 1f, 1f, 0f, 0f, 1f, 1f, 1f, 1f, 1f)
        data.vertex(0.5f, 0.5f, 0f, 0f, 0f, 1f, 1f, 0f, 0f, 1f, 0f, 1f, 1f, 1f)
        data.vertex(-0.5f, 0.5f, 0f, 0f, 0f, 1f, 1f, 0f, 0f, 0f, 0f, 1f, 1f, 1f)
        data.quad(base, base + 1, base + 2, base + 3)
        val uploaded = data.upload(engine)
        mesh = uploaded

        for (i in 0 until Motos.capacity) {
            val e = EntityManager.get().create()
            val t = transforms.create(e)
            transforms.setTransform(t, Geo.mat4Identity())
            // the first mote owns the material created above, the rest get their own
            val mi = if (i == 0) material else mats.createMote() ?: material
            Geo.createRenderable(
                engine, renderables, e, uploaded, mi,
                castShadows = false, receiveShadows = false, culling = false, priority = 7
            )
            scene.removeEntity(e)
            entity[i] = e
            transform[i] = t
            instance[i] = mi
            shown[i] = false
        }
        ready = true
        return true
    }

    fun destroy() {
        if (ready) {
            for (i in 0 until Motos.capacity) {
                renderables.destroy(entity[i])
                transforms.destroy(entity[i])
                scene.removeEntity(entity[i])
                EntityManager.get().destroy(entity[i])
                entity[i] = 0
                transform[i] = 0
            }
            mesh?.destroy(engine)
        }
        mesh = null
        ready = false
        motes.clear()
        for (i in instance.indices) {
            instance[i] = null
            shown[i] = false
            lastAlpha[i] = -1f
        }
    }

    companion object {
        const val TRAIL_LIFE = 0.95f
        const val DUST_LIFE = 0.70f
        const val TRAIL_SIZE = 0.34f
        const val DUST_SIZE = 0.30f
    }
}
