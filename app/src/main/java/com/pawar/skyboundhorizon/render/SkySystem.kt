package com.pawar.skyboundhorizon.render

import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Scene
import com.google.android.filament.Skybox
import com.google.android.filament.Texture
import com.pawar.skyboundhorizon.world.Noise
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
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
class SkySystem(private val engine: Engine, private val scene: Scene) {

    companion object {
        const val FACE_SIZE = 256
        const val LEVELS = 9 // log2(256) + 1
    }

    var sunDirection = floatArrayOf(0.42f, 0.55f, 0.72f)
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

    fun build(elevationDeg: Float = 26f, azimuthDeg: Float = 128f) {
        val el = Math.toRadians(elevationDeg.toDouble()).toFloat()
        val az = Math.toRadians(azimuthDeg.toDouble()).toFloat()
        sunDirection = floatArrayOf(
            cos(el) * sin(az),
            sin(el),
            cos(el) * cos(az),
        )
        val warm = (1.0f - elevationDeg / 90.0f).coerceIn(0f, 1f)
        sunColor = floatArrayOf(1.0f, 0.97f - warm * 0.12f, 0.90f - warm * 0.30f)
        sunIntensity = 96000.0f * (0.65f + 0.35f * sin(el).coerceAtLeast(0.05f))

        val (data, horizon, zenith) = generateFaces()
        horizonColor = horizon
        zenithColor = zenith
        keepAlive = data

        // skybox cubemap (base level only)
        val sky = Texture.Builder()
            .sampler(Texture.Sampler.SAMPLER_CUBEMAP)
            .format(Texture.InternalFormat.RGBA16F)
            .width(FACE_SIZE)
            .height(FACE_SIZE)
            .levels(1)
            .build(engine)
        sky.setImage(
            engine, 0,
            0, 0, 0, FACE_SIZE, FACE_SIZE, 6,
            Texture.PixelBufferDescriptor(data, Texture.Format.RGB, Texture.Type.FLOAT)
        )
        skyTexture = sky
        skybox = Skybox.Builder().environment(sky).build(engine)
        scene.setSkybox(skybox)

        // prefiltered copy for image based lighting
        val refl = Texture.Builder()
            .sampler(Texture.Sampler.SAMPLER_CUBEMAP)
            .format(Texture.InternalFormat.RGBA16F)
            .width(FACE_SIZE)
            .height(FACE_SIZE)
            .levels(LEVELS)
            .build(engine)
        val faceBytes = FACE_SIZE * FACE_SIZE * 3 * 4
        val offsets = intArrayOf(0, faceBytes, faceBytes * 2, faceBytes * 3, faceBytes * 4, faceBytes * 5)
        refl.generatePrefilterMipmap(
            engine,
            Texture.PixelBufferDescriptor(data, Texture.Format.RGB, Texture.Type.FLOAT),
            offsets,
            Texture.PrefilterOptions()
        )
        reflectionTexture = refl

        indirectLight = IndirectLight.Builder()
            .reflections(refl)
            .intensity(30000.0f)
            .build(engine)
        scene.setIndirectLight(indirectLight)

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

    /**
     * Evaluates the sky for one direction. Returns radiance in linear RGB.
     */
    private fun radiance(dx: Float, dy: Float, dz: Float, out: FloatArray) {
        val up = dy
        val sunDot = dx * sunDirection[0] + dy * sunDirection[1] + dz * sunDirection[2]

        // vertical gradient: deep zenith blue to pale horizon
        val t = exp(-max(up, 0.0f) * 3.4f)
        var r = zenithColor[0] + (horizonColor[0] - zenithColor[0]) * t
        var g = zenithColor[1] + (horizonColor[1] - zenithColor[1]) * t
        var b = zenithColor[2] + (horizonColor[2] - zenithColor[2]) * t

        // ground haze below the horizon
        if (up < 0.0f) {
            val k = smoothstep(0.0f, -0.30f, up)
            r += (0.16f - r) * k
            g += (0.15f - g) * k
            b += (0.14f - b) * k
        }

        // sun halo
        val sd = max(sunDot, 0.0f)
        val halo = sd.pow(6.0f) * 0.22f + sd.pow(48.0f) * 0.55f + sd.pow(900.0f) * 2.4f
        r += halo * sunColor[0]
        g += halo * sunColor[1]
        b += halo * sunColor[2]

        // sun disc (about half a degree across)
        val disc = sd.pow(6000.0f)
        r += disc * 90.0f * sunColor[0]
        g += disc * 90.0f * sunColor[1]
        b += disc * 90.0f * sunColor[2]

        // two cloud decks, projected on a plane above the camera
        if (up > 0.01f) {
            val inv = 1.0f / (up + 0.14f)
            val cx = dx * inv
            val cz = dz * inv
            val low = Noise.fbm(cx * 0.85f + 12.3f, cz * 0.85f - 4.7f, 4242, 5)
            val high = Noise.fbm(cx * 2.1f - 7.1f, cz * 2.1f + 9.3f, 8181, 4)
            val cover = smoothstep(0.50f, 0.74f, low) * 0.92f + smoothstep(0.62f, 0.80f, high) * 0.35f
            val lit = 0.55f + 0.75f * sd.pow(2.0f)
            val cloudR = 0.92f * lit
            val cloudG = 0.94f * lit
            val cloudB = 1.00f * lit
            val k = cover.coerceIn(0f, 1f)
            r = r * (1f - k) + cloudR * k
            g = g * (1f - k) + cloudG * k
            b = b * (1f - k) + cloudB * k
        }

        out[0] = r
        out[1] = g
        out[2] = b
    }

    private fun generateFaces(): Triple<ByteBuffer, FloatArray, FloatArray> {
        val n = FACE_SIZE
        val faceBytes = n * n * 3 * 4
        val buf = ByteBuffer.allocateDirect(faceBytes * 6).order(ByteOrder.nativeOrder())
        val fb = buf.asFloatBuffer()
        val rgb = FloatArray(3)

        for (face in 0 until 6) {
            for (y in 0 until n) {
                val v = 2.0f * (y + 0.5f) / n - 1.0f
                for (x in 0 until n) {
                    val u = 2.0f * (x + 0.5f) / n - 1.0f
                    var dx = 0f
                    var dy = 0f
                    var dz = 0f
                    when (face) {
                        0 -> { dx = 1f; dy = -v; dz = -u }   // +X
                        1 -> { dx = -1f; dy = -v; dz = u }   // -X
                        2 -> { dx = u; dy = 1f; dz = v }     // +Y
                        3 -> { dx = u; dy = -1f; dz = -v }   // -Y
                        4 -> { dx = u; dy = -v; dz = 1f }    // +Z
                        else -> { dx = -u; dy = -v; dz = -1f } // -Z
                    }
                    val len = sqrt(dx * dx + dy * dy + dz * dz)
                    dx /= len; dy /= len; dz /= len
                    radiance(dx, dy, dz, rgb)
                    fb.put(rgb[0]); fb.put(rgb[1]); fb.put(rgb[2])
                }
            }
        }
        buf.position(0)
        buf.limit(faceBytes * 6)

        // horizon / zenith samples for fog and UI tinting
        radiance(0f, 0.02f, 1f, rgb)
        val horizon = floatArrayOf(rgb[0], rgb[1], rgb[2])
        radiance(0f, 1f, 0f, rgb)
        val zenith = floatArrayOf(rgb[0], rgb[1], rgb[2])
        return Triple(buf, horizon, zenith)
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