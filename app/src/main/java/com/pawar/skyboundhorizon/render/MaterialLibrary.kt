package com.pawar.skyboundhorizon.render

import android.content.res.AssetManager
import android.util.Log
import com.google.android.filament.Engine
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import com.pawar.skyboundhorizon.Diag
import com.pawar.skyboundhorizon.world.Biome
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.floor
import kotlin.math.log2

/**
 * Owns every Filament material and the baked PBR texture sets.
 *
 * Baking runs on a worker thread (7 biomes x terrain + canopy, plus bark, plumage and water);
 * the render thread drains one finished set per frame and uploads it, so the title screen keeps
 * animating while the world's materials come online.
 */
class MaterialLibrary(private val engine: Engine, private val assets: AssetManager) {

    companion object {
        private const val TAG = "Skybound/Materials"
        private const val KIND_BIOME = 0
        private const val KIND_BARK = 7
        private const val KIND_PLUMAGE = 8
        private const val KIND_WATER = 9
        private const val KIND_HD_GROUND = 10
        private const val KIND_HD_GRASS = 11
        private const val KIND_HD_ROCK = 12
        // plumage + 3 real sets + bark + water + 7 biomes
        private val TOTAL_JOBS = Biome.COUNT + 6

        // Bake sizes: tiled world materials repeat many times, so 256 is plenty and keeps
        // first-launch time down (512 terrain took far too long on a mid-range device).
        private const val TERRAIN_SIZE = 256
        private const val CANOPY_SIZE = 128
        private const val BARK_SIZE = 128
        private const val PLUMAGE_SIZE = 256
        private const val WATER_SIZE = 128
    }

    private class BakeResult(val kind: Int, val terrain: BakedMaps?, val canopy: BakedMaps?)

    private val results = ConcurrentLinkedQueue<BakeResult>()
    private val held = ArrayList<BakeResult>()
    private val hdResults = arrayOfNulls<BakeResult>(BiomeSets.COUNT)
    private var hdGroundSettled = false
    private val completed = AtomicInteger(0)
    private var worker: Thread? = null
    private var workers: List<Thread> = emptyList()
    @Volatile private var cancelled = false

    /** Which real sets were not in the APK; only those regions need a baked fallback. */
    private val hdFailed = BooleanArray(BiomeSets.COUNT)

    /** Opens once all three real sets have been read, so a fallback never races them. */
    private val hdRead = java.util.concurrent.CountDownLatch(BiomeSets.COUNT)

    private var terrainMaterial: Material? = null
    private var natureMaterial: Material? = null
    private var foliageMaterial: Material? = null
    private var crystalMaterial: Material? = null
    private var waterMaterial: Material? = null
    private var birdMaterial: Material? = null
    private var villageMaterial: Material? = null
    private val gateInstances = ArrayList<MaterialInstance>(64)
    private var plumageTextures: Array<Texture>? = null
    private var flatNormal: Texture? = null
    private var matteRough: Texture? = null

    val biomeTerrain = arrayOfNulls<MaterialInstance>(Biome.COUNT)
    val biomeCanopy = arrayOfNulls<MaterialInstance>(Biome.COUNT)
    var bark: MaterialInstance? = null
        private set
    var plumage: MaterialInstance? = null
        private set
    var crystal: MaterialInstance? = null
        private set
    var village: MaterialInstance? = null
        private set
    var water: MaterialInstance? = null
        private set
    var forest: MaterialInstance? = null
        private set

    private val textures = ArrayList<Texture>(32)
    private val instances = ArrayList<MaterialInstance>(24)

    private val sampler = TextureSampler(
        TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR,
        TextureSampler.MagFilter.LINEAR,
        TextureSampler.WrapMode.REPEAT
    ).also { it.setAnisotropy(4f) }

    val progress: Float get() = completed.get().coerceAtMost(TOTAL_JOBS).toFloat() / TOTAL_JOBS.toFloat()
    val ready: Boolean get() = completed.get() >= TOTAL_JOBS

    /** True once the bird can be drawn; the title screen waits only for this, not for the world. */
    val birdReady: Boolean get() = plumage != null

    fun load() {
        terrainMaterial = loadMaterial("terrain")
        natureMaterial = loadMaterial("nature") ?: terrainMaterial
        foliageMaterial = loadMaterial("foliage")
        crystalMaterial = loadMaterial("crystal")
        waterMaterial = loadMaterial("water")
        birdMaterial = loadMaterial("bird")
        villageMaterial = loadMaterial("village")
        // The forest kit carries its atlas and nothing else, so a flat normal and a matte
        // roughness stand in for the maps it has no texture for. A sampler parameter that is
        // never set is not neutral: the unit stays unbound (undefined under Vulkan) and GLES
        // samples it black, which turned every tree, bush, rock and blade of grass into a mirror
        // with a backwards normal instead of bark and leaves.
        flatNormal = uploadBytes(
            byteArrayOf(128.toByte(), 128.toByte(), 255.toByte(), 255.toByte()), 1, 1, false
        )
        matteRough = uploadBytes(
            byteArrayOf(230.toByte(), 230.toByte(), 230.toByte(), 255.toByte()), 1, 1, false
        )
        loadForestKit()

        crystalMaterial?.let {
            val mi = it.createInstance()
            mi.setParameter("coreColor", 3.4f, 2.6f, 1.1f)
            mi.setParameter("edgeColor", 0.55f, 1.15f, 2.10f)
            mi.setParameter("pulse", 0.0f)
            mi.setParameter("alpha", 0.92f)
            crystal = mi
            instances.add(mi)
        }
        // the village pieces are vertex-coloured: no textures, no fog pushed every frame
        villageMaterial?.let {
            val mi = it.createInstance()
            village = mi
            instances.add(mi)
        }
    }

    private fun loadMaterial(name: String): Material? {
        return try {
            val bytes = assets.open("materials/$name.filamat").use { it.readBytes() }
            val buffer = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
            buffer.put(bytes)
            buffer.flip()
            Material.Builder().payload(buffer, bytes.size).build(engine)
        } catch (t: Throwable) {
            Log.e(TAG, "Could not load material '$name'", t)
            null
        }
    }

    fun startBaking() {
        if (worker != null) return
        val startedAt = System.currentTimeMillis()
        // The world's sets are independent, so they bake across the phone's cores instead of
        // one after another; the bird's plumage goes first on its own thread so the title
        // screen appears while the slower world sets are still baking.
        val jobs = Biome.COUNT + 5
        val next = AtomicInteger(0)
        // At least two workers even on a dual-core device: plumage on one thread and the
        // real HD sets on the other, so the world is never baked one set at a time.
        val parallelism = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 4)
        val threads = ArrayList<Thread>(parallelism)
        for (index in 0 until parallelism) {
            val t = Thread({
                try {
                    if (index == 0 && !cancelled) {
                        results.add(BakeResult(KIND_PLUMAGE, TextureBaker.plumage(PLUMAGE_SIZE), null))
                        completed.incrementAndGet()
                        Diag.log("bake plumage ${elapsed(startedAt)}ms")
                    }
                    while (!cancelled) {
                        val job = next.getAndIncrement()
                        if (job >= jobs) break
                        when {
                            job < BiomeSets.COUNT -> {
                                // The real 2K sets shipped by CI (1024 px ground, 512 px grass
                                // and rock) are decoded first, so every biome wears its set.
                                val name = BiomeSets.name(job)
                                val hd = loadHdSet(name)
                                val kind = KIND_HD_GROUND + job
                                if (hd == null) hdFailed[job] = true
                                results.add(BakeResult(kind, hd, null))
                                completed.incrementAndGet()
                                hdRead.countDown()
                                Diag.log(
                                    "bake $name ${if (hd != null) "hd ${hd.size}px" else "baked"} " +
                                        "${elapsed(startedAt)}ms"
                                )
                            }
                            job == 3 -> {
                                val hd = loadHdSet("bark")
                                val maps = hd ?: TextureBaker.bark(BARK_SIZE)
                                results.add(BakeResult(KIND_BARK, maps, null))
                                completed.incrementAndGet()
                                Diag.log("bake bark ${if (hd != null) "hd ${hd.size}px" else "baked"} ${elapsed(startedAt)}ms")
                            }
                            job < Biome.COUNT + 4 -> {
                                val biomeIndex = job - 4
                                val biome = Biome.all[biomeIndex]
                                // These sets are the fallback for a missing real set. Baking one
                                // while the real set is in the APK was 30 seconds of the most
                                // expensive work in the game for a texture nothing would wear.
                                awaitHdSets()
                                if (hdFailed[BiomeSets.of(biome)]) {
                                    val terrain = TextureBaker.terrain(biome, TERRAIN_SIZE)
                                    val canopy = TextureBaker.canopy(biome, CANOPY_SIZE)
                                    results.add(BakeResult(KIND_BIOME + biomeIndex, terrain, canopy))
                                    Diag.log("bake ${biomeIndex + 4}/$TOTAL_JOBS ${biome.name.lowercase()} ${elapsed(startedAt)}ms")
                                } else {
                                    Diag.log("bake ${biomeIndex + 4}/$TOTAL_JOBS ${biome.name.lowercase()} wears the real set")
                                }
                                completed.incrementAndGet()
                            }
                            else -> {
                                results.add(BakeResult(KIND_WATER, TextureBaker.waterNormal(WATER_SIZE), null))
                                completed.incrementAndGet()
                                Diag.log("bake done ${elapsed(startedAt)}ms")
                            }
                        }
                    }
                } catch (t: Throwable) {
                    // A silent failure here would leave the loading screen up forever.
                    Log.e(TAG, "Texture baking failed", t)
                    Diag.fail("bake", t)
                    // Release the workers that are waiting on the real sets, and finish the
                    // counter, so the failure shows as an error instead of a stall.
                    while (hdRead.count > 0) hdRead.countDown()
                    completed.set(TOTAL_JOBS)
                }
            }, "skybound-baker-$index").apply {
                priority = Thread.NORM_PRIORITY - 1
                start()
            }
            threads.add(t)
        }
        workers = threads
        worker = threads[0]
    }

    private fun elapsed(since: Long): Long = System.currentTimeMillis() - since

    /**
     * Waits for the three real sets to be read, and keeps waiting across an interrupt from a
     * teardown so the worker's own interrupt is not reported as a failed bake.
     */
    private fun awaitHdSets() {
        while (true) {
            try {
                hdRead.await()
                return
            } catch (e: InterruptedException) {
                if (cancelled) return
            }
        }
    }

    /** Uploads at most one finished bake set. Returns true when work was done. */
    fun pump(): Boolean {
        if (held.isNotEmpty()) {
            applyResult(held.removeAt(0))
            return true
        }
        val result = results.poll() ?: return false
        val hdIndex = when (result.kind) {
            KIND_HD_GROUND -> BiomeSets.GROUND
            KIND_HD_GRASS -> BiomeSets.GRASS
            KIND_HD_ROCK -> BiomeSets.ROCK
            else -> -1
        }
        if (hdIndex >= 0) {
            // Hold the three real sets until all arrived, then dress the biomes in a fixed
            // order (ground, grass, rock) so no biome is built twice.
            hdResults[hdIndex] = result
            if (hdResults[0] != null && hdResults[1] != null && hdResults[2] != null) {
                for (i in 0 until BiomeSets.COUNT) hdResults[i]?.let { applyResult(it) }
                hdGroundSettled = true
            }
            return true
        }
        // The world sets wait for the real sets (or their failure), so every biome either
        // wears the real PBR set or the baked fallback, never a mix of the two.
        if (!hdGroundSettled && result.kind != KIND_PLUMAGE) {
            held.add(result)
            return true
        }
        applyResult(result)
        return true
    }

    private fun applyResult(result: BakeResult) {
        when {
            result.kind == KIND_HD_GROUND || result.kind == KIND_HD_GRASS || result.kind == KIND_HD_ROCK -> {
                val maps = result.terrain ?: return
                val base = terrainMaterial ?: return
                val which = result.kind - KIND_HD_GROUND
                val albedo = upload(maps, 0)
                val normal = upload(maps, 1)
                val rough = upload(maps, 2)
                var applied = 0
                for (i in 0 until Biome.COUNT) {
                    if (BiomeSets.of(Biome.all[i]) != which) continue
                    val mi = base.createInstance()
                    mi.setParameter("albedo", albedo, sampler)
                    mi.setParameter("normalMap", normal, sampler)
                    mi.setParameter("roughnessMap", rough, sampler)
                    mi.setParameter("tiling", 1.0f)
                    mi.setParameter("roughnessScale", 1.0f)
                    mi.setParameter("metallic", 0.0f)
                    mi.setParameter("reflectance", 0.5f)
                    mi.setParameter("normalStrength", 1.0f)
                    // neutral: the real set already has its own colour (the grass is green, the
                    // rock is grey); the region tint comes from the vertex colour alone, so the
                    // ground is not tinted twice and never turns amber
                    mi.setParameter("tint", 1.0f, 1.0f, 1.0f)
                    mi.setParameter("fogColor", SkyModel.defaultHorizon[0], SkyModel.defaultHorizon[1], SkyModel.defaultHorizon[2])
                    mi.setParameter("cameraPos", 0.0f, 0.0f, 0.0f)
                    mi.setParameter("fogDensity", 0.0019f)
                    biomeTerrain[i] = mi
                    instances.add(mi)
                    applied++
                }
                Diag.log("hd ${BiomeSets.name(which)} ${maps.size}px on $applied skies")
            }

            result.kind < Biome.COUNT -> {
                val biome = Biome.all[result.kind]
                val foliageBase = foliageMaterial ?: return
                if (biomeTerrain[result.kind] == null) {
                    val terrain = result.terrain ?: return
                    val base = terrainMaterial ?: return
                    val mi = base.createInstance()
                    val albedo = upload(terrain, 0)
                    val normal = upload(terrain, 1)
                    val rough = upload(terrain, 2)
                    mi.setParameter("albedo", albedo, sampler)
                    mi.setParameter("normalMap", normal, sampler)
                    mi.setParameter("roughnessMap", rough, sampler)
                    mi.setParameter("tiling", 1.0f)
                    mi.setParameter("roughnessScale", 1.0f)
                    mi.setParameter("metallic", 0.0f)
                    mi.setParameter("reflectance", 0.5f)
                    mi.setParameter("normalStrength", 1.0f)
                    mi.setParameter("tint", 1.0f, 1.0f, 1.0f)
                    mi.setParameter("fogColor", SkyModel.defaultHorizon[0], SkyModel.defaultHorizon[1], SkyModel.defaultHorizon[2])
                    mi.setParameter("cameraPos", 0.0f, 0.0f, 0.0f)
                    mi.setParameter("fogDensity", 0.0019f)
                    biomeTerrain[result.kind] = mi
                    instances.add(mi)
                }

                val canopy = result.canopy ?: return
                val ci = foliageBase.createInstance()
                val cAlbedo = upload(canopy, 0)
                val cNormal = upload(canopy, 1)
                val cRough = upload(canopy, 2)
                ci.setParameter("albedo", cAlbedo, sampler)
                ci.setParameter("normalMap", cNormal, sampler)
                ci.setParameter("roughnessMap", cRough, sampler)
                ci.setParameter("tiling", 1.0f)
                ci.setParameter("roughnessScale", 1.0f)
                ci.setParameter("reflectance", 0.35f)
                ci.setParameter("normalStrength", 0.8f)
                // neutral: the leaf colour is on the vertices, so a canopy is its region's green
                ci.setParameter("tint", 1.0f, 1.0f, 1.0f)
                ci.setParameter("fogColor", SkyModel.defaultHorizon[0], SkyModel.defaultHorizon[1], SkyModel.defaultHorizon[2])
                ci.setParameter("cameraPos", 0.0f, 0.0f, 0.0f)
                ci.setParameter("fogDensity", 0.0019f)
                biomeCanopy[result.kind] = ci
                instances.add(ci)
            }

            result.kind == KIND_BARK -> {
                val maps = result.terrain ?: return
                val base = terrainMaterial ?: return
                val mi = base.createInstance()
                mi.setParameter("albedo", upload(maps, 0), sampler)
                mi.setParameter("normalMap", upload(maps, 1), sampler)
                mi.setParameter("roughnessMap", upload(maps, 2), sampler)
                mi.setParameter("tiling", 1.0f)
                mi.setParameter("roughnessScale", 1.0f)
                mi.setParameter("metallic", 0.0f)
                mi.setParameter("reflectance", 0.35f)
                mi.setParameter("normalStrength", 1.0f)
                mi.setParameter("tint", 1.0f, 1.0f, 1.0f)
                mi.setParameter("fogColor", SkyModel.defaultHorizon[0], SkyModel.defaultHorizon[1], SkyModel.defaultHorizon[2])
                mi.setParameter("cameraPos", 0.0f, 0.0f, 0.0f)
                mi.setParameter("fogDensity", 0.0019f)
                bark = mi
                instances.add(mi)
            }

            result.kind == KIND_PLUMAGE -> {
                val maps = result.terrain ?: return
                val base = birdMaterial ?: return
                val albedo = upload(maps, 0)
                val normal = upload(maps, 1)
                val rough = upload(maps, 2)
                plumageTextures = arrayOf(albedo, normal, rough)
                val mi = base.createInstance()
                mi.setParameter("albedo", albedo, sampler)
                mi.setParameter("normalMap", normal, sampler)
                mi.setParameter("roughnessMap", rough, sampler)
                mi.setParameter("tiling", 1.0f)
                mi.setParameter("roughnessScale", 1.0f)
                mi.setParameter("metallic", 0.0f)
                mi.setParameter("reflectance", 0.42f)
                mi.setParameter("normalStrength", 1.0f)
                mi.setParameter("tint", 1.0f, 1.0f, 1.0f)
                mi.setParameter("fogColor", SkyModel.defaultHorizon[0], SkyModel.defaultHorizon[1], SkyModel.defaultHorizon[2])
                mi.setParameter("cameraPos", 0.0f, 0.0f, 0.0f)
                mi.setParameter("fogDensity", 0.0f)
                plumage = mi
                instances.add(mi)
            }

            result.kind == KIND_WATER -> {
                val maps = result.terrain ?: return
                val base = waterMaterial ?: return
                val mi = base.createInstance()
                mi.setParameter("normalMap", upload(maps, 1), sampler)
                mi.setParameter("shallowColor", 0.14f, 0.44f, 0.46f)
                mi.setParameter("deepColor", 0.015f, 0.085f, 0.15f)
                mi.setParameter("fogColor", SkyModel.defaultHorizon[0], SkyModel.defaultHorizon[1], SkyModel.defaultHorizon[2])
                mi.setParameter("cameraPos", 0.0f, 0.0f, 0.0f)
                mi.setParameter("time", 0.0f)
                mi.setParameter("tiling", 0.22f)
                mi.setParameter("alpha", 0.94f)
                mi.setParameter("fogDensity", 0.0019f)
                water = mi
                instances.add(mi)
            }
        }
    }

    /** A tint per biome for the shared real ground set, keeping its luminance. */
    private fun paletteTint(biome: Biome): FloatArray {
        val ar = ((biome.paletteA shr 16) and 0xFF) / 255f
        val ag = ((biome.paletteA shr 8) and 0xFF) / 255f
        val ab = (biome.paletteA and 0xFF) / 255f
        val br = ((biome.paletteB shr 16) and 0xFF) / 255f
        val bg = ((biome.paletteB shr 8) and 0xFF) / 255f
        val bb = (biome.paletteB and 0xFF) / 255f
        val r = (ar + br) * 0.5f
        val g = (ag + bg) * 0.5f
        val b = (ab + bb) * 0.5f
        val m = maxOf(r, maxOf(g, b)).coerceAtLeast(1e-3f)
        return floatArrayOf(
            (r / m).coerceIn(0.55f, 1f),
            (g / m).coerceIn(0.55f, 1f),
            (b / m).coerceIn(0.55f, 1f)
        )
    }

    /**
     * Decodes one HD set shipped by CI (hd/<name>_albedo.png, _normal.png, _rough.png).
     * Runs on a bake worker, so the PNG decode never blocks the render thread; any missing
     * or mismatched file returns null and the baked procedural set stays in use.
     */
    private fun loadHdSet(name: String): BakedMaps? {
        val a = readPng("hd/${name}_albedo.png") ?: return null
        val n = readPng("hd/${name}_normal.png") ?: return null
        val r = readPng("hd/${name}_rough.png") ?: return null
        if (a.size != n.size || a.size != r.size) return null
        return BakedMaps(a.size, a.bytes, n.bytes, r.bytes)
    }

    private class Rgba(val size: Int, val bytes: ByteArray)

    private fun readPng(path: String): Rgba? {
        return try {
            // Decode at the file's own size into one ARGB_8888 bitmap: the CI already ships
            // the sets downscaled (1024² ground, 512² bark), so no extra scale pass is needed.
            val options = android.graphics.BitmapFactory.Options().apply {
                inScaled = false
                inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
            }
            val bitmap = android.graphics.BitmapFactory.decodeStream(assets.open(path), null, options) ?: return null
            val w = bitmap.width
            val h = bitmap.height
            if (w != h || w < 4 || w > 2048) {
                bitmap.recycle()
                return null
            }
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            bitmap.recycle()
            val bytes = ByteArray(w * h * 4)
            for (i in pixels.indices) {
                val c = pixels[i]
                bytes[i * 4] = (c and 0xFF).toByte()
                bytes[i * 4 + 1] = ((c shr 8) and 0xFF).toByte()
                bytes[i * 4 + 2] = ((c shr 16) and 0xFF).toByte()
                bytes[i * 4 + 3] = ((c ushr 24) and 0xFF).toByte()
            }
            Rgba(w, bytes)
        } catch (t: Throwable) {
            Diag.log("hd $path: ${t.javaClass.simpleName}")
            null
        }
    }

    private fun upload(maps: BakedMaps, kind: Int): Texture {
        val bytes = when (kind) {
            0 -> maps.albedo
            1 -> maps.normal
            else -> maps.roughness
        }
        val format = if (kind == 0) Texture.InternalFormat.SRGB8_A8 else Texture.InternalFormat.RGBA8
        val levels = (floor(log2(maps.size.toFloat())).toInt() + 1).coerceAtLeast(1)
        val tex = Texture.Builder()
            .sampler(Texture.Sampler.SAMPLER_2D)
            .format(format)
            .width(maps.size)
            .height(maps.size)
            .levels(levels)
            .build(engine)

        val buffer = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        buffer.put(bytes)
        buffer.position(0)
        buffer.limit(bytes.size)
        tex.setImage(engine, 0, Texture.PixelBufferDescriptor(buffer, Texture.Format.RGBA, Texture.Type.UBYTE))
        tex.generateMipmaps(engine)
        textures.add(tex)
        return tex
    }

    /** KayKit forest kit: one shared atlas, so every prop merges into a single draw call. */
    private fun loadForestKit() {
        val base = natureMaterial ?: return
        val albedo = loadPngTexture("forest/forest_texture.png", srgb = true) ?: return
        val normal = flatNormal ?: return
        val rough = matteRough ?: return
        val mi = base.createInstance()
        mi.setParameter("albedo", albedo, sampler)
        mi.setParameter("normalMap", normal, sampler)
        mi.setParameter("roughnessMap", rough, sampler)
        mi.setParameter("tiling", 1.0f)
        mi.setParameter("roughnessScale", 0.88f)
        mi.setParameter("metallic", 0.0f)
        mi.setParameter("reflectance", 0.32f)
        mi.setParameter("normalStrength", 0.0f)
        // the vertex colour carries each tree's own shade and the grass's own green
        mi.setParameter("tint", 1.0f, 1.0f, 1.0f)
        mi.setParameter("fogColor", SkyModel.defaultHorizon[0], SkyModel.defaultHorizon[1], SkyModel.defaultHorizon[2])
        mi.setParameter("cameraPos", 0.0f, 0.0f, 0.0f)
        mi.setParameter("fogDensity", 0.0019f)
        forest = mi
        instances.add(mi)
        Diag.log("forest atlas loaded")
    }

    private fun loadPngTexture(path: String, srgb: Boolean): Texture? {
        return try {
            val bitmap = android.graphics.BitmapFactory.decodeStream(assets.open(path)) ?: return null
            val w = bitmap.width
            val h = bitmap.height
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            bitmap.recycle()
            val bytes = ByteArray(w * h * 4)
            for (i in pixels.indices) {
                val c = pixels[i]
                bytes[i * 4] = (c and 0xFF).toByte()
                bytes[i * 4 + 1] = ((c shr 8) and 0xFF).toByte()
                bytes[i * 4 + 2] = ((c shr 16) and 0xFF).toByte()
                bytes[i * 4 + 3] = ((c ushr 24) and 0xFF).toByte()
            }
            uploadBytes(bytes, w, h, srgb)
        } catch (t: Throwable) {
            Diag.log("png $path failed: ${t.javaClass.simpleName}")
            null
        }
    }

    private fun uploadBytes(bytes: ByteArray, width: Int, height: Int, srgb: Boolean): Texture {
        val format = if (srgb) Texture.InternalFormat.SRGB8_A8 else Texture.InternalFormat.RGBA8
        var levels = 1
        var size = kotlin.math.max(width, height)
        while (size > 1) {
            size /= 2
            levels++
        }
        val tex = Texture.Builder()
            .sampler(Texture.Sampler.SAMPLER_2D)
            .format(format)
            .width(width)
            .height(height)
            .levels(levels)
            .build(engine)
        val buffer = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        buffer.put(bytes)
        buffer.position(0)
        buffer.limit(bytes.size)
        tex.setImage(engine, 0, Texture.PixelBufferDescriptor(buffer, Texture.Format.RGBA, Texture.Type.UBYTE))
        // a 1x1 stand-in has a single level: there is no mip chain to generate
        if (levels > 1) tex.generateMipmaps(engine)
        textures.add(tex)
        return tex
    }

    /**
     * Per frame: keeps fog and the water clock in sync with the camera.
     */
    fun updateEnvironment(camX: Float, camY: Float, camZ: Float, fogR: Float, fogG: Float, fogB: Float, time: Float) {
        for (mi in instances) {
            if (mi === crystal || mi === village) continue
            mi.setParameter("cameraPos", camX, camY, camZ)
            mi.setParameter("fogColor", fogR, fogG, fogB)
        }
        water?.let {
            it.setParameter("time", time)
            it.setParameter("cameraPos", camX, camY, camZ)
            it.setParameter("fogColor", fogR, fogG, fogB)
        }
    }

    fun setFogDensity(density: Float) {
        for (mi in instances) {
            if (mi === crystal || mi === village) continue
            mi.setParameter("fogDensity", density)
        }
    }

    /** A second bird instance (predators) sharing the baked plumage set, with its own tint. */
    fun createBirdVariant(tintR: Float, tintG: Float, tintB: Float): MaterialInstance? {
        val base = birdMaterial ?: return null
        val textures = plumageTextures ?: return null
        val mi = base.createInstance()
        mi.setParameter("albedo", textures[0], sampler)
        mi.setParameter("normalMap", textures[1], sampler)
        mi.setParameter("roughnessMap", textures[2], sampler)
        mi.setParameter("tiling", 1.0f)
        mi.setParameter("roughnessScale", 0.9f)
        mi.setParameter("metallic", 0.0f)
        mi.setParameter("reflectance", 0.35f)
        mi.setParameter("normalStrength", 1.15f)
        mi.setParameter("tint", tintR, tintG, tintB)
        mi.setParameter("fogColor", SkyModel.defaultHorizon[0], SkyModel.defaultHorizon[1], SkyModel.defaultHorizon[2])
        mi.setParameter("cameraPos", 0.0f, 0.0f, 0.0f)
        mi.setParameter("fogDensity", 0.0019f)
        instances.add(mi)
        return mi
    }

    /**
     * A sky gate: the crystal shader in a steady gold for the gate being flown to and a dim
     * blue for the ones after it, so the route reads at a glance from the air.
     */
    fun createGate(active: Boolean): MaterialInstance? {
        val base = crystalMaterial ?: return null
        val mi = base.createInstance()
        if (active) {
            mi.setParameter("coreColor", 4.6f, 3.4f, 1.2f)
            mi.setParameter("edgeColor", 1.20f, 0.72f, 0.20f)
            mi.setParameter("alpha", 0.92f)
        } else {
            mi.setParameter("coreColor", 0.55f, 0.95f, 1.90f)
            mi.setParameter("edgeColor", 0.16f, 0.42f, 0.80f)
            mi.setParameter("alpha", 0.45f)
        }
        mi.setParameter("pulse", 0.0f)
        gateInstances.add(mi)
        return mi
    }

    /** Refreshes a gate's colour when the route advances to or past it. */
    fun restyleGate(mi: MaterialInstance, active: Boolean) {
        if (active) {
            mi.setParameter("coreColor", 4.6f, 3.4f, 1.2f)
            mi.setParameter("edgeColor", 1.20f, 0.72f, 0.20f)
            mi.setParameter("alpha", 0.92f)
        } else {
            mi.setParameter("coreColor", 0.55f, 0.95f, 1.90f)
            mi.setParameter("edgeColor", 0.16f, 0.42f, 0.80f)
            mi.setParameter("alpha", 0.45f)
        }
    }

    /** True once the crystal shader is in the APK, which the gates also need. */
    val gatesReady: Boolean get() = crystalMaterial != null

    fun destroy() {
        cancelled = true
        held.clear()
        results.clear()
        for (i in 0 until hdResults.size) hdResults[i] = null
        for (t in workers) t.interrupt()
        workers = emptyList()
        worker?.interrupt()
        worker = null
        for (mi in instances) engine.destroyMaterialInstance(mi)
        instances.clear()
        for (mi in gateInstances) engine.destroyMaterialInstance(mi)
        gateInstances.clear()
        for (t in textures) engine.destroyTexture(t)
        textures.clear()
        terrainMaterial?.let { engine.destroyMaterial(it) }
        if (natureMaterial !== terrainMaterial) natureMaterial?.let { engine.destroyMaterial(it) }
        natureMaterial = null
        foliageMaterial?.let { engine.destroyMaterial(it) }
        crystalMaterial?.let { engine.destroyMaterial(it) }
        waterMaterial?.let { engine.destroyMaterial(it) }
        birdMaterial?.let { engine.destroyMaterial(it) }
        villageMaterial?.let { engine.destroyMaterial(it) }
        terrainMaterial = null
        foliageMaterial = null
        crystalMaterial = null
        villageMaterial = null
        village = null
        waterMaterial = null
        birdMaterial = null
        plumageTextures = null
        flatNormal = null
        matteRough = null
    }
}