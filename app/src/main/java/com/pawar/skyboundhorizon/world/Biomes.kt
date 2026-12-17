package com.pawar.skyboundhorizon.world

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The one landscape of Skybound Horizon: open meadow, deep green wood, and the mountain range
 * that climbs out of them. Palette values are sRGB and are read by the texture baker; the tint
 * is the per-vertex multiplier blended across the borders, so no region ends in a hard seam.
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
    MEADOW(
        "Sunlit Meadow", 0xFF9FE07A.toInt(),
        0xFF6D8F3C.toInt(), 0xFFB0C962.toInt(),
        0xFF3E7A3A.toInt(), 0xFF79B44E.toInt(),
        // a natural sunlit green: the grass set already has the hue, the tint only warms it
        0.97f, 1.03f, 0.90f, 0.84f, 0.80f, 0.20f, 0.12f
    ),
    FOREST(
        "Greenwood", 0xFF4FB86A.toInt(),
        0xFF4A3A26.toInt(), 0xFF7A6444.toInt(),
        0xFF245C2E.toInt(), 0xFF5C9B45.toInt(),
        // deep, cool green under the canopy, so the wood reads darker than the open meadow
        0.72f, 0.84f, 0.66f, 0.92f, 1.10f, 0.95f, 0.22f
    ),
    MOUNTAIN(
        "Cloudpeak Range", 0xFFD2DEEE.toInt(),
        0xFF8C8B86.toInt(), 0xFFEDF2F8.toInt(),
        0xFF35503C.toInt(), 0xFF6A8A64.toInt(),
        // the range is bare rock and snow: its tint stays neutral, only a touch cool
        0.95f, 0.97f, 1.02f, 0.56f, 1.30f, 0.08f, 0.80f
    );

    companion object {
        /** Cached once: enum values() allocates a fresh array on every call. */
        val all: Array<Biome> = values()
        val COUNT = all.size
    }
}

/**
 * Continuous field over the single valley: two warped low frequency noise channels place every
 * point on a "region plane", and the weights are gaussian falloffs around three anchors, so the
 * meadow, the wood and the range are blobby continents that blend over hundreds of metres rather
 * than meeting in a seam. The meadow is the widest anchor, so most of a flight is over open grass
 * with the treeline and then the snow line rising out of it.
 */
class BiomeField(private val seed: Int = 1337) {

    // Anchors in the region plane. The warp only reaches about u 0.34..0.65, v 0.33..0.66,
    // so all three sit inside that reach and the meadow, centred on the valley, is the widest.
    private val anchorsU = floatArrayOf(0.57f, 0.43f, 0.44f)
    private val anchorsV = floatArrayOf(0.415f, 0.40f, 0.54f)
    private val anchorWeight = floatArrayOf(1.40f, 1.00f, 1.00f)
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
            val w = exp(-d2 * 16.0f) * anchorWeight[i]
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

    /** [out] = height, blended region tint r/g/b. */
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
        // Meadow: pasture that dips into shallow lakes and folds into low, soft hills.
        0 -> -6.0f + 32.0f * Noise.fbm(x * 0.0019f, z * 0.0019f, seed + 101, 4) +
            7.0f * Noise.ridged(x * 0.0013f, z * 0.0013f, seed + 103, 2)

        // Greenwood: rolling wooded hills under a closed canopy.
        1 -> 42.0f + 26.0f * Noise.fbm(x * 0.0027f, z * 0.0027f, seed + 107, 4) +
            15.0f * Noise.ridged(x * 0.0016f, z * 0.0016f, seed + 109, 3)

        // Cloudpeaks: sharp ridges, bare faces and snow far above the treeline.
        else -> 92.0f + 104.0f * Noise.ridged(x * 0.00135f, z * 0.00135f, seed + 113, 4) +
            30.0f * Noise.fbm(x * 0.0038f, z * 0.0038f, seed + 127, 3)
    }

    /** Roughness of the region mix at a point, used to fade foliage and detail. */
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

    /**
     * Strength of the updraft at a point, 0..1. Warm air climbs the mountain faces: the higher
     * and steeper the ground, the harder it lifts, and a slow gust noise keeps the columns
     * uneven. This is what makes the range flyable instead of a wall to avoid.
     */
    fun thermal(x: Float, z: Float): Float {
        // only the range throws lift: the gate follows the mountain's share of the blend, so the
        // meadow and the wood, where the rock weight is tiny, stay dead air
        val mix = FloatArray(Biome.COUNT)
        weights(x, z, mix)
        val gate = ((mix[Biome.MOUNTAIN.ordinal] - 0.25f) / 0.25f).coerceIn(0f, 1f)
        if (gate <= 0f) return 0f
        val h = height(x, z)
        if (h < 55f) return 0f
        val n = FloatArray(3)
        normal(x, z, n)
        // steepness is the rise of the face per metre of ground: |dh| rather than the normal's
        // squared tilt, so a shoulder the height blend has smoothed out still throws real lift
        val steepness = sqrt(n[0] * n[0] + n[2] * n[2]) / n[1].coerceAtLeast(0.05f)
        val rise = ((h - 55f) / 150f).coerceIn(0f, 1f)
        val gust = Noise.fbm(x * 0.0042f, z * 0.0042f, seed + 401, 2)
        val lift = gate * (steepness * 6.0f).coerceAtMost(1f) *
            (0.45f + 0.55f * rise) * (0.60f + 0.75f * gust)
        return lift.coerceIn(0f, 1f)
    }
}

/**
 * Words for the field guide and the map: one line on each region and what it asks of a wing.
 * Kept out of [Biome] so the enum stays the tight data record the baker reads.
 */
object BiomeLore {

    fun text(biome: Biome): String = when (biome) {
        Biome.MEADOW ->
            "Open grass in long warm folds with lakes in the low ground. Gentle air, and room to learn the wing."
        Biome.FOREST ->
            "Old broadleaf wood: a closed canopy, dark trunks, silt underfoot. Whatever lift there is dies in the trees."
        Biome.MOUNTAIN ->
            "Bare ridge after bare ridge, snow above the treeline. The faces throw hard lifting air at every crest."
    }

    fun hazard(biome: Biome): String = when (biome) {
        Biome.MEADOW -> "Quiet air: almost no lift, so keep your height for the climb ahead."
        Biome.FOREST -> "Canopy: stay clear of the crowns, they give no second chance."
        Biome.MOUNTAIN -> "Ridges at the snow line: bank through the saddles, never into the face."
    }

    fun compass(biome: Biome): String = when (biome) {
        Biome.MEADOW -> "Below and behind"
        Biome.FOREST -> "Around the meadow"
        Biome.MOUNTAIN -> "Beyond the treeline"
    }

    /** What each region is for, in one line, for the map panel. */
    fun role(biome: Biome): String = when (biome) {
        Biome.MEADOW -> "Low shards and the first gates · the easiest air"
        Biome.FOREST -> "Gates through the canopy · the tightest turns"
        Biome.MOUNTAIN -> "Thermals and the highest gates · the longest climbs"
    }
}