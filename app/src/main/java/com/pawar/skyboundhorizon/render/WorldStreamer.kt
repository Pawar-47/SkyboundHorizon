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
 * Streams the world in square chunks around the player with three LOD rings, merged nature
 * geometry (no per-tree draw calls) and a single distant water plane.
 *
 * Every chunk's ground is one mesh: the region tint and the bare rock or snow colour ride the
 * vertex colour (see terrain.mat), each chunk edge carries a skirt so the seams between LOD
 * rings never open, and the haze in the materials is what dissolves the outer ring into the
 * sky. One chunk is built per frame, nearest first, so the frame budget stays flat.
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

    // KayKit Forest Nature Pack: every variant is a real model with its own silhouette, height
    // and proportions, so the wood is a mixed forest rather than one tree repeated.
    private val trees = ArrayList<ObjModel>()
    private val bushes = ArrayList<ObjModel>()
    private val rocks = ArrayList<ObjModel>()
    private val grasses = ArrayList<ObjModel>()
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

    /** The grass clumps, for the near-field grass field. */
    val grassModels: List<ObjModel> get() = grasses

    init {
        for (name in TREE_FILES) loadProp(name)?.let { trees.add(it) }
        for (name in BUSH_FILES) loadProp(name)?.let { bushes.add(it) }
        for (name in ROCK_FILES) loadProp(name)?.let { rocks.add(it) }
        for (name in GRASS_FILES) loadProp(name)?.let { grasses.add(it) }
        com.pawar.skyboundhorizon.Diag.log(
            "nature: ${trees.size} trees ${bushes.size} bushes ${rocks.size} rocks ${grasses.size} grass"
        )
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
        null
    }

    private fun loadVillage(name: String): ObjModel? =
        GltfLoader.open(assets, "village/$name.gltf")

    companion object {
        const val CHUNK = 192.0f

        /**
         * Five rings: 960 m of real ground around the bird, down to 12 cells a chunk in the
         * outer ring. The materials' haze is all but total by then, so the last ring is already
         * the sky's own horizon colour instead of an edge to see.
         */
        const val RADIUS = 5
        const val SEA_LEVEL = 0.0f
        /** Above this the ground turns to snow; below it is grass, litter or bare stone. */
        const val SNOW_LINE = 152.0f
        /** Above this the wood stops climbing. */
        const val TREE_LINE = 118.0f
        private const val RES_LOD0 = 48
        private const val RES_LOD1 = 24
        private const val RES_LOD2 = 12
        /** How far a chunk's edge skirt drops, closing the seams between LOD rings. */
        private const val SKIRT = 18.0f
        private const val WATER_EXTENT = 6000.0f

        private val TREE_FILES = arrayOf(
            "Tree_1_A_Color1.obj", "Tree_1_B_Color1.obj", "Tree_1_C_Color1.obj",
            "Tree_2_A_Color1.obj", "Tree_2_B_Color1.obj", "Tree_2_C_Color1.obj",
            "Tree_2_D_Color1.obj", "Tree_2_E_Color1.obj",
            "Tree_3_A_Color1.obj", "Tree_3_B_Color1.obj", "Tree_3_C_Color1.obj",
            "Tree_4_A_Color1.obj", "Tree_4_B_Color1.obj", "Tree_4_C_Color1.obj",
            "Tree_Bare_1_A_Color1.obj", "Tree_Bare_2_B_Color1.obj",
        )
        private val BUSH_FILES = arrayOf(
            "Bush_1_A_Color1.obj", "Bush_1_C_Color1.obj", "Bush_2_B_Color1.obj",
            "Bush_2_E_Color1.obj", "Bush_3_A_Color1.obj", "Bush_4_B_Color1.obj",
            "Bush_4_D_Color1.obj",
        )
        private val ROCK_FILES = arrayOf(
            "Rock_1_A_Color1.obj", "Rock_1_J_Color1.obj", "Rock_2_C_Color1.obj",
            "Rock_2_E_Color1.obj", "Rock_3_G_Color1.obj", "Rock_3_K_Color1.obj",
        )
        private val GRASS_FILES = arrayOf(
            "Grass_1_A_Singlesided_Color1.obj", "Grass_2_A_Singlesided_Color1.obj",
            "Grass_1_B_Singlesided_Color1.obj", "Grass_2_B_Singlesided_Color1.obj",
            "Grass_1_C_Singlesided_Color1.obj", "Grass_2_C_Singlesided_Color1.obj",
        )

        // the vertex colour's alpha marks bare ground: rock on a steep face or snow up high
        private const val ROCK_R = 0.47f
        private const val ROCK_G = 0.455f
        private const val ROCK_B = 0.43f
        private const val SNOW_R = 0.94f
        private const val SNOW_G = 0.96f
        private const val SNOW_B = 0.99f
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
        val propsEntity: Int?,
        val propsTransform: Int?,
        val propsMesh: UploadedMesh?,
        val villageEntity: Int?,
        val villageTransform: Int?,
        val villageMesh: UploadedMesh?,
    )

    private class Pending(val cx: Int, val cz: Int, val lod: Int, val dist: Float)

    private val chunks = HashMap<Int, Chunk>()
    private val pending = ArrayList<Pending>(160)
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

    /** Ring 0-1 is the ground you fly over, ring 2-3 the mid distance, 4-5 the haze. */
    private fun lodForRing(ring: Int): Int = when {
        ring <= 1 -> 0
        ring <= 3 -> 1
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
                val d = dx * dx + dz * dz
                if (d > RADIUS * RADIUS + RADIUS) continue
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
        val tintVariation = 0.94f + 0.12f * Noise.fbm(ox * 0.01f, oz * 0.01f, 77, 2)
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
                // treeline gives way to snow with altitude: one landscape reads as meadow,
                // then wood, then range without any region ever switching on.
                val rock = ((slope - 0.12f) * 3.4f).coerceIn(0f, 1f)
                val snow = ((h - SNOW_LINE + 14f * Noise.fbm(x * 0.02f, z * 0.02f, 613, 2) - 7f) / 26f)
                    .coerceIn(0f, 1f)
                val bare = max(rock, snow)
                // the region tint of the ground (the meadow's green, the wood's shade, the
                // range's cool light) or, where it is bare, the rock or snow colour itself:
                // the texture only adds its detail on top (see terrain.mat)
                val tr = tints[gi * 3] * tintVariation
                val tg = tints[gi * 3 + 1] * tintVariation
                val tb = tints[gi * 3 + 2] * tintVariation
                val r = tr + ((ROCK_R + (SNOW_R - ROCK_R) * snow) - tr) * bare
                val g = tg + ((ROCK_G + (SNOW_G - ROCK_G) * snow) - tg) * bare
                val b = tb + ((ROCK_B + (SNOW_B - ROCK_B) * snow) - tb) * bare

                mesh.vertex(
                    x, h, z, nx, ny, nz,
                    1f, 0f, 0f,
                    x * 0.0625f, z * 0.0625f,
                    r, g, b, bare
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
        addSkirts(mesh, heights, gn, ox, oz, res, step)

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

        // The near and mid chunks carry the real nature kit; only the far ring, already deep
        // in the haze, draws the cheap canopy cards.
        if (lod <= 1 && (trees.isNotEmpty() || bushes.isNotEmpty() || rocks.isNotEmpty())) {
            val props = buildProps(ox, oz, lod)
            val forestMat = mats.forest
            if (props != null && props.vertexCount > 0 && forestMat != null) {
                val e = EntityManager.get().create()
                val t = transforms.create(e)
                transforms.setTransform(t, Geo.mat4Identity())
                val m = props.upload(engine)
                Geo.createRenderable(engine, renderables, e, m, forestMat, castShadows = lod == 0)
                scene.addEntity(e)
                floraEntity = e
                floraTransform = t
                floraMesh = m
            }
        } else if (lod >= 2 && mats.biomeCanopy[biome] != null && mats.bark != null) {
            val flora = buildFlora(ox, oz, res, lod, heights, gn)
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
                    Geo.createRenderable(engine, renderables, e, m, mats.bark!!, castShadows = false)
                    scene.addEntity(e)
                    if (floraEntity == null) {
                        floraEntity = e
                        floraTransform = t
                        floraMesh = m
                    } else {
                        // the canopy owns the chunk's flora slot; the trunks ride with it
                        floraExtras[key(cx, cz)] = e
                    }
                }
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
            null, null, null,
            villageEntity, villageTransform, villageMesh
        )
    }

    /** The extra trunk entity of a far chunk's canopy cards, reclaimed with its chunk. */
    private val floraExtras = HashMap<Int, Int>()

    /**
     * Drops a skirt of dark earth from every edge of the chunk: a chunk edge is shared with
     * its neighbours, and a lower LOD ring samples that edge at a different resolution, so
     * without the skirt a thin crack of sky opens along every seam between the rings.
     */
    private fun addSkirts(
        mesh: MeshData, heights: FloatArray, gn: Int,
        ox: Float, oz: Float, res: Int, step: Float,
    ) {
        val span = res * step
        for (i in 0..res) {
            val x = ox + i * step
            val x1 = x + step
            if (i < res) {
                pillar(mesh, x, heights[gn + (i + 1)], oz, x1, heights[gn + (i + 2)], oz)
                pillar(
                    mesh, x, heights[(res + 1) * gn + (i + 1)], oz + span,
                    x1, heights[(res + 1) * gn + (i + 2)], oz + span
                )
            }
            val z = oz + i * step
            val z1 = z + step
            if (i < res) {
                pillar(mesh, ox, heights[(i + 1) * gn + 1], z, ox, heights[(i + 2) * gn + 1], z1)
                pillar(
                    mesh, ox + span, heights[(i + 1) * gn + (res + 1)], z,
                    ox + span, heights[(i + 2) * gn + (res + 1)], z1
                )
            }
        }
    }

    /** A skirt strip from the ground edge down SKIRT metres, in dark earth. */
    private fun pillar(
        mesh: MeshData,
        x0: Float, h0: Float, z0: Float,
        x1: Float, h1: Float, z1: Float,
    ) {
        val p0 = floatArrayOf(x0, h0, z0)
        val p1 = floatArrayOf(x1, h1, z1)
        val p2 = floatArrayOf(x1, h1 - SKIRT, z1)
        val p3 = floatArrayOf(x0, h0 - SKIRT, z0)
        Geo.card(mesh, p0, p1, p2, p3, 1f, 1f, 0.33f, 0.34f, 0.31f)
        Geo.card(mesh, p1, p0, p3, p2, 1f, 1f, 0.31f, 0.32f, 0.29f)
    }

    private class Flora(val canopy: MeshData, val trunks: MeshData)

    /**
     * Far canopy cards: a few crossed cards per stand of trees in the region tint. Only used
     * where the haze already hides the silhouette, so the cards read as the distant wood and
     * the range and the real nature kit is not spent on the outer ring.
     */
    private fun buildFlora(ox: Float, oz: Float, res: Int, lod: Int, heights: FloatArray, gn: Int): Flora? {
        val biomeWeights = FloatArray(Biome.COUNT)
        field.weights(ox + CHUNK * 0.5f, oz + CHUNK * 0.5f, biomeWeights)
        var density = 0f
        for (i in 0 until Biome.COUNT) density += biomeWeights[i] * Biome.all[i].treeDensity
        if (density < 0.03f) return null

        val canopy = MeshData(1024)
        val trunks = MeshData(256)
        val cells = 4
        val cellSize = CHUNK / cells

        for (cz in 0 until cells) {
            for (cx in 0 until cells) {
                val sx = cx + (ox / cellSize).toInt()
                val sz = cz + (oz / cellSize).toInt()
                val hx = Noise.rand(sx, sz, 991)
                val hz = Noise.rand(sx, sz, 997)
                val pick = Noise.rand(sx * 3 + 1, sz * 5 + 2, 1993)
                val lx = ox + (cx + 0.15f + 0.7f * hx) * cellSize
                val lz = oz + (cz + 0.15f + 0.7f * hz) * cellSize

                field.sample(lx, lz, sample)
                val ground = sample[0]
                if (ground < SEA_LEVEL + 1.2f || ground > TREE_LINE) continue
                field.weights(lx, lz, biomeWeights)
                var localDensity = 0f
                var tintR = 0f
                var tintG = 0f
                var tintB = 0f
                for (i in 0 until Biome.COUNT) {
                    val w = biomeWeights[i]
                    localDensity += w * Biome.all[i].treeDensity
                    tintR += w * Biome.all[i].tintR
                    tintG += w * Biome.all[i].tintG
                    tintB += w * Biome.all[i].tintB
                }
                if (pick > localDensity) continue

                field.normal(lx, lz, normal)
                if (normal[1] < 0.80f) continue

                val size = 0.85f + 0.65f * Noise.rand(sx * 7 + 11, sz * 13 + 5, 4409)
                val trunkH = 4.6f * size
                val radius = 0.30f + 0.16f * size
                val shade = 0.86f + 0.24f * Noise.rand(sx + 3, sz + 9, 881)
                val cr = tintR * shade
                val cg = tintG * shade
                val cb = tintB * shade

                addTrunk(trunks, lx, ground, lz, trunkH, radius, cr * 0.85f, cg * 0.80f, cb * 0.78f)
                addCanopy(canopy, lx, ground + trunkH, lz, size, cr, cg, cb, 2)
            }
        }
        return if (canopy.vertexCount > 0 || trunks.vertexCount > 0) Flora(canopy, trunks) else null
    }

    private val villageWeights = FloatArray(Biome.COUNT)

    /**
     * A small farm camp of real Medieval Village pieces (crates, a wagon, stone piles, a fence
     * run, a vine and a chimney) in a meadow or forest clearing. One camp per few chunks, so
     * the valley keeps a few landmarks instead of a village on every hill.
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
                piece(mesh, wall, bx - half, by + 0.15f, bz, 3.0f, 1.5707964f, 0.86f, 0.84f, 0.78f)
                piece(mesh, wall, bx + half, by + 0.15f, bz, 3.0f, -1.5707964f, 0.86f, 0.84f, 0.78f)
                val side = villageWindowWall ?: wall
                piece(mesh, side, bx, by + 0.15f, bz - half, 3.0f, 0f, 0.86f, 0.84f, 0.78f)
                val front = villageDoorWall ?: wall
                piece(mesh, front, bx, by + 0.15f, bz + half, 3.0f, 3.1415927f, 0.86f, 0.84f, 0.78f)
                villageDoor?.let {
                    piece(mesh, it, bx, by + 0.15f, bz + half - 0.05f, 2.2f, 3.1415927f, 0.42f, 0.30f, 0.22f)
                }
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
     * Real KayKit nature geometry for the near and mid chunks, merged into one mesh per chunk
     * so a whole wood is a single draw call.
     *
     * The mix follows the region: the wood is trees and undergrowth of every species the kit
     * carries, each one a different model at its own height, turn and green (from deep blue
     * green to sunlit olive, with the odd golden tree), the meadow is scattered groves and
     * boulders with the odd standing tree, and the range has only boulders and scree,
     * thinning out above the treeline, which is a real line of altitude.
     */
    private fun buildProps(ox: Float, oz: Float, lod: Int): MeshData? {
        if (trees.isEmpty() && bushes.isEmpty() && rocks.isEmpty()) return null
        val mesh = MeshData(8192)
        // ring 0-1 samples the ground at 24 m cells, ring 2-3 at 48 m, so the mid distance
        // carries fewer, larger stands instead of the same density as underfoot
        val cells = if (lod == 0) 8 else 4
        val cellSize = CHUNK / cells
        val biomeWeights = FloatArray(Biome.COUNT)
        var placed = 0

        for (cz in 0 until cells) {
            for (cx in 0 until cells) {
                val cellX = (ox / cellSize).toInt()
                val cellZ = (oz / cellSize).toInt()
                val seedX = cx + cellX * 7
                val seedZ = cz + cellZ * 11
                val hx = Noise.rand(seedX, seedZ, 3301)
                val hz = Noise.rand(seedX, seedZ, 3307)
                val pick = Noise.rand(seedX * 3 + 1, seedZ * 5 + 2, 4513)
                val lx = ox + (cx + 0.18f + 0.64f * hx) * cellSize
                val lz = oz + (cz + 0.18f + 0.64f * hz) * cellSize

                field.sample(lx, lz, sample)
                val ground = sample[0]
                if (ground < SEA_LEVEL + 1.2f || ground > TREE_LINE + 30f) continue
                field.normal(lx, lz, normal)
                if (normal[1] < 0.78f) continue
                field.weights(lx, lz, biomeWeights)

                val wood = biomeWeights[Biome.FOREST.ordinal]
                val meadow = biomeWeights[Biome.MEADOW.ordinal]
                val alpine = biomeWeights[Biome.MOUNTAIN.ordinal]
                // the wood runs out with altitude, so the treeline is a real line
                val thin = ((TREE_LINE - ground) / 40f).coerceIn(0f, 1f)
                val density = if (lod == 0) {
                    wood * thin * 0.85f + meadow * 0.22f + alpine * 0.05f
                } else {
                    wood * thin * 0.55f + meadow * 0.10f + alpine * 0.03f
                }
                if (pick > density) continue

                val rot = Noise.rand(seedX, seedZ, 9901) * 6.2831855f
                val size = 0.80f + 0.5f * Noise.rand(seedX, seedZ, 6607)
                val kindRand = Noise.rand(seedX, seedZ, 8821)
                // under the crowns the wood is mostly tree; the open meadow is mostly rock,
                // bush and the odd standing tree; the range (above the treeline) is bare
                val treeShare = (0.58f + 0.30f * wood * thin + 0.10f * meadow - 0.26f * alpine)
                    .coerceIn(0f, 1f)
                placed++
                when {
                    kindRand < treeShare && trees.isNotEmpty() -> {
                        val model = pickModel(trees, seedX, seedZ, 5011)
                        val height = (model.maxY - model.minY).coerceAtLeast(0.5f)
                        // a wide spread of heights: young trees, full crowns and old giants
                        val target = if (lod == 0) {
                            4.6f + 7.4f * Noise.rand(seedX, seedZ, 7717)
                        } else {
                            6.5f + 8.5f * Noise.rand(seedX, seedZ, 7717)
                        }
                        val scale = (target * (0.85f + 0.30f * size) / height).coerceIn(0.55f, 3.4f)
                        val tint = leafColour(seedX, seedZ)
                        ObjLoader.append(mesh, model, lx, ground, lz, scale, rot, tint[0], tint[1], tint[2])
                    }
                    kindRand < treeShare + 0.16f && bushes.isNotEmpty() -> {
                        if (lod > 0) continue
                        val model = pickModel(bushes, seedX, seedZ, 5023)
                        val height = (model.maxY - model.minY).coerceAtLeast(0.3f)
                        val scale = ((1.1f + 1.5f * size) / height).coerceIn(0.6f, 4.0f)
                        val tint = leafColour(seedX, seedZ)
                        ObjLoader.append(
                            mesh, model, lx, ground, lz, scale, rot,
                            tint[0] * 0.74f, tint[1] * 0.82f, tint[2] * 0.70f
                        )
                    }
                    rocks.isNotEmpty() -> {
                        val model = pickModel(rocks, seedX, seedZ, 5039)
                        val height = (model.maxY - model.minY).coerceAtLeast(0.3f)
                        val big = 0.9f + 2.6f * size + (if (alpine > 0.3f) 1.6f * size else 0f)
                        val scale = (big / height).coerceIn(0.4f, 5.0f)
                        val shade = 0.92f + 0.16f * Noise.rand(seedX, seedZ, 4259)
                        ObjLoader.append(
                            mesh, model, lx, ground - 0.25f * scale, lz, scale, rot,
                            shade * 0.97f, shade * 0.98f, shade * 1.02f
                        )
                    }
                }
            }
        }
        lastPropsPlaced = placed
        return if (mesh.isEmpty) null else mesh
    }

    /** One model out of the kit for this spot, so neighbours are different species. */
    private fun pickModel(list: List<ObjModel>, seedX: Int, seedZ: Int, seed: Int): ObjModel {
        val r = Noise.rand(seedX, seedZ, seed)
        val i = (r * list.size).toInt().coerceIn(0, list.size - 1)
        return list[i]
    }

    /**
     * The green of one tree or bush: a gentle spread from cool blue green through the summer
     * leaf to a sunlit olive, with the odd golden tree, so no two stands match and the wood
     * never reads as one flat colour.
     */
    private fun leafColour(seedX: Int, seedZ: Int): FloatArray {
        val shade = 0.80f + 0.34f * Noise.rand(seedX, seedZ, 4243)
        val gold = Noise.rand(seedX, seedZ, 4261) < 0.06f
        if (gold) {
            val t = 0.55f + 0.45f * Noise.rand(seedX, seedZ, 4271)
            return floatArrayOf(
                shade * (1.00f + 0.24f * t),
                shade * (1.00f + 0.02f * t),
                shade * (0.86f - 0.24f * t),
            )
        }
        val r = 0.84f + 0.20f * Noise.rand(seedX, seedZ, 4283)
        val g = 0.92f + 0.14f * Noise.rand(seedX, seedZ, 4289)
        val b = 0.78f + 0.22f * Noise.rand(seedX, seedZ, 4297)
        return floatArrayOf(shade * r, shade * g, shade * b)
    }

    /** How many props the last chunk placed, for the diagnostic line. */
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

    // --------------------------------------------------------------- water

    private fun ensureWater(px: Float, pz: Float) {
        val material = mats.water
        if (material == null) return
        if (waterEntity == 0) {
            val mesh = MeshData(16)
            val extent = WATER_EXTENT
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
        val k = key(chunk.cx, chunk.cz)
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
        floraExtras.remove(k)?.let {
            renderables.destroy(it)
            transforms.destroy(it)
            scene.removeEntity(it)
            EntityManager.get().destroy(it)
        }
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
        floraExtras.clear()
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
