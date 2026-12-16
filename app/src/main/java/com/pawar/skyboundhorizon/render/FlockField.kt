package com.pawar.skyboundhorizon.render

import com.google.android.filament.Engine
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.TransformManager
import com.pawar.skyboundhorizon.game.Flock

/**
 * Draws the Sky Kingdom's ambient flock: one real bird GLB per member of the [Flock],
 * circling above the cloud deck and posed along the tangent of its ring.
 */
class FlockField(
    private val engine: Engine,
    private val scene: Scene,
    private val transforms: TransformManager,
    private val renderables: RenderableManager,
    private val material: MaterialInstance,
    private val models: List<ObjModel>,
) {

    private val flock = Flock(models.size.coerceAtMost(Flock.DEFAULT_COUNT))

    private val actors = ArrayList<GltfBird>(flock.count)
    private var built = false

    /** Loads one bird actor per model; a model that failed to read simply leaves a gap. */
    private fun ensure() {
        if (built) return
        built = true
        for (i in 0 until flock.count) {
            val model = models[i % models.size]
            // the wider the ring, the larger the bird reads at that distance
            val span = 0.55f + flock.radius[i] * 0.004f
            val actor = GltfBird(engine, scene, transforms, renderables, material, model, span)
            actor.visible = false
            actors.add(actor)
        }
    }

    /** Circles the flock around the player and poses every member while it is awake. */
    fun update(dt: Float, px: Float, py: Float, pz: Float) {
        flock.update(dt, px, py, pz)
        if (!flock.awake) {
            if (built) for (actor in actors) actor.visible = false
            return
        }
        ensure()
        for (i in actors.indices) {
            val actor = actors[i]
            actor.visible = true
            // forward is the tangent of the ring; right = forward x worldUp = (-fz, 0, fx)
            val fx = flock.forwardX(i)
            val fz = flock.forwardZ(i)
            actor.pose(
                flock.x[i], flock.y[i], flock.z[i],
                -fz, 0f, fx,
                0f, 1f, 0f,
                fx, 0f, fz,
                flock.flap[i]
            )
        }
    }

    fun destroy() {
        for (actor in actors) actor.destroy()
        actors.clear()
        built = false
    }
}
