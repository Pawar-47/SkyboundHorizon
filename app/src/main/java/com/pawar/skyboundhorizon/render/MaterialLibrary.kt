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
        private val TOTAL_JOBS = Biome.COUNT + 3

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
    private val completed = AtomicInteger(0)
    private var worker: Thread? = null
    @Volatile private var cancelled = false

    private var terrainMaterial: Material? = null
    private var foliageMaterial: Material? = null
    private var crystalMaterial: Material? = null
    private var waterMaterial: Material? = null
    private var birdMaterial: Material? = null
    private var plumageTextures: Array<Texture>? = null

    val biomeTerrain = arrayOfNulls<MaterialInstance>(Biome.COUNT)
    val biomeCanopy = arrayOfNulls<MaterialInstance>(Biome.COUNT)
    var bark: MaterialInstance? = null
        private set
    var plumage: MaterialInstance? = null
        private set
    var crystal: MaterialInstance? = null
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

    val progress: Float get() = completed.get().toFloat() / TOTAL_JOBS.toFloat()
    val ready: Boolean get() = completed.get() >= TOTAL_JOBS

    /** True once the bird can be drawn; the title screen waits only for this, not for the world. */
    val birdReady: Boolean get() = plumage != null

    fun load() {
        terrainMaterial = loadMaterial("terrain")
        foliageMaterial = loadMaterial("foliage")
        crystalMaterial = loadMaterial("crystal")
        waterMaterial = loadMaterial("water")
        birdMaterial = loadMaterial("bird")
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
        worker = Thread({
            try {
                // The bird comes first: the title screen only needs this one set, so the game
                // starts flying while the (slower) world texture sets are still baking.
                if (cancelled) return@Thread
                results.add(BakeResult(KIND_PLUMAGE, TextureBaker.plumage(PLUMAGE_SIZE), null))
                completed.incrementAndGet()
                Diag.log("bake plumage ${elapsed(startedAt)}ms")

                for (i in 0 until Biome.COUNT) {
                    if (cancelled) return@Thread
                    val biome = Biome.values()[i]
                    val terrain = TextureBaker.terrain(biome, TERRAIN_SIZE)
                    val canopy = TextureBaker.canopy(biome, CANOPY_SIZE)
                    results.add(BakeResult(KIND_BIOME + i, terrain, canopy))
                    completed.incrementAndGet()
                    Diag.log("bake ${i + 2}/$TOTAL_JOBS ${biome.name.lowercase()} ${elapsed(startedAt)}ms")
                }
                if (cancelled) return@Thread
                results.add(BakeResult(KIND_BARK, TextureBaker.bark(BARK_SIZE), null))
                completed.incrementAndGet()
                Diag.log("bake bark ${elapsed(startedAt)}ms")
                if (cancelled) return@Thread
                results.add(BakeResult(KIND_WATER, TextureBaker.waterNormal(WATER_SIZE), null))
                completed.incrementAndGet()
                Diag.log("bake done ${elapsed(startedAt)}ms")
            } catch (t: Throwable) {
                // A silent failure here would leave the loading screen up forever.
                Log.e(TAG, "Texture baking failed", t)
                Diag.fail("bake", t)
            }
        }, "skybound-baker").apply {
            priority = Thread.NORM_PRIORITY - 1
            start()
        }
    }

    private fun elapsed(since: Long): Long = System.currentTimeMillis() - since

    /** Uploads at most one finished bake set. Returns true when work was done. */
    fun pump(): Boolean {
        val result = results.poll() ?: return false
        when {
            result.kind < Biome.COUNT -> {
                val biome = Biome.values()[result.kind]
                val terrain = result.terrain ?: return true
                val canopy = result.canopy ?: return true
                val base = terrainMaterial ?: return true
                val foliageBase = foliageMaterial ?: return true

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
                mi.setParameter("tint", biome.tintR, biome.tintG, biome.tintB)
                mi.setParameter("fogColor", 0.62f, 0.74f, 0.90f)
                mi.setParameter("cameraPos", 0.0f, 0.0f, 0.0f)
                mi.setParameter("fogDensity", 0.0016f)
                biomeTerrain[result.kind] = mi
                instances.add(mi)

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
                ci.setParameter("tint", biome.tintR, biome.tintG, biome.tintB)
                ci.setParameter("fogColor", 0.62f, 0.74f, 0.90f)
                ci.setParameter("cameraPos", 0.0f, 0.0f, 0.0f)
                ci.setParameter("fogDensity", 0.0016f)
                biomeCanopy[result.kind] = ci
                instances.add(ci)
            }

            result.kind == KIND_BARK -> {
                val maps = result.terrain ?: return true
                val base = terrainMaterial ?: return true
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
                mi.setParameter("fogColor", 0.62f, 0.74f, 0.90f)
                mi.setParameter("cameraPos", 0.0f, 0.0f, 0.0f)
                mi.setParameter("fogDensity", 0.0016f)
                bark = mi
                instances.add(mi)
            }

            result.kind == KIND_PLUMAGE -> {
                val maps = result.terrain ?: return true
                val base = birdMaterial ?: return true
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
                mi.setParameter("fogColor", 0.62f, 0.74f, 0.90f)
                mi.setParameter("cameraPos", 0.0f, 0.0f, 0.0f)
                mi.setParameter("fogDensity", 0.0f)
                plumage = mi
                instances.add(mi)
            }

            result.kind == KIND_WATER -> {
                val maps = result.terrain ?: return true
                val base = waterMaterial ?: return true
                val mi = base.createInstance()
                mi.setParameter("normalMap", upload(maps, 1), sampler)
                mi.setParameter("shallowColor", 0.10f, 0.38f, 0.44f)
                mi.setParameter("deepColor", 0.012f, 0.075f, 0.135f)
                mi.setParameter("fogColor", 0.62f, 0.74f, 0.90f)
                mi.setParameter("cameraPos", 0.0f, 0.0f, 0.0f)
                mi.setParameter("time", 0.0f)
                mi.setParameter("tiling", 0.06f)
                mi.setParameter("alpha", 0.90f)
                mi.setParameter("fogDensity", 0.0016f)
                water = mi
                instances.add(mi)
            }
        }
        return true
    }

    /**
     * Uploads a baked set to the GPU, including its mip chain.
     *
     * The chain is averaged here on the CPU instead of asking the driver for
     * `generateMipmaps`: that call crashed inside Filament's own native code on the
     * software GL driver, and the CPU version behaves the same everywhere.
     */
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

        var level = bytes
        for (i in 0 until levels) {
            val buffer = ByteBuffer.allocateDirect(level.size).order(ByteOrder.nativeOrder())
            buffer.put(level)
            buffer.position(0)
            buffer.limit(level.size)
            tex.setImage(engine, i, Texture.PixelBufferDescriptor(buffer, Texture.Format.RGBA, Texture.Type.UBYTE))
            if (i + 1 < levels) level = halve(level)
        }
        textures.add(tex)
        return tex
    }

    /** Box filter of an RGBA byte image; the result is half as wide and half as tall. */
    private fun halve(src: ByteArray): ByteArray {
        var size = 1
        while (size * size * 4 < src.size) size *= 2
        size = size / 2
        if (size < 1) return src
        val half = size
        val full = half * 2
        val out = ByteArray(half * half * 4)
        for (y in 0 until half) {
            for (x in 0 until half) {
                val o = (y * half + x) * 4
                for (c in 0 until 4) {
                    val r0 = ((y * 2) * full + x * 2) * 4 + c
                    val r1 = r0 + 4
                    val r2 = r0 + full * 4
                    val r3 = r2 + 4
                    val sum = (src[r0].toInt() and 0xFF) + (src[r1].toInt() and 0xFF) +
                        (src[r2].toInt() and 0xFF) + (src[r3].toInt() and 0xFF)
                    out[o + c] = ((sum + 2) / 4).toByte()
                }
            }
        }
        return out
    }

    /** KayKit forest kit: one shared atlas, so every prop merges into a single draw call. */
    private fun loadForestKit() {
        val base = terrainMaterial ?: return
        val albedo = loadPngTexture("forest/forest_texture.png", srgb = true) ?: return
        val mi = base.createInstance()
        mi.setParameter("albedo", albedo, sampler)
        mi.setParameter("tiling", 1.0f)
        mi.setParameter("roughnessScale", 0.88f)
        mi.setParameter("metallic", 0.0f)
        mi.setParameter("reflectance", 0.35f)
        mi.setParameter("normalStrength", 0.0f)
        mi.setParameter("tint", 1.0f, 1.0f, 1.0f)
        mi.setParameter("fogColor", 0.62f, 0.74f, 0.90f)
        mi.setParameter("cameraPos", 0.0f, 0.0f, 0.0f)
        mi.setParameter("fogDensity", 0.0016f)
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
        tex.generateMipmaps(engine)
        textures.add(tex)
        return tex
    }

    /**
     * Per frame: keeps fog and the water clock in sync with the camera.
     */
    fun updateEnvironment(camX: Float, camY: Float, camZ: Float, fogR: Float, fogG: Float, fogB: Float, time: Float) {
        for (mi in instances) {
            if (mi === crystal) continue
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
            if (mi === crystal) continue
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
        mi.setParameter("fogColor", 0.62f, 0.74f, 0.90f)
        mi.setParameter("cameraPos", 0.0f, 0.0f, 0.0f)
        mi.setParameter("fogDensity", 0.0016f)
        instances.add(mi)
        return mi
    }

    fun destroy() {
        cancelled = true
        worker?.interrupt()
        worker = null
        for (mi in instances) engine.destroyMaterialInstance(mi)
        instances.clear()
        for (t in textures) engine.destroyTexture(t)
        textures.clear()
        terrainMaterial?.let { engine.destroyMaterial(it) }
        foliageMaterial?.let { engine.destroyMaterial(it) }
        crystalMaterial?.let { engine.destroyMaterial(it) }
        waterMaterial?.let { engine.destroyMaterial(it) }
        birdMaterial?.let { engine.destroyMaterial(it) }
        terrainMaterial = null
        foliageMaterial = null
        crystalMaterial = null
        waterMaterial = null
        birdMaterial = null
        plumageTextures = null
    }
}