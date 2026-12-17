package com.pawar.skyboundhorizon.render

import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.TransformManager
import com.pawar.skyboundhorizon.world.BiomeField
import com.pawar.skyboundhorizon.world.Noise
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Sky shards scattered deterministically through the world. Cells that come into range are
 * materialised as glowing octahedra; leaving range releases them again, so the entity count stays
 * bounded no matter how far you fly.
 */
class CollectibleField(
    private val engine: Engine,
    private val scene: Scene,
    private val transforms: TransformManager,
    private val renderables: RenderableManager,
    private val material: MaterialInstance,
    private val field: BiomeField,
) {

    companion object {
        private const val CELL = 96.0f
        private const val RADIUS = 3
        private const val PICK_RADIUS = 5.0f
    }

    /** The entity drives the scene and the renderable; [transform] is its component instance. */
    private class Shard(
        val entity: Int,
        val transform: Int,
        val x: Float,
        val y: Float,
        val z: Float,
        var phase: Float,
        val spin: Float,
    )

    private val active = HashMap<Int, Shard>()
    private val collectedCells = HashSet<Int>()
    private var mesh: UploadedMesh? = null
    private val matrix = FloatArray(16)
    private var reach = 1f

    /** Keen Eye widens how close a shard has to be to be picked up. */
    fun configure(reachScale: Float) {
        reach = reachScale.coerceIn(0.8f, 2.0f)
    }

    var collected = 0
        private set
    var lastPickupX = 0f
        private set
    var lastPickupY = 0f
        private set
    var lastPickupZ = 0f
        private set

    /** Packs a cell coordinate pair; [keyX] and [keyZ] unpack it for every sign of cx. */
    private fun key(cx: Int, cz: Int): Int = (cx shl 16) or (cz and 0xFFFF)

    private fun keyX(k: Int): Int = k shr 16

    private fun keyZ(k: Int): Int = (k shl 16) shr 16

    private fun ensureMesh() {
        if (mesh != null) return
        val data = MeshData(48)
        val top = floatArrayOf(0f, 1.75f, 0f)
        val bottom = floatArrayOf(0f, -1.15f, 0f)
        val ring = Array(6) { i ->
            val a = i.toFloat() / 6f * 6.2831855f
            floatArrayOf(cos(a) * 0.85f, 0.15f, sin(a) * 0.85f)
        }
        // uv derived from the ring angle so the crystal shader's rim term wraps the facets
        val uvC = floatArrayOf(0.5f, 0.86f)
        val base = data.vertexCount
        data.vertex(top[0], top[1], top[2], 0f, 1f, 0f, 1f, 0f, 0f, uvC[0], uvC[1], 1f, 1f, 1f)
        data.vertex(bottom[0], bottom[1], bottom[2], 0f, -1f, 0f, 1f, 0f, 0f, uvC[0], uvC[1], 1f, 1f, 1f)
        val uvRing = Array(6) { i ->
            val a = i.toFloat() / 6f * 6.2831855f
            floatArrayOf(0.5f + 0.5f * cos(a), 0.5f + 0.5f * sin(a))
        }
        for (i in 0 until 6) {
            val p = ring[i]
            val uv = uvRing[i]
            data.vertex(p[0], p[1], p[2], p[0], 0.2f, p[2], 1f, 0f, 0f, uv[0], uv[1], 1f, 1f, 1f)
        }
        for (i in 0 until 6) {
            val a = base + 2 + i
            val b = base + 2 + (i + 1) % 6
            data.tri(base, b, a)      // top cap
            data.tri(base + 1, a, b)  // bottom cap
        }
        mesh = data.upload(engine)
    }

    fun update(dt: Float, px: Float, py: Float, pz: Float): Int {
        ensureMesh()
        val pcx = floor(px / CELL).toInt()
        val pcz = floor(pz / CELL).toInt()

        var collectedNow = 0
        for (dz in -RADIUS..RADIUS) {
            for (dx in -RADIUS..RADIUS) {
                val cx = pcx + dx
                val cz = pcz + dz
                val k = key(cx, cz)
                if (active.containsKey(k) || collectedCells.contains(k)) continue
                if (Noise.rand(cx, cz, 8123) > 0.55f) continue
                val ox = cx * CELL + (0.2f + 0.6f * Noise.rand(cx, cz, 9109)) * CELL
                val oz = cz * CELL + (0.2f + 0.6f * Noise.rand(cx, cz, 9137)) * CELL
                val ground = field.height(ox, oz)
                if (ground < 1.5f) continue
                // Low enough to collect on a skim, with the occasional one that asks for a
                // short climb so the shard trail teaches the pitch control.
                val lift = if (Noise.rand(cx, cz, 9199) < 0.25f) {
                    16f + 22f * Noise.rand(cx, cz, 9173)
                } else {
                    2.2f + 6.5f * Noise.rand(cx, cz, 9173)
                }
                spawn(k, ox, ground + lift, oz)
            }
        }

        val remove = ArrayList<Int>()
        for ((k, s) in active) {
            val cx = keyX(k)
            val cz = keyZ(k)
            if (kotlin.math.abs(cx - pcx) > RADIUS || kotlin.math.abs(cz - pcz) > RADIUS) {
                release(s)
                remove.add(k)
                continue
            }
            s.phase += dt * 1.6f
            val bob = sin(s.phase) * 0.6f
            val angle = s.phase * 0.7f + s.spin
            val ca = cos(angle)
            val sa = sin(angle)
            Geo.mat4FromBasis(
                matrix,
                ca, 0f, -sa,
                0f, 1f, 0f,
                sa, 0f, ca,
                s.x, s.y + bob, s.z
            )
            transforms.setTransform(s.transform, matrix)

            val ddx = s.x - px
            val ddy = s.y + bob - py
            val ddz = s.z - pz
            if (ddx * ddx + ddy * ddy + ddz * ddz < PICK_RADIUS * reach * PICK_RADIUS * reach) {
                lastPickupX = s.x; lastPickupY = s.y + bob; lastPickupZ = s.z
                release(s)
                remove.add(k)
                collectedCells.add(k)
                collected++
                collectedNow++
            }
        }
        for (k in remove) active.remove(k)
        return collectedNow
    }

    private fun spawn(k: Int, x: Float, y: Float, z: Float) {
        val m = mesh ?: return
        val entity = EntityManager.get().create()
        val transform = transforms.create(entity)
        transforms.setTransform(transform, Geo.mat4Translation(FloatArray(16), x, y, z))
        Geo.createRenderable(
            engine, renderables, entity, m, material,
            castShadows = false, receiveShadows = false, culling = true, priority = 6
        )
        scene.addEntity(entity)
        active[k] = Shard(
            entity, transform, x, y, z,
            Noise.rand(x.toInt(), z.toInt(), 31) * 6.28f,
            Noise.rand(x.toInt(), z.toInt(), 57) * 6.28f
        )
    }

    private fun release(shard: Shard) {
        renderables.destroy(shard.entity)
        transforms.destroy(shard.entity)
        scene.removeEntity(shard.entity)
        EntityManager.get().destroy(shard.entity)
    }

    fun reset() {
        for (s in active.values) release(s)
        active.clear()
        collectedCells.clear()
        collected = 0
    }

    fun destroy() {
        reset()
        mesh?.destroy(engine)
        mesh = null
    }

    fun activeCount(): Int = active.size

    fun distanceToNearest(px: Float, py: Float, pz: Float): Float {
        var best = 9999f
        for (s in active.values) {
            val dx = s.x - px
            val dy = s.y - py
            val dz = s.z - pz
            val d = sqrt(dx * dx + dy * dy + dz * dz)
            if (d < best) best = d
        }
        return best
    }
}