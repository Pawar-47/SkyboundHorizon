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

    /**
     * Photometric luminance of the sky in lux (about 8000 cd/m^2), the scale that turns the
     * normalised cubemap texels into real daylight. Filament's own convention is the same: the
     * environment cubemap holds relative values near 1 and the IndirectLight intensity (in lux,
     * 30000 by default) scales it. The sun is 96000 lux, so a sunlit surface is about 12 times
     * the sky's mean luminance instead of thousands of times.
     */
    const val LUMINANCE = 8000.0f

    /** Half floats top out at 65504; stay a little below it. */
    const val MAX_STORED = 60000.0f

    /**
     * Normalised, because the sun disc and halo are powers of the dot product: a direction
     * even a thousandth short of unit length raises the dot to the 6000th power and the disc
     * disappears entirely.
     *
     * The default sky is a clear high afternoon: the sun about 53 degrees up, so the light is
     * white rather than a low sunset amber, the horizon a pale blue haze and the zenith a deep
     * blue. Below the horizon the sky fades into a muted green-grey haze of distant land, which
     * is also the colour the world's fog ends in, so the far terrain, the water and the sky all
     * meet in one continuous horizon instead of at a photo-like band.
     */
    val defaultSunDirection = normalized(0.40f, 0.80f, 0.45f)
    val defaultSunColor = floatArrayOf(1.0f, 0.975f, 0.94f)
    val defaultHorizon = floatArrayOf(0.74f, 0.83f, 0.93f)
    val defaultZenith = floatArrayOf(0.20f, 0.38f, 0.68f)

    /** Radiance of the distant ground haze under the horizon, normalised like the sky. */
    val defaultHaze = floatArrayOf(0.52f, 0.60f, 0.60f)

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
        hazeColor: FloatArray = defaultHaze,
        out: FloatArray = FloatArray(3),
    ): FloatArray {
        val up = dy
        val sunDot = dx * sunDirection[0] + dy * sunDirection[1] + dz * sunDirection[2]

        // vertical gradient: deep zenith blue to pale horizon
        val t = exp(-max(up, 0.0f) * 3.4f)
        var r = zenithColor[0] + (horizonColor[0] - zenithColor[0]) * t
        var g = zenithColor[1] + (horizonColor[1] - zenithColor[1]) * t
        var b = zenithColor[2] + (horizonColor[2] - zenithColor[2]) * t

        // below the horizon the sky is the haze of distant land: at the horizon itself it still
        // matches the horizon colour, so the fog and the skybox meet without a seam
        if (up < 0.0f) {
            val k = smoothstep(0.0f, -0.35f, up)
            r += (hazeColor[0] - r) * k
            g += (hazeColor[1] - g) * k
            b += (hazeColor[2] - b) * k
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
     * The value actually stored in the RGBA16F cubemap for one texel: the relative radiance,
     * clamped to what a half float can hold. It is NOT scaled by [LUMINANCE]: Filament's
     * Skybox shader multiplies the texel by the IndirectLight intensity (pre-exposed), so an
     * absolute 8000 texel times the exposure lands at 8000 - far above 1 - and the whole sky
     * renders pure white. [LUMINANCE] is passed as the IndirectLight intensity instead.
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
        return clamp(maxOf(rgb[0], maxOf(rgb[1], rgb[2])))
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