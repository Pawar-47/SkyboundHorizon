package com.pawar.skyboundhorizon.render

import android.content.res.AssetManager
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Scene
import com.google.android.filament.Skybox
import com.google.android.filament.Texture
import com.pawar.skyboundhorizon.Diag
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Procedural HDR sky.
 *
 * Six cubemap faces are evaluated on the CPU in float radiance (Rayleigh-ish gradient, sun disc
 * with limb darkening, two cloud layers), then handed to Filament: one cubemap becomes the
 * skybox, and a prefiltered copy becomes the scene's IndirectLight, so every PBR surface in the
 * world is lit by the actual sky it is flying under. The directional sun light is derived from
 * the same vector as the disc, so shadows always agree with the sun you can see.
 */
class SkySystem(
    private val engine: Engine,
    private val scene: Scene,
    private val assets: AssetManager,
) {

    companion object {
        const val FACE_SIZE = 128
        const val LEVELS = 8 // log2(128) + 1

        /**
         * The sky is evaluated as a relative gradient in 0..1 and scaled to photometric units,
         * because Filament draws the skybox with the camera exposure (calibrated for daylight):
         * a relative cubemap renders black no matter how bright the light is. [SkyModel] owns
         * the scale and the half-float clamp the stored texels need.
         */
        private const val SKY_LUMINANCE = SkyModel.LUMINANCE
    }

    var sunDirection = SkyModel.defaultSunDirection
        private set
    var sunColor = floatArrayOf(1.0f, 0.96f, 0.90f)
        private set
    var sunIntensity = 96000.0f
        private set
    var horizonColor = floatArrayOf(0.66f, 0.78f, 0.92f)
        private set
    var zenithColor = floatArrayOf(0.12f, 0.28f, 0.68f)
        private set

    private var skybox: Skybox? = null
    private var indirectLight: IndirectLight? = null
    private var skyTexture: Texture? = null
    private var reflectionTexture: Texture? = null
    private var sunEntity = 0
    private var keepAlive: ByteBuffer? = null
    private var moodBiome = -1

    /**
     * Sky mood per biome: the directional sun is tinted and its intensity nudged as the
     * dominant region changes, so the Forest is warm, the Highlands cold, the Volcanic
     * Reach smoky red and the Sky Kingdom pale blue. Called every frame; only the change
     * of biome touches Filament.
     */
    fun setBiomeMood(biome: Int) {
        if (biome == moodBiome || sunEntity == 0) return
        moodBiome = biome
        val tint = when (biome) {
            0 -> floatArrayOf(1.00f, 0.98f, 0.90f)    // FOREST: warm leaf light
            1 -> floatArrayOf(0.86f, 0.95f, 1.08f)    // HIGHLANDS: cold white
            2 -> floatArrayOf(1.10f, 0.94f, 0.82f)    // CANYON: ochre sun
            3 -> floatArrayOf(1.00f, 1.00f, 0.98f)    // ISLANDS: neutral
            4 -> floatArrayOf(1.12f, 0.96f, 0.80f)    // AUTUMN: amber
            5 -> floatArrayOf(1.16f, 0.80f, 0.68f)    // VOLCANIC: smoke red
            else -> floatArrayOf(0.92f, 0.96f, 1.12f) // SKY: pale blue
        }
        val lm = engine.lightManager
        lm.setColor(sunEntity, sunColor[0] * tint[0], sunColor[1] * tint[1], sunColor[2] * tint[2])
        lm.setIntensity(sunEntity, sunIntensity * (0.92f + 0.04f * (biome % 3)))
        Diag.log("sky: mood $biome")
    }

    fun build(elevationDeg: Float = 26f, azimuthDeg: Float = 128f) {
        val el = Math.toRadians(elevationDeg.toDouble()).toFloat()
        val az = Math.toRadians(azimuthDeg.toDouble()).toFloat()
        sunDirection = SkyModel.normalized(
            cos(el) * sin(az),
            sin(el),
            cos(el) * cos(az),
        )
        val warm = (1.0f - elevationDeg / 90.0f).coerceIn(0f, 1f)
        sunColor = floatArrayOf(1.0f, 0.97f - warm * 0.12f, 0.90f - warm * 0.30f)
        sunIntensity = 96000.0f * (0.65f + 0.35f * sin(el).coerceAtLeast(0.05f))

        // If the previous run died in the sky build, start flat instead of crashing again.
        if (Diag.previousStage() == "sky") {
            Diag.log("sky: safe mode (previous run crashed here)")
            buildSolidSky()
            return
        }

        Diag.beginStage("sky")
        try {
            // A real HDRI in the APK becomes the skybox, the IBL, the sun and the fog colour;
            // the procedural sky stays as the fallback when it is missing or malformed.
            val hd = loadHdri()
            if (hd != null) {
                sunDirection = hd.sunDirection
                sunColor = hd.sunColor
                horizonColor = hd.horizon
                zenithColor = hd.zenith
                sunIntensity = 96000.0f * (0.65f + 0.35f * sin(HdriSky.elevationDegrees(sunDirection) * 0.017453292f).coerceAtLeast(0.05f))
                Diag.log("sky: hdri sun el ${HdriSky.elevationDegrees(sunDirection).toInt()} deg, mean ${hd.meanLuminance}")
            }
            buildAtmosphere(hd)
        } finally {
            Diag.endStage()
        }
    }

    /** Decodes and samples `hd/sky.hdr` from the APK, or null when it is not usable. */
    private fun loadHdri(): HdriSky.Data? {
        return try {
            val bytes = assets.open("hd/sky.hdr").use { it.readBytes() }
            val startedAt = System.currentTimeMillis()
            val image = HdriSky.decode(bytes)
            if (image == null) {
                Diag.log("sky: hdri header not recognised (${bytes.size} bytes)")
                return null
            }
            val faces = FloatArray(6 * FACE_SIZE * FACE_SIZE * 3)
            val data = HdriSky.build(image, FACE_SIZE, faces)
            if (data == null) {
                Diag.log("sky: hdri is black")
                return null
            }
            Diag.log("sky: hdri ${image.width}x${image.height} in ${System.currentTimeMillis() - startedAt}ms")
            data
        } catch (t: Throwable) {
            Diag.log("sky: hdri missing (${t.javaClass.simpleName})")
            null
        }
    }

    private fun buildSolidSky() {
        horizonColor = floatArrayOf(0.62f, 0.74f, 0.90f)
        zenithColor = floatArrayOf(0.30f, 0.48f, 0.78f)
        skybox = Skybox.Builder().color(0.52f, 0.66f, 0.86f, 1.0f).build(engine)
        scene.setSkybox(skybox)
        val shadow = LightManager.ShadowOptions().apply { mapSize = 1024 }
        sunEntity = EntityManager.get().create()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(sunColor[0], sunColor[1], sunColor[2])
            .intensity(sunIntensity)
            .direction(-sunDirection[0], -sunDirection[1], -sunDirection[2])
            .castShadows(false)
            .shadowOptions(shadow)
            .build(engine, sunEntity)
        scene.addEntity(sunEntity)
        Diag.log("sky: flat skybox + sun")
    }

    /** IEEE-754 binary32 to binary16 conversion, with round-to-nearest. */
    private fun halfBits(f: Float): Short {
        val bits = java.lang.Float.floatToIntBits(f)
        val sign = (bits ushr 16) and 0x8000
        val exp = (bits ushr 23) and 0xFF
        val mant = bits and 0x7FFFFF
        if (exp == 0xFF) return (sign or 0x7C00 or (if (mant != 0) 0x200 else 0)).toShort()
        var e = exp - 127 + 15
        if (e >= 0x1F) return (sign or 0x7C00).toShort()
        if (e <= 0) {
            if (e < -10) return sign.toShort()
            val m = mant or 0x800000
            val shift = 14 - e
            var h = m ushr shift
            if (((m ushr (shift - 1)) and 1) == 1) h += 1
            return (sign or h).toShort()
        }
        var m = mant ushr 13
        if ((mant and 0x1000) != 0) {
            m += 1
            if (m == 0x400) {
                m = 0
                e += 1
                if (e >= 0x1F) return (sign or 0x7C00).toShort()
            }
        }
        return (sign or (e shl 10) or m).toShort()
    }

    private fun buildAtmosphere(hd: HdriSky.Data? = null) {
        val generated = if (hd != null) Triple(hd.faces, hd.horizon, hd.zenith) else generateFaceData()
        val data = generated.first
        horizonColor = generated.second
        zenithColor = generated.third
        Diag.log("sky: shaded ${FACE_SIZE}px faces")

        val sky = Texture.Builder()
            .sampler(Texture.Sampler.SAMPLER_CUBEMAP)
            .format(Texture.InternalFormat.RGBA16F)
            .width(FACE_SIZE)
            .height(FACE_SIZE)
            .levels(LEVELS)
            .build(engine)

        // Upload a hand-built mip chain. The texture is RGBA16F: Filament only accepts RGBA
        // half-float data for a 16-bit internal format (RGB data is rejected with a
        // precondition abort), so write four half components per texel.
        var level = 0
        var size = FACE_SIZE
        var levelData = data
        while (level < LEVELS) {
            val texels = size * size * 6
            val faceBytes = size * size * 4 * 2
            val buffer = ByteBuffer.allocateDirect(faceBytes * 6).order(ByteOrder.nativeOrder())
            val halves = buffer.asShortBuffer()
            val one = halfBits(1.0f)
            for (t in 0 until texels) {
                val i = t * 3
                halves.put(halfBits(SkyModel.clamp(levelData[i] * SKY_LUMINANCE)))
                halves.put(halfBits(SkyModel.clamp(levelData[i + 1] * SKY_LUMINANCE)))
                halves.put(halfBits(SkyModel.clamp(levelData[i + 2] * SKY_LUMINANCE)))
                halves.put(one)
            }
            buffer.position(0)
            buffer.limit(faceBytes * 6)
            sky.setImage(
                engine, level,
                Texture.PixelBufferDescriptor(buffer, Texture.Format.RGBA, Texture.Type.HALF),
                intArrayOf(0, faceBytes, faceBytes * 2, faceBytes * 3, faceBytes * 4, faceBytes * 5)
            )
            level++
            if (size <= 1) break
            levelData = downsample(levelData, size)
            size /= 2
        }
        Diag.log("sky: uploaded $level levels")

        skyTexture = sky
        skybox = Skybox.Builder().environment(sky).build(engine)
        scene.setSkybox(skybox)
        Diag.log("sky: skybox")

        // The cubemap is stored in absolute radiance (see SKY_LUMINANCE), so the indirect
        // light scales it by 1 and the skybox shows the same values the lighting uses.
        indirectLight = IndirectLight.Builder()
            .reflections(sky)
            .intensity(1.0f)
            .build(engine)
        scene.setIndirectLight(indirectLight)
        Diag.log("sky: indirect light")

        // directional sun with cascaded shadow maps
        val shadow = LightManager.ShadowOptions().apply {
            mapSize = 2048
            shadowFar = 420.0f
            constantBias = 0.018f
            normalBias = 2.0f
        }
        sunEntity = EntityManager.get().create()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(sunColor[0], sunColor[1], sunColor[2])
            .intensity(sunIntensity)
            .direction(-sunDirection[0], -sunDirection[1], -sunDirection[2])
            .castShadows(true)
            .shadowOptions(shadow)
            .build(engine, sunEntity)
        scene.addEntity(sunEntity)
        Diag.log("sky: sun")
    }

    /** Box filter every face down by two, packed the same way as the source. */
    private fun downsample(src: FloatArray, size: Int): FloatArray {
        val ns = (size / 2).coerceAtLeast(1)
        val dst = FloatArray(6 * ns * ns * 3)
        for (f in 0 until 6) {
            val srcFace = f * size * size * 3
            val dstFace = f * ns * ns * 3
            for (y in 0 until ns) {
                for (x in 0 until ns) {
                    var r = 0f
                    var g = 0f
                    var b = 0f
                    for (dy in 0..1) {
                        val sy = (y * 2 + dy).coerceAtMost(size - 1)
                        for (dx in 0..1) {
                            val sx = (x * 2 + dx).coerceAtMost(size - 1)
                            val i = srcFace + (sy * size + sx) * 3
                            r += src[i]
                            g += src[i + 1]
                            b += src[i + 2]
                        }
                    }
                    val j = dstFace + (y * ns + x) * 3
                    dst[j] = r * 0.25f
                    dst[j + 1] = g * 0.25f
                    dst[j + 2] = b * 0.25f
                }
            }
        }
        return dst
    }

    fun destroy() {
        if (sunEntity != 0) {
            engine.lightManager.destroy(sunEntity)
            EntityManager.get().destroy(sunEntity)
            sunEntity = 0
        }
        skybox?.let { scene.setSkybox(null); engine.destroySkybox(it) }
        skybox = null
        indirectLight?.let { scene.setIndirectLight(null); engine.destroyIndirectLight(it) }
        indirectLight = null
        skyTexture?.let { engine.destroyTexture(it) }
        skyTexture = null
        reflectionTexture?.let { engine.destroyTexture(it) }
        reflectionTexture = null
    }

    private fun smoothstep(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Evaluates the sky for one direction. Returns radiance in linear RGB. */
    private fun radiance(dx: Float, dy: Float, dz: Float, out: FloatArray) {
        SkyModel.radiance(dx, dy, dz, sunDirection, sunColor, horizonColor, zenithColor, out)
    }

    private fun generateFaceData(): Triple<FloatArray, FloatArray, FloatArray> {
        val n = FACE_SIZE
        val out = FloatArray(6 * n * n * 3)
        val rgb = FloatArray(3)
        val dir = FloatArray(3)
        var o = 0

        for (face in 0 until 6) {
            for (y in 0 until n) {
                val v = 2.0f * (y + 0.5f) / n - 1.0f
                for (x in 0 until n) {
                    val u = 2.0f * (x + 0.5f) / n - 1.0f
                    SkyModel.direction(face, u, v, dir)
                    radiance(dir[0], dir[1], dir[2], rgb)
                    out[o++] = rgb[0]
                    out[o++] = rgb[1]
                    out[o++] = rgb[2]
                }
            }
        }

        // horizon / zenith samples for fog and UI tinting
        radiance(0f, 0.02f, 1f, rgb)
        val horizon = floatArrayOf(rgb[0], rgb[1], rgb[2])
        radiance(0f, 1f, 0f, rgb)
        val zenith = floatArrayOf(rgb[0], rgb[1], rgb[2])
        return Triple(out, horizon, zenith)
    }

    /** Compass heading of the sun, for the HUD compass. */
    fun sunAzimuthDegrees(): Float {
        val deg = Math.toDegrees(atan2(sunDirection[0].toDouble(), sunDirection[2].toDouble())).toFloat()
        return (deg + 360f) % 360f
    }

    fun sunElevationDegrees(): Float =
        Math.toDegrees(kotlin.math.asin(sunDirection[1].toDouble().coerceIn(-1.0, 1.0))).toFloat()

    fun isNight(): Boolean = sunDirection[1] < 0.03f && abs(sunDirection[1]) < 0.03f
}