package com.pawar.skyboundhorizon.render

import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.TransformManager
import com.pawar.skyboundhorizon.world.Biome
import com.pawar.skyboundhorizon.world.BiomeField
import com.pawar.skyboundhorizon.world.Noise
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

/**
 * The grass under the wing: real KayKit grass clumps, merged a small cell at a time around the
 * player. The ground's grass texture is what the field reads from the air; this is the 3D grass
 * that the bird flies through at head height.
 *
 * Cells are 12 m squares in a 5 by 5 block, so the grass reaches about 60 m around the bird
 * where it is close enough to see individual blades, and each cell is one merged mesh and one
 * draw call. The meadow carries a full cover, the wood a thinner one under the trees, and the
 * range almost none above the treeline. Clump position, species, height and green all come from
 * the cell's own hash, so a cell streams back in exactly as it was left.
 */
class GrassField(
    private val engine: Engine,
    private val scene: Scene,
    private val transforms: TransformManager,
    private val renderables: RenderableManager,
    private val field: BiomeField,
    private val mats: MaterialLibrary,
    private val models: List<ObjModel>,
) {

    companion object {
        const val CELL = 12.0f
        const val RADIUS = 2
        /** Clumps per cell under the bird, and a thinner ring at the edge of the field. */
        private const val CLUMPS_NEAR = 30
        private const val CLUMPS_EDGE = 14
        /** At most this many cells are built per frame, so streaming never stalls a frame. */
        private const val BUILDS_PER_FRAME = 2
    }

    private class Cell(
        val cx: Int,
        val cz: Int,
        val entity: Int,
        val transform: Int,
        val mesh: UploadedMesh,
    )

    private val cells = HashMap<Int, Cell>()
    private val queue = ArrayList<Int>(32)
    private val sample = FloatArray(4)
    private val normal = FloatArray(3)
    private val weights = FloatArray(Biome.COUNT)

    val cellCount: Int get() = cells.size
    var lastPlaced = 0
        private set

    private fun key(cx: Int, cz: Int): Int = (cx + 32768) * 65536 + (cz + 32768)

    /** Queues the cells around the player and drops the ones left behind. */
    fun ensure(px: Float, pz: Float) {
        if (models.isEmpty() || mats.forest == null) return
        update(px, pz)
        val ccx = floor(px / CELL).toInt()
        val ccz = floor(pz / CELL).toInt()
        queue.clear()
        val keep = HashSet<Int>((RADIUS * 2 + 1) * (RADIUS * 2 + 1))
        for (dz in -RADIUS..RADIUS) {
            for (dx in -RADIUS..RADIUS) {
                val cx = ccx + dx
                val cz = ccz + dz
                val k = key(cx, cz)
                keep.add(k)
                if (!cells.containsKey(k)) queue.add(k)
            }
        }
        // nearest cells first
        queue.sortBy { k ->
            val cx = k / 65536 - 32768
            val cz = k % 65536 - 32768
            val x = (cx + 0.5f) * CELL - px
            val z = (cz + 0.5f) * CELL - pz
            x * x + z * z
        }
        val iterator = cells.entries.iterator()
        while (iterator.hasNext()) {
            val e = iterator.next()
            if (!keep.contains(e.key)) {
                destroyCell(e.value)
                iterator.remove()
            }
        }
    }

    /** Builds up to a couple of queued cells. Returns true when work was done. */
    fun buildNext(): Boolean {
        if (queue.isEmpty()) return false
        val material = mats.forest ?: return false
        var built = false
        var n = 0
        while (n < BUILDS_PER_FRAME && queue.isNotEmpty()) {
            val k = queue.removeAt(0)
            if (cells.containsKey(k)) continue
            val cx = k / 65536 - 32768
            val cz = k % 65536 - 32768
            val mesh = buildCell(cx, cz)
            if (mesh != null && mesh.vertexCount > 0) {
                val e = EntityManager.get().create()
                val t = transforms.create(e)
                transforms.setTransform(t, Geo.mat4Identity())
                val uploaded = mesh.upload(engine)
                Geo.createRenderable(
                    engine, renderables, e, uploaded, material,
                    castShadows = false, receiveShadows = false, culling = true, priority = 5
                )
                scene.addEntity(e)
                cells[k] = Cell(cx, cz, e, t, uploaded)
                built = true
            }
            n++
        }
        return built
    }

    /** One cell of grass: every clump is placed, turned, sized and tinted by its own hash. */
    private fun buildCell(cx: Int, cz: Int): MeshData? {
        val ox = cx * CELL
        val oz = cz * CELL
        val mx = ox + CELL * 0.5f
        val mz = oz + CELL * 0.5f
        field.weights(mx, mz, weights)
        val meadow = weights[Biome.MEADOW.ordinal]
        val wood = weights[Biome.FOREST.ordinal]
        val alpine = weights[Biome.MOUNTAIN.ordinal]

        // the meadow is a full grass cover, the wood a thinner one under the trees and the
        // range almost bare: what grows where is the region's own answer
        val cover = (meadow * 1.0f + wood * 0.42f + alpine * 0.05f).coerceIn(0f, 1f)
        if (cover < 0.06f) return null

        val centreDist = max(
            abs(cx - floor(playerCellX).toInt()),
            abs(cz - floor(playerCellZ).toInt())
        )
        val count = ((if (centreDist <= 1) CLUMPS_NEAR else CLUMPS_EDGE) * cover).toInt().coerceAtLeast(1)
        val mesh = MeshData(512)
        var placed = 0
        for (i in 0 until count) {
            // a shuffle of the cell: the same cell always grows the same grass
            val rx = Noise.rand(cx * 31 + i, cz * 17 + 3, 8101)
            val rz = Noise.rand(cx * 13 + 7, cz * 29 + i, 8111)
            val lx = ox + rx * CELL
            val lz = oz + rz * CELL
            field.sample(lx, lz, sample)
            val ground = sample[0]
            if (ground < 0.35f || ground > WorldStreamer.TREE_LINE + 10f) continue
            field.normal(lx, lz, normal)
            if (normal[1] < 0.86f) continue
            field.weights(lx, lz, weights)
            val local = (weights[Biome.MEADOW.ordinal] * 1.0f +
                weights[Biome.FOREST.ordinal] * 0.42f +
                weights[Biome.MOUNTAIN.ordinal] * 0.05f).coerceIn(0f, 1f)
            if (Noise.rand(cx * 7 + i, cz * 11 + i, 8123) > local) continue

            val model = models[((Noise.rand(cx + i, cz + i, 8231) * models.size).toInt())
                .coerceIn(0, models.size - 1)]
            val height = (model.maxY - model.minY).coerceAtLeast(0.05f)
            // a natural spread of heights: short shoots through to knee-high clumps
            val target = 0.42f + 0.62f * Noise.rand(cx * 5 + i, cz * 3 + i, 8237)
            val scale = (target / height).coerceIn(0.3f, 3.2f)
            val rot = Noise.rand(cx * 3 + i, cz * 5 + i, 8243) * 6.2831855f
            val shade = 0.84f + 0.32f * Noise.rand(cx + i * 3, cz + i * 7, 8249)
            val r = shade * (0.92f + 0.18f * Noise.rand(cx + i, cz + 2, 8257))
            val g = shade * (1.00f + 0.10f * Noise.rand(cx + 4, cz + i, 8263))
            val b = shade * (0.80f + 0.22f * Noise.rand(cx + 6, cz + 6, 8269))
            ObjLoader.append(mesh, model, lx, ground, lz, scale, rot, r, g, b)
            placed++
        }
        lastPlaced = placed
        return if (mesh.isEmpty) null else mesh
    }

    private var playerCellX = 0f
    private var playerCellZ = 0f

    /** Moves the grass field with the bird: [px], [pz] is the player's position. */
    fun update(px: Float, pz: Float) {
        playerCellX = px / CELL
        playerCellZ = pz / CELL
    }

    private fun destroyCell(cell: Cell) {
        renderables.destroy(cell.entity)
        transforms.destroy(cell.entity)
        scene.removeEntity(cell.entity)
        EntityManager.get().destroy(cell.entity)
        cell.mesh.destroy(engine)
    }

    fun destroy() {
        for (c in cells.values.toList()) destroyCell(c)
        cells.clear()
        queue.clear()
    }
}
