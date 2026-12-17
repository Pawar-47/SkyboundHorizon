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
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Streams the world in square chunks around the player with three LOD rings, merged foliage
 * geometry (no per-tree draw calls) and a single ocean plane that follows the camera.
 *
 * One chunk is built per frame, nearest first, so the frame budget stays flat while flying.
 */
class WorldStreamer(
    private val engine: Engine,
    private val scene: Scene,
    private val transforms: TransformManager,
    private val renderables: RenderableManager,
    private val field: BiomeField,
    private val mats: MaterialLibrary,
    private val assets: android.content.res.AssetManager,
) {

    // KayKit forest props, parsed once and merged into the near chunk meshes
    private var propTree: ObjModel? = null
    private var propTreeAlt: ObjModel? = null
    private var propBush: ObjModel? = null
    private var propRock: ObjModel? = null
    private var propGrass: ObjModel? = null
    // Medieval Village pieces (glTF + bin from the kit), merged into the near chunks' camps
    private var villageCrate: ObjModel? = null
    private var villageWagon: ObjModel? = null
    private var villageBrick: ObjModel? = null
    private var villageFence: ObjModel? = null
    private var villageVine: ObjModel? = null
    private var villageChimney: ObjModel? = null
    private var villageWall: ObjModel? = null
    private var villageWindowWall: ObjModel? = null
    private var villageDoorWall: ObjModel? = null
    private var villageDoor: ObjModel? = null
    private var villageRoof: ObjModel? = null
    private var villageFloor: ObjModel? = null
    private var playerX = 0f
    private var playerZ = 0f

    init {
        propTree = loadProp("Tree_1_A_Color1.obj")
        propTreeAlt = loadProp("Tree_4_A_Color1.obj")
        propBush = loadProp("Bush_2_E_Color1.obj")
        propRock = loadProp("Rock_3_G_Color1.obj")
        propGrass = loadProp("Grass_1_C_Singlesided_Color1.obj")
        val loaded = listOf(propTree, propTreeAlt, propBush, propRock, propGrass).count { it != null }
        com.pawar.skyboundhorizon.Diag.log("forest props: $loaded/5")
        villageCrate = loadVillage("Prop_Crate")
        villageWagon = loadVillage("Prop_Wagon")
        villageBrick = loadVillage("Prop_Brick1")
        villageFence = loadVillage("Prop_WoodenFence_Single")
        villageVine = loadVillage("Prop_Vine1")
        villageChimney = loadVillage("Prop_Chimney2")
        val village = listOf(
            villageCrate, villageWagon, villageBrick,
            villageFence, villageVine, villageChimney
        ).count { it != null }
        com.pawar.skyboundhorizon.Diag.log("village pieces: $village/6")
        villageWall = loadVillage("Wall_Plaster_Straight")
        villageWindowWall = loadVillage("Wall_Plaster_Window_Thin_Round")
        villageDoorWall = loadVillage("Wall_Plaster_Door_Round")
        villageDoor = loadVillage("Door_1_Round")
        villageRoof = loadVillage("Roof_RoundTiles_4x4")
        villageFloor = loadVillage("Floor_WoodDark")
    }

    private fun loadProp(name: String): ObjModel? = try {
        assets.open("forest/$name").bufferedReader().use { ObjLoader.parse(it.readText()) }
    } catch (t: Throwable) {
        com.pawar.skyboundhorizon.Diag.log("prop $name: ${t.javaClass.simpleName}")
        null
    }

    private fun loadVillage(name: String): ObjModel? =
        GltfLoader.open(assets, "village/$name.gltf")

    companion object {
        const val CHUNK = 192.0f
        const val RADIUS = 4
        const val SEA_LEVEL = 0.0f
        /** Above this the ground turns to snow; below it is grass, litter or bare stone. */
        const val SNOW_LINE = 152.0f
        /** Above this the wood stops climbing. */
        const val TREE_LINE = 118.0f
        private const val RES_LOD0 = 48
        private const val RES_LOD1 = 24
        private const val RES_LOD2 = 10
    }

    /**
     * A streamed chunk. Filament addresses transform components by instance, so each entity
     * carries its own transform instance next to it.
     */
    private class Chunk(
        val cx: Int,
        val cz: Int,
        var lod: Int,
        val biome: Int,
        val entity: Int,
        val transform: Int,
        val mesh: UploadedMesh,
        val floraEntity: Int?,
        val floraTransform: Int?,
        val floraMesh: UploadedMesh?,
        val trunkEntity: Int?,
        val trunkTransform: Int?,
        val trunkMesh: UploadedMesh?,
        val propsEntity: Int?,
        val propsTransform: Int?,
        val propsMesh: UploadedMesh?,
        val villageEntity: Int?,
        val villageTransform: Int?,
        val villageMesh: UploadedMesh?,
    )

    private class Pending(val cx: Int, val cz: Int, val lod: Int, val dist: Float)

    private val chunks = HashMap<Int, Chunk>()
    private val pending = ArrayList<Pending>(96)
    private val sample = FloatArray(4)
    private val normal = FloatArray(3)

    private var waterEntity = 0
    private var waterTransform = 0
    private var waterMesh: UploadedMesh? = null

    private var built = 0
    val chunkCount: Int get() = chunks.size
    var lastBuildMs = 0L
        private set

    val seaLevel: Float get() = SEA_LEVEL

    private fun key(cx: Int, cz: Int): Int = (cx + 32768) * 65536 + (cz + 32768)

    private fun lodForRing(ring: Int): Int = when {
        ring <= 1 -> 0
        ring <= 2 -> 1
        else -> 2
    }

    private fun resolution(lod: Int): Int = when (lod) {
        0 -> RES_LOD0
        1 -> RES_LOD1
        else -> RES_LOD2
    }

    /** Queues every chunk that should exist around the player and evicts the rest. */
    fun ensure(px: Float, pz: Float) {
        playerX = px
        playerZ = pz
        val ccx = floor(px / CHUNK).toInt()
        val ccz = floor(pz / CHUNK).toInt()
        pending.clear()

        val keep = HashSet<Int>((RADIUS * 2 + 3) * (RADIUS * 2 + 3))
        for (dz in -RADIUS..RADIUS) {
            for (dx in -RADIUS..RADIUS) {
                val cx = ccx + dx
                val cz = ccz + dz
                val ring = max(abs(dx), abs(dz))
                val k = key(cx, cz)
                keep.add(k)
                val lod = lodForRing(ring)
                val existing = chunks[k]
                if (existing == null) {
                    val biome = field.dominant(cx * CHUNK + CHUNK * 0.5f, cz * CHUNK + CHUNK * 0.5f)
                    if (mats.biomeTerrain[biome] != null) {
                        pending.add(Pending(cx, cz, lod, ring.toFloat() + distToChunk(px, pz, cx, cz)))
                    }
                } else if (existing.lod != lod) {
                    destroyChunk(existing)
                    chunks.remove(k)
                }
            }
        }
        pending.sortBy { it.dist }
        val iterator = chunks.entries.iterator()
        while (iterator.hasNext()) {
            val e = iterator.next()
            if (!keep.contains(e.key)) {
                destroyChunk(e.value)
                iterator.remove()
            }
        }
        ensureWater(px, pz)
    }

    private fun distToChunk(px: Float, pz: Float, cx: Int, cz: Int): Float {
        val x = (cx * CHUNK + CHUNK * 0.5f) - px
        val z = (cz * CHUNK + CHUNK * 0.5f) - pz
        return sqrt(x * x + z * z) / CHUNK
    }

    /** Builds the next queued chunk. Returns true when one was built. */
    fun buildNext(): Boolean {
        if (pending.isEmpty()) return false
        val p = pending.removeAt(0)
        // the queue can hold stale entries after an ensure() from a later frame
        if (chunks.containsKey(key(p.cx, p.cz))) return false
        val biome = field.dominant(p.cx * CHUNK + CHUNK * 0.5f, p.cz * CHUNK + CHUNK * 0.5f)
        if (mats.biomeTerrain[biome] == null) return false
        val start = System.nanoTime()
        val near = distToChunk(playerX, playerZ, p.cx, p.cz) < 1.7f
        buildChunk(p.cx, p.cz, p.lod, biome, near)
        built++
        lastBuildMs = (System.nanoTime() - start) / 1_000_000L
        return true
    }

    val pendingCount: Int get() = pending.size

    // --------------------------------------------------------------- terrain

    private fun buildChunk(cx: Int, cz: Int, lod: Int, biome: Int, near: Boolean) {
        val mesh = MeshData(1024)
        val res = resolution(lod)
        val step = CHUNK / res
        val ox = cx * CHUNK
        val oz = cz * CHUNK
        val gn = res + 3

        val heights = FloatArray(gn * gn)
        val tints = FloatArray(gn * gn * 3)
        for (j in 0 until gn) {
            val z = oz + (j - 1) * step
            for (i in 0 until gn) {
                val x = ox + (i - 1) * step
                field.sample(x, z, sample)
                heights[j * gn + i] = sample[0]
                tints[(j * gn + i) * 3] = sample[1]
                tints[(j * gn + i) * 3 + 1] = sample[2]
                tints[(j * gn + i) * 3 + 2] = sample[3]
            }
        }

        val base = mesh.vertexCount
        val tintVariation = 0.92f + 0.16f * Noise.fbm(ox * 0.01f, oz * 0.01f, 77, 2)
        for (j in 0..res) {
            for (i in 0..res) {
                val gi = (j + 1) * gn + (i + 1)
                val x = ox + i * step
                val z = oz + j * step
                val h = heights[gi]
                val hl = heights[(j + 1) * gn + (i)]
                val hr = heights[(j + 1) * gn + (i + 2)]
                val hd = heights[(j) * gn + (i + 1)]
                val hu = heights[(j + 2) * gn + (i + 1)]
                var nx = (hl - hr) / (2f * step)
                var nz = (hd - hu) / (2f * step)
                var ny = 1f
                val len = sqrt(nx * nx + ny * ny + nz * nz)
                nx /= len; ny /= len; nz /= len

                val slope = 1f - ny
                // Bare rock shows wherever the ground is too steep to hold soil, and the
                // treeline gives way to snow with altitude, so one landscape reads as
                // meadow, then wood, then range without any region ever switching on.
                val rock = ((slope - 0.12f) * 3.4f).coerceIn(0f, 1f)
                val snow = ((h - SNOW_LINE + 14f * Noise.fbm(x * 0.02f, z * 0.02f, 613, 2) - 7f) / 26f)
                    .coerceIn(0f, 1f)
                var r = tints[gi * 3]
                var g = tints[gi * 3 + 1]
                var b = tints[gi * 3 + 2]
                // stony grey-brown on the steep faces
                r = r * (1f - rock) + 0.44f * rock
                g = g * (1f - rock) + 0.42f * rock
                b = b * (1f - rock) + 0.38f * rock
                // cold, bright snow lying above the treeline
                r = r * (1f - snow) + 0.93f * snow
                g = g * (1f - snow) + 0.95f * snow
                b = b * (1f - snow) + 0.99f * snow
                r *= tintVariation
                g *= tintVariation
                b *= tintVariation

                mesh.vertex(
                    x, h, z, nx, ny, nz,
                    1f, 0f, 0f,
                    x * 0.0625f, z * 0.0625f,
                    r, g, b, 1f
                )
            }
        }
        for (j in 0 until res) {
            for (i in 0 until res) {
                val a = base + j * (res + 1) + i
                val bId = a + 1
                val c = a + res + 2
                val d = a + res + 1
                mesh.tri(a, c, bId)
                mesh.tri(a, d, c)
            }
        }

        val material = mats.biomeTerrain[biome] ?: return
        val entity = EntityManager.get().create()
        val transform = transforms.create(entity)
        transforms.setTransform(transform, Geo.mat4Identity())
        val uploaded = mesh.upload(engine)
        Geo.createRenderable(engine, renderables, entity, uploaded, material, castShadows = true)
        scene.addEntity(entity)

        var floraEntity: Int? = null
        var floraTransform: Int? = null
        var floraMesh: UploadedMesh? = null
        var trunkEntity: Int? = null
        var trunkTransform: Int? = null
        var trunkMesh: UploadedMesh? = null

        val useProps = lod == 0 && near && mats.forest != null && propTree != null
        if (lod <= 1 && mats.biomeCanopy[biome] != null && mats.bark != null) {
            val flora = buildFlora(ox, oz, res, lod, heights, gn, useProps)
            if (flora != null) {
                if (flora.canopy.vertexCount > 0) {
                    val e = EntityManager.get().create()
                    val t = transforms.create(e)
                    transforms.setTransform(t, Geo.mat4Identity())
                    val m = flora.canopy.upload(engine)
                    Geo.createRenderable(engine, renderables, e, m, mats.biomeCanopy[biome]!!, castShadows = false)
                    scene.addEntity(e)
                    floraEntity = e
                    floraTransform = t
                    floraMesh = m
                }
                if (flora.trunks.vertexCount > 0) {
                    val e = EntityManager.get().create()
                    val t = transforms.create(e)
                    transforms.setTransform(t, Geo.mat4Identity())
                    val m = flora.trunks.upload(engine)
                    Geo.createRenderable(engine, renderables, e, m, mats.bark!!, castShadows = true)
                    scene.addEntity(e)
                    trunkEntity = e
                    trunkTransform = t
                    trunkMesh = m
                }
            }
        }

        var propsEntity: Int? = null
        var propsTransform: Int? = null
        var propsMesh: UploadedMesh? = null
        if (useProps) {
            val props = buildProps(ox, oz)
            if (props != null && props.vertexCount > 0) {
                val e = EntityManager.get().create()
                val t = transforms.create(e)
                transforms.setTransform(t, Geo.mat4Identity())
                val m = props.upload(engine)
                Geo.createRenderable(engine, renderables, e, m, mats.forest!!, castShadows = true)
                scene.addEntity(e)
                propsEntity = e
                propsTransform = t
                propsMesh = m
            }
        }

        var villageEntity: Int? = null
        var villageTransform: Int? = null
        var villageMesh: UploadedMesh? = null
        if (lod == 0 && near && mats.village != null) {
            val village = buildVillage(ox, oz)
            if (village != null && village.vertexCount > 0) {
                val e = EntityManager.get().create()
                val t = transforms.create(e)
                transforms.setTransform(t, Geo.mat4Identity())
                val m = village.upload(engine)
                Geo.createRenderable(engine, renderables, e, m, mats.village!!, castShadows = true)
                scene.addEntity(e)
                villageEntity = e
                villageTransform = t
                villageMesh = m
            }
        }

        chunks[key(cx, cz)] = Chunk(
            cx, cz, lod, biome, entity, transform, uploaded,
            floraEntity, floraTransform, floraMesh,
            trunkEntity, trunkTransform, trunkMesh,
            propsEntity, propsTransform, propsMesh,
            villageEntity, villageTransform, villageMesh
        )
    }

    private class Flora(val canopy: MeshData, val trunks: MeshData)

    private fun buildFlora(ox: Float, oz: Float, res: Int, lod: Int, heights: FloatArray, gn: Int, useProps: Boolean): Flora? {
        val biomeWeights = FloatArray(Biome.COUNT)
        field.weights(ox + CHUNK * 0.5f, oz + CHUNK * 0.5f, biomeWeights)
        var density = 0f
        for (i in 0 until Biome.COUNT) density += biomeWeights[i] * Biome.all[i].treeDensity
        if (density < 0.03f) return null

        val canopy = MeshData(1024)
        val trunks = MeshData(512)
        val cells = if (lod == 0) 9 else 5
        val cellSize = CHUNK / cells
        val step = CHUNK / res

        // Near chunks draw the KayKit forest props instead of procedural trees; the grass
        // cards below are still added, so skip the tree sampling entirely when props are used.
        if (!useProps) {
            for (cz in 0 until cells) {
                for (cx in 0 until cells) {
                    val hx = Noise.rand(cx + (ox / cellSize).toInt(), cz + (oz / cellSize).toInt(), 991)
                    val hz = Noise.rand(cx + (ox / cellSize).toInt(), cz + (oz / cellSize).toInt(), 997)
                    val pick = Noise.rand(cx + (ox / cellSize).toInt() * 3, cz + (oz / cellSize).toInt() * 5, 1993)
                    val lx = ox + (cx + 0.15f + 0.7f * hx) * cellSize
                    val lz = oz + (cz + 0.15f + 0.7f * hz) * cellSize

                    field.sample(lx, lz, sample)
                    val ground = sample[0]
                    if (ground < SEA_LEVEL + 1.2f) continue
                    field.weights(lx, lz, biomeWeights)
                    var localDensity = 0f
                    var tintR = 0f
                    var tintG = 0f
                    var tintB = 0f
                    for (i in 0 until Biome.COUNT) {
                        val w = biomeWeights[i]
                        val b = Biome.all[i]
                        localDensity += w * b.treeDensity
                        tintR += w * b.tintR
                        tintG += w * b.tintG
                        tintB += w * b.tintB
                    }
                    if (pick > localDensity) continue

                    field.normal(lx, lz, normal)
                    if (normal[1] < 0.80f) continue

                    val size = 0.75f + 0.55f * Noise.rand(cx * 7 + 11, cz * 13 + 5, 4409)
                    val trunkH = if (lod == 0) 5.4f * size else 4.2f * size
                    val radius = (0.30f + 0.16f * size)
                    val shade = 0.86f + 0.28f * Noise.rand(cx + 3, cz + 9, 881)
                    val cr = tintR * shade
                    val cg = tintG * shade
                    val cb = tintB * shade

                    addTrunk(trunks, lx, ground, lz, trunkH, radius, cr * 0.85f, cg * 0.8f, cb * 0.78f)
                    addCanopy(canopy, lx, ground + trunkH, lz, size, cr, cg, cb, if (lod == 0) 3 else 2)
                }
            }
        }

        if (lod == 0) {
            // Ground cover: the meadow carries far more of it than the wood does, and the
            // range carries none above the treeline, so the three regions read as three
            // places from the air rather than one texture everywhere.
            field.weights(ox + CHUNK * 0.5f, oz + CHUNK * 0.5f, biomeWeights)
            val meadow = biomeWeights[Biome.MEADOW.ordinal]
            val wood = biomeWeights[Biome.FOREST.ordinal]
            val coverCount = (7f + 16f * meadow + 6f * wood).toInt()
            for (k in 0 until coverCount) {
                val rx = Noise.rand(k + (ox / 8f).toInt(), 3, 6151)
                val rz = Noise.rand(k + 7, (oz / 8f).toInt(), 6173)
                val lx = ox + rx * CHUNK
                val lz = oz + rz * CHUNK
                field.sample(lx, lz, sample)
                val ground = sample[0]
                if (ground < SEA_LEVEL + 0.8f || ground > TREE_LINE) continue
                addTuft(
                    canopy, lx, ground, lz,
                    1.1f + 0.9f * Noise.rand(k, 5, 7127),
                    sample[1], sample[2], sample[3]
                )
            }
            // Wildflowers: short, bright cards dotted through the meadow only.
            if (meadow > 0.45f) {
                for (k in 0 until 10) {
                    val rx = Noise.rand(k + (ox / 4f).toInt(), 23, 6181)
                    val rz = Noise.rand(k + 13, (oz / 4f).toInt(), 6197)
                    val lx = ox + rx * CHUNK
                    val lz = oz + rz * CHUNK
                    field.sample(lx, lz, sample)
                    val ground = sample[0]
                    if (ground < SEA_LEVEL + 1.0f || ground > TREE_LINE) continue
                    val hue = Noise.rand(k, 9, 6203)
                    val fr = if (hue < 0.4f) 0.98f else if (hue < 0.7f) 0.99f else 0.86f
                    val fg = if (hue < 0.4f) 0.94f else if (hue < 0.7f) 0.80f else 0.72f
                    val fb = if (hue < 0.4f) 0.72f else if (hue < 0.7f) 0.30f else 0.92f
                    addFlowers(canopy, lx, ground, lz, 0.55f + 0.35f * Noise.rand(k, 11, 6211), fr, fg, fb)
                }
            }
        }
        return Flora(canopy, trunks)
    }

    private val villageWeights = FloatArray(Biome.COUNT)

    /**
     * A small farm camp of real Medieval Village pieces (crates, a wagon, stone piles, a fence
     * run, a vine and a chimney) in a meadow or forest clearing. One camp per few chunks, so the
     * valley keeps a few landmarks instead of a village on every hill.
     */
    private fun buildVillage(ox: Float, oz: Float): MeshData? {
        val wx = ox + CHUNK * 0.5f
        val wz = oz + CHUNK * 0.5f
        field.weights(wx, wz, villageWeights)
        val meadow = villageWeights[Biome.MEADOW.ordinal]
        val forest = villageWeights[Biome.FOREST.ordinal]
        if (meadow + forest < 0.72f) return null
        // a stable hash of the chunk keeps a camp in the same place as chunks stream back in
        val pick = Noise.rand(ox.toInt(), oz.toInt(), 7127)
        if (pick > 0.15f) return null

        val sx = 0.2f + 0.6f * Noise.rand(ox.toInt() + 3, oz.toInt() + 5, 7169)
        val sz = 0.2f + 0.6f * Noise.rand(ox.toInt() + 7, oz.toInt() + 9, 7193)
        val cx = ox + sx * CHUNK
        val cz = oz + sz * CHUNK
        field.sample(cx, cz, sample)
        val ground = sample[0]
        if (ground < SEA_LEVEL + 1.5f || ground > TREE_LINE) return null
        field.normal(cx, cz, normal)
        if (normal[1] < 0.92f) return null

        val mesh = MeshData(2048)
        villageCrate?.let {
            piece(mesh, it, cx - 3.2f, ground, cz - 1.4f, 1.1f, 0.4f, 0.72f, 0.54f, 0.38f)
            piece(mesh, it, cx - 4.1f, ground, cz + 0.9f, 0.9f, 1.1f, 0.66f, 0.50f, 0.36f)
        }
        villageWagon?.let {
            piece(mesh, it, cx + 4.6f, ground, cz - 2.8f, 2.4f, 2.2f, 0.58f, 0.44f, 0.34f)
        }
        villageBrick?.let {
            piece(mesh, it, cx + 1.8f, ground, cz + 4.2f, 0.7f, 0.7f, 0.62f, 0.56f, 0.50f)
            piece(mesh, it, cx - 0.6f, ground, cz + 4.8f, 1.5f, 0.0f, 0.58f, 0.52f, 0.46f)
        }
        villageChimney?.let {
            piece(mesh, it, cx + 5.2f, ground, cz + 3.4f, 2.6f, 1.6f, 0.56f, 0.50f, 0.46f)
        }
        villageFence?.let {
            for (k in 0 until 4) {
                piece(
                    mesh, it, cx - 5.4f + k * 1.5f, ground, cz - 3.4f,
                    1.05f, 0.6f + k * 0.25f, 0.52f, 0.40f, 0.30f
                )
            }
        }
        villageVine?.let {
            piece(mesh, it, cx - 3.2f, ground + 0.75f, cz - 1.4f, 0.55f, 2.4f, 0.36f, 0.56f, 0.32f)
        }
        // a rare cottage of real walls, a roof and a floor, one per dozen camps
        val wall = villageWall
        val roof = villageRoof
        val floor = villageFloor
        if (pick < 0.05f && wall != null && roof != null && floor != null) {
            val wh = (wall.maxY - wall.minY).coerceAtLeast(0.1f)
            val half = (wall.radius * (3.0f / wh)).coerceAtLeast(0.8f).coerceAtMost(4.5f)
            val bx = cx + 9.5f
            val bz = cz - 5.5f
            field.sample(bx, bz, sample)
            if (sample[0] > SEA_LEVEL + 1.5f) {
                val by = sample[0]
                piece(mesh, floor, bx, by + 0.05f, bz, 0.18f, 0f, 0.58f, 0.48f, 0.36f)
                // the walls stand 3 m high; three plaster walls and one window wall
                piece(mesh, wall, bx - half, by + 0.15f, bz, 3.0f, 1.5707964f, 0.86f, 0.84f, 0.78f)
                piece(mesh, wall, bx + half, by + 0.15f, bz, 3.0f, -1.5707964f, 0.86f, 0.84f, 0.78f)
                val side = villageWindowWall ?: wall
                piece(mesh, side, bx, by + 0.15f, bz - half, 3.0f, 0f, 0.86f, 0.84f, 0.78f)
                val front = villageDoorWall ?: wall
                piece(mesh, front, bx, by + 0.15f, bz + half, 3.0f, 3.1415927f, 0.86f, 0.84f, 0.78f)
                villageDoor?.let {
                    piece(mesh, it, bx, by + 0.15f, bz + half - 0.05f, 2.2f, 3.1415927f, 0.42f, 0.30f, 0.22f)
                }
                // the roof rests on the wall tops, scaled to the footprint
                piece(mesh, roof, bx, by + 3.15f, bz, 1.9f, 0f, 0.66f, 0.32f, 0.26f)
            }
        }
        return if (mesh.isEmpty) null else mesh
    }

    /** Merges one village piece at real size: its own height sets the scale off the ground. */
    private fun piece(
        mesh: MeshData, model: ObjModel,
        x: Float, y: Float, z: Float,
        targetHeight: Float, rotation: Float,
        r: Float, g: Float, b: Float,
    ) {
        val height = (model.maxY - model.minY).coerceAtLeast(0.01f)
        val scale = if (targetHeight > 0.05f) targetHeight / height else 1f
        ObjLoader.append(mesh, model, x, y - model.minY * scale, z, scale, rotation, r, g, b)
    }

    /**
     * Real KayKit nature geometry for the chunks around the player, merged into one mesh per
     * chunk so a whole wood is a single draw call. The mix follows the region: the wood is all
     * trees and undergrowth, the meadow is grass and the odd standing tree or boulder, and the
     * range has only boulders and scree, thinning out above the treeline.
     */
    private fun buildProps(ox: Float, oz: Float): MeshData? {
        val tree = propTree ?: return null
        val mesh = MeshData(8192)
        val cells = 6
        val cellSize = CHUNK / cells
        val biomeWeights = FloatArray(Biome.COUNT)
        var placed = 0

        for (cz in 0 until cells) {
            for (cx in 0 until cells) {
                val seedX = cx + (ox / cellSize).toInt()
                val seedZ = cz + (oz / cellSize).toInt()
                val hx = Noise.rand(seedX, seedZ, 3301)
                val hz = Noise.rand(seedX, seedZ, 3307)
                val pick = Noise.rand(seedX * 3 + 1, seedZ * 5 + 2, 4513)
                val lx = ox + (cx + 0.18f + 0.64f * hx) * cellSize
                val lz = oz + (cz + 0.18f + 0.64f * hz) * cellSize

                field.sample(lx, lz, sample)
                val ground = sample[0]
                if (ground < SEA_LEVEL + 1.2f || ground > TREE_LINE) continue
                field.normal(lx, lz, normal)
                if (normal[1] < 0.82f) continue
                field.weights(lx, lz, biomeWeights)

                val wood = biomeWeights[Biome.FOREST.ordinal]
                val meadow = biomeWeights[Biome.MEADOW.ordinal]
                val alpine = biomeWeights[Biome.MOUNTAIN.ordinal]
                // the wood runs out with altitude, so the treeline is a real line, not a band
                val thin = ((TREE_LINE - ground) / 40f).coerceIn(0f, 1f)
                val density = (wood * thin * 1.35f + meadow * 0.20f + alpine * 0.10f)
                if (pick > density) continue

                val rot = Noise.rand(seedX, seedZ, 9901) * 6.2831855f
                val size = 0.8f + 0.5f * Noise.rand(seedX, seedZ, 6607)
                val shade = 0.86f + 0.22f * Noise.rand(seedX, seedZ, 4243)
                // what grows here: trees only in the wood, grass mostly in the meadow
                val kind = Noise.rand(seedX, seedZ, 8821) - wood * 0.30f + meadow * 0.12f
                placed++
                when {
                    kind < 0.52f -> {
                        val alt = Noise.rand(seedX, seedZ, 77) < 0.35f
                        val model = if (alt) (propTreeAlt ?: tree) else tree
                        ObjLoader.append(mesh, model, lx, ground, lz, (3.1f + 1.2f * size), rot, shade, shade, shade)
                    }
                    kind < 0.68f -> propBush?.let {
                        ObjLoader.append(mesh, it, lx, ground, lz, 1.6f + 0.9f * size, rot, shade, shade, shade)
                    }
                    kind < 0.84f -> propRock?.let {
                        ObjLoader.append(
                            mesh, it, lx, ground - 0.35f, lz, 1.0f + 2.1f * size, rot,
                            shade * 0.94f, shade * 0.95f, shade * 0.99f
                        )
                    }
                    else -> propGrass?.let {
                        ObjLoader.append(
                            mesh, it, lx, ground, lz, 1.0f + 0.7f * size, rot,
                            shade * 0.95f, shade * 1.08f, shade * 0.80f
                        )
                    }
                }
            }
        }
        return if (mesh.isEmpty) null else mesh.also { lastPropsPlaced = placed }
    }

    /** How many props the last near chunk placed, for the diagnostic line. */
    var lastPropsPlaced = 0
        private set

    private fun addTrunk(mesh: MeshData, x: Float, y: Float, z: Float, height: Float, radius: Float, r: Float, g: Float, b: Float) {
        val sides = 4
        for (s in 0 until sides) {
            val a0 = (s.toFloat() / sides) * 6.2831855f
            val a1 = ((s + 1).toFloat() / sides) * 6.2831855f
            val c0 = cos(a0)
            val s0 = sin(a0)
            val c1 = cos(a1)
            val s1 = sin(a1)
            val nx = (c0 + c1) * 0.5f
            val nz = (s0 + s1) * 0.5f
            val nl = sqrt(nx * nx + nz * nz)
            val vbase = mesh.vertexCount
            mesh.vertex(x + c0 * radius, y, z + s0 * radius, nx / nl, 0f, nz / nl, -s0, 0f, c0, 0f, 1f, r * 0.8f, g * 0.8f, b * 0.8f)
            mesh.vertex(x + c1 * radius, y, z + s1 * radius, nx / nl, 0f, nz / nl, -s1, 0f, c1, 1f, 1f, r * 0.8f, g * 0.8f, b * 0.8f)
            mesh.vertex(x + c1 * radius * 0.6f, y + height, z + s1 * radius * 0.6f, nx / nl, 0.15f, nz / nl, -s1, 0f, c1, 1f, 0f, r, g, b)
            mesh.vertex(x + c0 * radius * 0.6f, y + height, z + s0 * radius * 0.6f, nx / nl, 0.15f, nz / nl, -s0, 0f, c0, 0f, 0f, r, g, b)
            mesh.quad(vbase, vbase + 3, vbase + 2, vbase + 1)
        }
    }

    private fun addCanopy(mesh: MeshData, x: Float, y: Float, z: Float, size: Float, r: Float, g: Float, b: Float, cards: Int) {
        val w = 2.35f * size
        val h = 3.6f * size
        val yBottom = y - h * 0.32f
        val yTop = y + h * 0.68f
        for (c in 0 until cards) {
            val angle = (c.toFloat() / cards) * 3.1415927f
            val ca = cos(angle)
            val sa = sin(angle)
            val p0 = floatArrayOf(x - w * ca, yBottom, z - w * sa)
            val p1 = floatArrayOf(x + w * ca, yBottom, z + w * sa)
            val p2 = floatArrayOf(x + w * ca, yTop, z + w * sa)
            val p3 = floatArrayOf(x - w * ca, yTop, z - w * sa)
            Geo.card(mesh, p0, p1, p2, p3, 1f, 1f, r, g, b)
        }
    }

    private fun addTuft(mesh: MeshData, x: Float, y: Float, z: Float, size: Float, r: Float, g: Float, b: Float) {
        val w = size * 0.9f
        val h = size
        for (c in 0 until 2) {
            val angle = c * 1.5707964f + 0.4f
            val ca = cos(angle)
            val sa = sin(angle)
            val p0 = floatArrayOf(x - w * ca, y, z - w * sa)
            val p1 = floatArrayOf(x + w * ca, y, z + w * sa)
            val p2 = floatArrayOf(x + w * ca, y + h, z + w * sa)
            val p3 = floatArrayOf(x - w * ca, y + h, z - w * sa)
            Geo.card(mesh, p0, p1, p2, p3, 1f, 1f, r * 1.05f, g * 1.05f, b * 0.95f)
        }
    }

    /**
     * A wildflower patch: three small crossed cards of stem-and-head colour, so the meadow gets
     * drifts of colour from the air instead of a flat green sheet.
     */
    private fun addFlowers(mesh: MeshData, x: Float, y: Float, z: Float, size: Float, r: Float, g: Float, b: Float) {
        val w = size * 0.55f
        val h = size * 1.15f
        // a green stem card first, then the head above it, both crossed in two planes
        for (c in 0 until 2) {
            val angle = c * 1.5707964f + 0.7f
            val ca = cos(angle)
            val sa = sin(angle)
            val stem0 = floatArrayOf(x - w * 0.25f * ca, y, z - w * 0.25f * sa)
            val stem1 = floatArrayOf(x + w * 0.25f * ca, y, z + w * 0.25f * sa)
            val stem2 = floatArrayOf(x + w * 0.25f * ca, y + h * 0.72f, z + w * 0.25f * sa)
            val stem3 = floatArrayOf(x - w * 0.25f * ca, y + h * 0.72f, z - w * 0.25f * sa)
            Geo.card(mesh, stem0, stem1, stem2, stem3, 1f, 1f, r * 0.25f, g * 0.55f, b * 0.22f)

            val head0 = floatArrayOf(x - w * ca, y + h * 0.70f, z - w * sa)
            val head1 = floatArrayOf(x + w * ca, y + h * 0.70f, z + w * sa)
            val head2 = floatArrayOf(x + w * ca, y + h, z + w * sa)
            val head3 = floatArrayOf(x - w * ca, y + h, z - w * sa)
            Geo.card(mesh, head0, head1, head2, head3, 1f, 1f, r, g, b)
        }
    }

    // --------------------------------------------------------------- water

    private fun ensureWater(px: Float, pz: Float) {
        val material = mats.water
        if (material == null) return
        if (waterEntity == 0) {
            val mesh = MeshData(16)
            val extent = 2600f
            val y = SEA_LEVEL
            val base = mesh.vertexCount
            mesh.vertex(-extent, y, -extent, 0f, 1f, 0f, 1f, 0f, 0f, -extent * 0.06f, -extent * 0.06f, 1f, 1f, 1f)
            mesh.vertex(extent, y, -extent, 0f, 1f, 0f, 1f, 0f, 0f, extent * 0.06f, -extent * 0.06f, 1f, 1f, 1f)
            mesh.vertex(extent, y, extent, 0f, 1f, 0f, 1f, 0f, 0f, extent * 0.06f, extent * 0.06f, 1f, 1f, 1f)
            mesh.vertex(-extent, y, extent, 0f, 1f, 0f, 1f, 0f, 0f, -extent * 0.06f, extent * 0.06f, 1f, 1f, 1f)
            mesh.quad(base, base + 3, base + 2, base + 1)
            val e = EntityManager.get().create()
            val t = transforms.create(e)
            transforms.setTransform(t, Geo.mat4Identity())
            val uploaded = mesh.upload(engine)
            Geo.createRenderable(engine, renderables, e, uploaded, material, castShadows = false, receiveShadows = false, priority = 6)
            scene.addEntity(e)
            waterEntity = e
            waterTransform = t
            waterMesh = uploaded
        }
        val cx = Math.round(px / 16f) * 16f
        val cz = Math.round(pz / 16f) * 16f
        transforms.setTransform(waterTransform, Geo.mat4Translation(FloatArray(16), cx, 0f, cz))
    }

    // --------------------------------------------------------------- teardown

    private fun destroyChunk(chunk: Chunk) {
        renderables.destroy(chunk.entity)
        transforms.destroy(chunk.entity)
        scene.removeEntity(chunk.entity)
        EntityManager.get().destroy(chunk.entity)
        chunk.mesh.destroy(engine)
        chunk.floraEntity?.let {
            renderables.destroy(it)
            transforms.destroy(it)
            scene.removeEntity(it)
            EntityManager.get().destroy(it)
        }
        chunk.floraMesh?.destroy(engine)
        chunk.trunkEntity?.let {
            renderables.destroy(it)
            transforms.destroy(it)
            scene.removeEntity(it)
            EntityManager.get().destroy(it)
        }
        chunk.trunkMesh?.destroy(engine)
        chunk.propsEntity?.let {
            renderables.destroy(it)
            transforms.destroy(it)
            scene.removeEntity(it)
            EntityManager.get().destroy(it)
        }
        chunk.propsMesh?.destroy(engine)
        chunk.villageEntity?.let {
            renderables.destroy(it)
            transforms.destroy(it)
            scene.removeEntity(it)
            EntityManager.get().destroy(it)
        }
        chunk.villageMesh?.destroy(engine)
    }

    fun destroy() {
        for (c in chunks.values.toList()) destroyChunk(c)
        chunks.clear()
        pending.clear()
        if (waterEntity != 0) {
            renderables.destroy(waterEntity)
            transforms.destroy(waterEntity)
            scene.removeEntity(waterEntity)
            EntityManager.get().destroy(waterEntity)
            waterEntity = 0
            waterTransform = 0
        }
        waterMesh?.destroy(engine)
        waterMesh = null
    }

    fun terrainHeight(x: Float, z: Float): Float = field.height(x, z)
}