package com.pawar.skyboundhorizon.render

import com.pawar.skyboundhorizon.world.Noise
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * The procedural sky, as pure math with no Filament objects.
 *
 * It lives apart from [SkySystem] so the JVM tests can sweep every cubemap texel: the values
 * that go into a half-float texture have to stay finite and inside the half-float range, or an
 * overflowing texel becomes +Inf, poisons the mip chain and the prefiltered IBL with NaN, and
 * the whole world renders black under a black sky.
 */
object SkyModel {

    /** Photometric scale: Filament draws the skybox with the camera exposure. */
    const val LUMINANCE = 8000.0f

    /** Half floats top out at 65504; stay a little below it. */
    const val MAX_STORED = 60000.0f

    /**
     * Normalised, because the sun disc and halo are powers of the dot product: a direction
     * even a thousandth short of unit length raises the dot to the 6000th power and the disc
     * disappears entirely.
     */
    val defaultSunDirection = normalized(0.42f, 0.55f, 0.72f)
    val defaultSunColor = floatArrayOf(1.0f, 0.96f, 0.90f)
    val defaultHorizon = floatArrayOf(0.66f, 0.78f, 0.92f)
    val defaultZenith = floatArrayOf(0.12f, 0.28f, 0.68f)

    /** Returns the unit vector for a direction, or straight up when it has no length. */
    fun normalized(x: Float, y: Float, z: Float): FloatArray {
        val len = sqrt(x * x + y * y + z * z)
        return if (len > 1e-6f) {
            floatArrayOf(x / len, y / len, z / len)
        } else {
            floatArrayOf(0f, 1f, 0f)
        }
    }

    /**
     * The direction of one texel of a cubemap face, normalised.
     * [u] and [v] run -1..1 across the face.
     */
    fun direction(face: Int, u: Float, v: Float, out: FloatArray) {
        var dx: Float
        var dy: Float
        var dz: Float
        when (face) {
            0 -> { dx = 1f; dy = -v; dz = -u }    // +X
            1 -> { dx = -1f; dy = -v; dz = u }    // -X
            2 -> { dx = u; dy = 1f; dz = v }      // +Y
            3 -> { dx = u; dy = -1f; dz = -v }    // -Y
            4 -> { dx = u; dy = -v; dz = 1f }     // +Z
            else -> { dx = -u; dy = -v; dz = -1f } // -Z
        }
        val len = sqrt(dx * dx + dy * dy + dz * dz)
        out[0] = dx / len
        out[1] = dy / len
        out[2] = dz / len
    }

    /** Evaluates the sky for one direction. Returns radiance in linear RGB. */
    fun radiance(
        dx: Float,
        dy: Float,
        dz: Float,
        sunDirection: FloatArray = defaultSunDirection,
        sunColor: FloatArray = defaultSunColor,
        horizonColor: FloatArray = defaultHorizon,
        zenithColor: FloatArray = defaultZenith,
        out: FloatArray = FloatArray(3),
    ): FloatArray {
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

        out[0] = if (r.isFinite()) r else 0f
        out[1] = if (g.isFinite()) g else 0f
        out[2] = if (b.isFinite()) b else 0f
        return out
    }

    /**
     * The value actually stored in the RGBA16F cubemap for one texel: scaled to photometric
     * units and clamped to what a half float can hold.
     */
    fun storedRadiance(
        face: Int,
        u: Float,
        v: Float,
        sunDirection: FloatArray = defaultSunDirection,
        sunColor: FloatArray = defaultSunColor,
        horizonColor: FloatArray = defaultHorizon,
        zenithColor: FloatArray = defaultZenith,
    ): Float {
        val dir = FloatArray(3)
        direction(face, u, v, dir)
        val rgb = radiance(dir[0], dir[1], dir[2], sunDirection, sunColor, horizonColor, zenithColor)
        return clamp((maxOf(rgb[0], maxOf(rgb[1], rgb[2])) * LUMINANCE))
    }

    /** Keeps a stored texel finite and inside the half-float range. */
    fun clamp(value: Float): Float = when {
        !value.isFinite() -> 0f
        value < 0f -> 0f
        value > MAX_STORED -> MAX_STORED
        else -> value
    }

    private fun smoothstep(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}