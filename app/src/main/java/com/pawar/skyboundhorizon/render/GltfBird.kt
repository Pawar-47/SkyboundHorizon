package com.pawar.skyboundhorizon.render

import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.TransformManager
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * A bird drawn from a real glTF/GLB model (the Poly by Google birds) instead of the sculpted
 * one: one merged mesh with the plumage material, so a real bird silhouette is a single draw.
 *
 * The GLB is a static mesh, so the wing beat reads as a slight roll of the whole body about
 * its forward axis with a shallow bob, rather than the sculpted bird's jointed wings.
 */
class GltfBird(
    private val engine: Engine,
    private val scene: Scene,
    private val transforms: TransformManager,
    private val renderables: RenderableManager,
    material: MaterialInstance,
    model: ObjModel,
    span: Float,
) : BirdActor {

    private val entity: Int
    private val transform: Int
    private val mesh: UploadedMesh
    private val matrix = FloatArray(16)
    private val scale: Float

    override var visible = true
        set(value) {
            if (field == value) return
            field = value
            if (value) scene.addEntity(entity) else scene.removeEntity(entity)
        }

    init {
        val data = MeshData(4096)
        // normalised so the real bird's span matches the drake it stands in for
        scale = span / max(model.radius, 1e-3f)
        ObjLoader.append(data, model, 0f, -model.minY * scale, 0f, scale, 0f, 1f, 1f, 1f)
        entity = EntityManager.get().create()
        transform = transforms.create(entity)
        transforms.setTransform(transform, Geo.mat4Identity())
        mesh = data.upload(engine)
        Geo.createRenderable(engine, renderables, entity, mesh, material, castShadows = true, receiveShadows = true)
        scene.addEntity(entity)
    }

    override fun pose(
        px: Float, py: Float, pz: Float,
        rx: Float, ry: Float, rz: Float,
        ux: Float, uy: Float, uz: Float,
        fx: Float, fy: Float, fz: Float,
        flapPhase: Float,
        bank: Float,
    ) {
        val s = scale
        // the beat rolls the body a few degrees about the forward axis and bobs it
        val beat = sin(flapPhase) * 0.11f
        val c = cos(beat)
        val n = sin(beat)
        val rrx = rx * c + ux * n
        val rry = ry * c + uy * n
        val rrz = rz * c + uz * n
        val uux = ux * c - rx * n
        val uuy = uy * c - ry * n
        val uuz = uz * c - rz * n
        val bob = sin(flapPhase + 1.2f) * 0.16f
        matrix[0] = rrx * s; matrix[1] = rry * s; matrix[2] = rrz * s; matrix[3] = 0f
        matrix[4] = uux * s; matrix[5] = uuy * s; matrix[6] = uuz * s; matrix[7] = 0f
        matrix[8] = -fx * s; matrix[9] = -fy * s; matrix[10] = -fz * s; matrix[11] = 0f
        matrix[12] = px + ux * bob
        matrix[13] = py + uy * bob
        matrix[14] = pz + uz * bob
        matrix[15] = 1f
        transforms.setTransform(transform, matrix)
        if (bank != 0f) Unit
    }

    override fun destroy() {
        renderables.destroy(entity)
        transforms.destroy(entity)
        scene.removeEntity(entity)
        EntityManager.get().destroy(entity)
        mesh.destroy(engine)
    }
}
