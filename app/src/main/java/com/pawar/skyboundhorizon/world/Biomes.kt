package com.pawar.skyboundhorizon.world

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * The seven regions of the horizon. Palette values are sRGB, used by the texture baker;
 * the tint is the per-vertex multiplier blended across biome borders.
 */
enum class Biome(
    val displayName: String,
    val accent: Int,
    val paletteA: Int,
    val paletteB: Int,
    val canopyA: Int,
    val canopyB: Int,
    val tintR: Float,
    val tintG: Float,
    val tintB: Float,
    val roughness: Float,
    val normalStrength: Float,
    val treeDensity: Float,
    val rockDensity: Float,
) {
    FOREST(
        "Emerald Forest", 0xFF6BE39A.toInt(),
        0xFF3E6B34.toInt(), 0xFF6E9B45.toInt(),
        0xFF2F6B33.toInt(), 0xFF74B24A.toInt(),
        0.92f, 1.06f, 0.90f, 0.86f, 1.0f, 0.80f, 0.35f
    ),
    HIGHLANDS(
        "Frozen Highlands", 0xFFBEE7FF.toInt(),
        0xFFB9C6D4.toInt(), 0xFFF2F7FC.toInt(),
        0xFF4C6A55.toInt(), 0xFF7E9C8A.toInt(),
        1.02f, 1.04f, 1.10f, 0.62f, 1.15f, 0.22f, 0.60f
    ),
    CANYON(
        "Ochre Canyon", 0xFFFFB15E.toInt(),
        0xFF9C5B2E.toInt(), 0xFFD79A5A.toInt(),
        0xFF7D6A38.toInt(), 0xFFB39A56.toInt(),
        1.10f, 0.95f, 0.82f, 0.94f, 0.95f, 0.10f, 0.55f
    ),
    ISLANDS(
        "Tropical Isles", 0xFF63E6D2.toInt(),
        0xFFD8C48A.toInt(), 0xFF8FBE58.toInt(),
        0xFF2E7D4F.toInt(), 0xFF63B86A.toInt(),
        1.00f, 1.04f, 0.96f, 0.78f, 0.85f, 0.62f, 0.20f
    ),
    AUTUMN(
        "Amber Valley", 0xFFFFA94D.toInt(),
        0xFF7A5228.toInt(), 0xFFC97A2E.toInt(),
        0xFFB4552A.toInt(), 0xFFE0A03C.toInt(),
        1.10f, 0.98f, 0.86f, 0.88f, 1.0f, 0.66f, 0.30f
    ),
    VOLCANIC(
        "Volcanic Reach", 0xFFFF6B4A.toInt(),
        0xFF332B2A.toInt(), 0xFF6B4A40.toInt(),
        0xFF2C2320.toInt(), 0xFF5A3B31.toInt(),
        0.92f, 0.86f, 0.86f, 0.74f, 1.25f, 0.08f, 0.70f
    ),
    SKY(
        "Sky Kingdom", 0xFFD8C8FF.toInt(),
        0xFFC9D6E8.toInt(), 0xFFF4F8FF.toInt(),
        0xFF7FBFC9.toInt(), 0xFFB7E3E8.toInt(),
        1.05f, 1.05f, 1.12f, 0.55f, 1.10f, 0.24f, 0.45f
    );

    companion object {
        /** Cached once: enum values() allocates a fresh array on every call. */
        val all: Array<Biome> = values()
        val COUNT = all.size
    }
}

/**
 * Continuous biome field: two warped low frequency noise channels place every point on a
 * "biome plane", and the weights are gaussian falloffs around seven anchors, so regions are
 * blobby continents that blend over hundreds of metres instead of hard seams.
 */
class BiomeField(private val seed: Int = 1337) {

    private val anchorsU = floatArrayOf(0.50f, 0.50f, 0.86f, 0.86f, 0.50f, 0.14f, 0.14f)
    private val anchorsV = floatArrayOf(0.50f, 0.12f, 0.32f, 0.72f, 0.90f, 0.72f, 0.32f)
    private val scratch = FloatArray(Biome.COUNT)

    fun weights(x: Float, z: Float, out: FloatArray) {
        val warpX = Noise.fbm(x * 0.00085f, z * 0.00085f, seed + 11, 3) - 0.5f
        val warpZ = Noise.fbm(x * 0.00085f + 37.1f, z * 0.00085f - 19.7f, seed + 23, 3) - 0.5f

        val u = 0.5f + 0.62f * (Noise.fbm(x * 0.00032f + warpX * 0.9f, z * 0.00032f + warpZ * 0.9f, seed + 31, 3) - 0.5f)
        val v = 0.5f + 0.62f * (Noise.fbm(x * 0.00029f - warpZ * 0.8f, z * 0.00029f + warpX * 0.8f, seed + 47, 3) - 0.5f)

        var total = 0.0f
        for (i in 0 until Biome.COUNT) {
            val du = u - anchorsU[i]
            val dv = v - anchorsV[i]
            val d2 = du * du + dv * dv
            val w = exp(-d2 * 17.0f)
            out[i] = w
            total += w
        }
        if (total <= 0.00001f) {
            out.fill(1.0f / Biome.COUNT)
        } else {
            val inv = 1.0f / total
            for (i in 0 until Biome.COUNT) out[i] *= inv
        }
    }

    fun dominant(x: Float, z: Float): Int {
        weights(x, z, scratch)
        var best = 0
        var bestW = -1.0f
        for (i in 0 until Biome.COUNT) {
            if (scratch[i] > bestW) {
                bestW = scratch[i]
                best = i
            }
        }
        return best
    }

    fun height(x: Float, z: Float): Float {
        weights(x, z, scratch)
        var h = 0.0f
        for (i in 0 until Biome.COUNT) {
            val w = scratch[i]
            if (w > 0.002f) h += w * rawHeight(i, x, z)
        }
        return h
    }

    /** [out] = height, blended biome tint r/g/b. */
    fun sample(x: Float, z: Float, out: FloatArray) {
        weights(x, z, scratch)
        var h = 0.0f
        var r = 0.0f
        var g = 0.0f
        var b = 0.0f
        for (i in 0 until Biome.COUNT) {
            val w = scratch[i]
            if (w > 0.002f) {
                h += w * rawHeight(i, x, z)
                val biome = Biome.all[i]
                r += w * biome.tintR
                g += w * biome.tintG
                b += w * biome.tintB
            }
        }
        out[0] = h
        out[1] = r
        out[2] = g
        out[3] = b
    }

    /** Normalised surface normal into [out]. */
    fun normal(x: Float, z: Float, out: FloatArray) {
        val e = 1.6f
        val hl = height(x - e, z)
        val hr = height(x + e, z)
        val hd = height(x, z - e)
        val hu = height(x, z + e)
        val nx = (hl - hr) / (2.0f * e)
        val nz = (hd - hu) / (2.0f * e)
        val len = sqrt(nx * nx + 1.0f + nz * nz)
        out[0] = nx / len
        out[1] = 1.0f / len
        out[2] = nz / len
    }

    private fun rawHeight(biome: Int, x: Float, z: Float): Float = when (biome) {
        0 -> 34.0f + 15.0f * Noise.fbm(x * 0.0031f, z * 0.0031f, seed + 101, 4) +
            9.0f * Noise.ridged(x * 0.0016f, z * 0.0016f, seed + 103, 3)

        1 -> 62.0f + 46.0f * Noise.ridged(x * 0.0019f, z * 0.0019f, seed + 107, 4) +
            10.0f * Noise.fbm(x * 0.0052f, z * 0.0052f, seed + 109, 3)

        2 -> {
            val base = 24.0f + 30.0f * Noise.fbm(x * 0.0021f, z * 0.0021f, seed + 113, 4)
            val step = 13.0f
            val terrace = kotlin.math.floor(base / step) * step
            12.0f + terrace * 0.72f + (base - terrace) * 0.38f
        }

        3 -> {
            val rise = Noise.fbm(x * 0.0026f, z * 0.0026f, seed + 127, 4)
            val island = Noise.ridged(x * 0.0034f, z * 0.0034f, seed + 131, 3)
            6.0f + 34.0f * max(0.0f, rise - 0.46f) * 2.6f + 10.0f * island * max(0.0f, rise - 0.5f)
        }

        4 -> 40.0f + 18.0f * Noise.fbm(x * 0.0024f, z * 0.0024f, seed + 137, 4) +
            11.0f * Noise.ridged(x * 0.0013f, z * 0.0013f, seed + 139, 3)

        5 -> {
            val cone = Noise.fbm(x * 0.0028f, z * 0.0028f, seed + 149, 4).pow(1.8f)
            40.0f + 78.0f * cone + 13.0f * Noise.ridged(x * 0.0042f, z * 0.0042f, seed + 151, 3)
        }

        else -> {
            val spire = Noise.fbm(x * 0.0034f, z * 0.0034f, seed + 157, 3).pow(3.0f)
            92.0f + 52.0f * Noise.ridged(x * 0.0015f, z * 0.0015f, seed + 163, 3) + 44.0f * spire
        }
    }

    /** Roughness of the biome mix at a point, used to fade foliage and detail. */
    fun blendFactor(x: Float, z: Float): Float {
        weights(x, z, scratch)
        var s = 0.0f
        for (i in 0 until Biome.COUNT) s += scratch[i] * scratch[i]
        return min(1.0f, max(0.0f, s))
    }

    fun slopeAt(x: Float, z: Float): Float {
        val n = FloatArray(3)
        normal(x, z, n)
        return 1.0f - abs(n[1])
    }
}


/**
 * Words for the Encyclopedia and the Sky map: one line on each region and its danger.
 * Kept out of [Biome] so the enum stays the tight data record the baker reads.
 */
object BiomeLore {

    fun text(biome: Biome): String = when (biome) {
        Biome.FOREST ->
            "A green sea of broad canopies and warm thermals. The gentlest sky to learn the wing in."
        Biome.HIGHLANDS ->
            "Thin, cold air above a snow line of ridged peaks. Speed bleeds away in the climbs."
        Biome.CANYON ->
            "Terracotta terraces and dry gorges that throw hard, lifting air at the nosing faces."
        Biome.ISLANDS ->
            "Low green isles in a warm sea. Long glides between islands with little height to lose."
        Biome.AUTUMN ->
            "Amber valleys under ochre ridges, steady winds and open air for wide turns."
        Biome.VOLCANIC ->
            "Dark cones, ash and an ember glow in the cracks. Drakes nest in the tall air here."
        Biome.SKY ->
            "Wind carved spires high above the others, the thinnest air and the longest falls."
    }

    fun hazard(biome: Biome): String = when (biome) {
        Biome.FOREST -> "Dense canopy: stay clear of the treetops."
        Biome.HIGHLANDS -> "Ridged peaks: keep 60 m over the snow."
        Biome.CANYON -> "Terrace walls: sharp turns between bands."
        Biome.ISLANDS -> "Sea level: the islands sit low."
        Biome.AUTUMN -> "Open ridges: crosswinds over the crests."
        Biome.VOLCANIC -> "Drake nests: roll through every strike."
        Biome.SKY -> "Spires and thin air: climb early."
    }

    fun compass(biome: Biome): String = when (biome) {
        Biome.FOREST -> "Centre"
        Biome.HIGHLANDS -> "Far north"
        Biome.CANYON -> "North-east"
        Biome.ISLANDS -> "South-east"
        Biome.AUTUMN -> "Far south"
        Biome.VOLCANIC -> "South-west"
        Biome.SKY -> "North-west"
    }
}
