package com.pawar.skyboundhorizon.render

import com.pawar.skyboundhorizon.world.Biome
import com.pawar.skyboundhorizon.world.Noise
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * CPU procedural PBR authoring. Every material set in Skybound is baked here at 512x512 /
 * 256x256 with a matching normal (derived from the same height field) and roughness map, so the
 * world gets real relief and micro detail instead of flat shaded primitives.
 *
 * Baking happens on a worker thread; the render thread uploads the finished arrays.
 */
class BakedMaps(
    val size: Int,
    val albedo: ByteArray,
    val normal: ByteArray,
    val roughness: ByteArray,
) {
    val byteSize: Long get() = albedo.size.toLong() + normal.size + roughness.size
}

object TextureBaker {

    private fun ss(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun c255(v: Float): Byte = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()

    private fun channels(color: Int): FloatArray = floatArrayOf(
        ((color shr 16) and 0xFF) / 255f,
        ((color shr 8) and 0xFF) / 255f,
        (color and 0xFF) / 255f,
    )

    private fun mix(a: FloatArray, b: FloatArray, t: Float, scale: Float, out: FloatArray) {
        out[0] = (a[0] + (b[0] - a[0]) * t) * scale
        out[1] = (a[1] + (b[1] - a[1]) * t) * scale
        out[2] = (a[2] + (b[2] - a[2]) * t) * scale
    }

    // ------------------------------------------------------------------ terrain

    fun terrain(biome: Biome, size: Int = 512): BakedMaps {
        val n = size * size
        val height = FloatArray(n)
        val seed = 1000 + biome.ordinal * 37
        val albedo = ByteArray(n * 4)
        val normal = ByteArray(n * 4)
        val rough = ByteArray(n * 4)
        val ca = channels(biome.paletteA)
        val cb = channels(biome.paletteB)
        val col = FloatArray(3)
        val inv = 1f / size

        for (y in 0 until size) {
            val v = (y + 0.5f) * inv
            for (x in 0 until size) {
                val u = (x + 0.5f) * inv
                val base = Noise.tileFbm(u, v, 6, seed, 5)
                val detail = Noise.tileFbm(u, v, 34, seed + 71, 4)
                val cells = Noise.tileCells(u, v, 16, seed + 19)
                var h = base * 0.72f + detail * 0.28f
                when (biome) {
                    Biome.CANYON -> h = h * 0.55f + floor(h * 9f) / 9f * 0.45f
                    Biome.VOLCANIC -> h = h * 0.5f + (1f - cells) * 0.5f
                    Biome.HIGHLANDS -> h = h * 0.6f + (1f - cells) * 0.4f
                    Biome.ISLANDS -> h = h * 0.8f + detail * 0.2f
                    else -> Unit
                }
                height[y * size + x] = h
            }
        }

        for (y in 0 until size) {
            val v = (y + 0.5f) * inv
            for (x in 0 until size) {
                val u = (x + 0.5f) * inv
                val i = y * size + x
                val h = height[i]
                val detail = Noise.tileFbm(u, v, 44, seed + 71, 3)
                val cells = Noise.tileCells(u, v, 16, seed + 19)
                val speckle = Noise.tileFbm(u, v, 96, seed + 131, 2)

                var scale = 0.84f + 0.30f * detail
                when (biome) {
                    Biome.FOREST -> {
                        val blades = Noise.tileFbm(u, v, 128, seed + 211, 2)
                        mix(ca, cb, ss(0.35f, 0.75f, h), scale * (0.72f + 0.55f * blades), col)
                    }
                    Biome.HIGHLANDS -> {
                        val rock = ss(0.55f, 0.30f, cells) * 0.85f + ss(0.62f, 0.30f, h) * 0.35f
                        mix(ca, cb, h, scale, col)
                        col[0] = col[0] * (1f - rock) + 0.32f * rock
                        col[1] = col[1] * (1f - rock) + 0.34f * rock
                        col[2] = col[2] * (1f - rock) + 0.38f * rock
                        if (speckle > 0.82f) {
                            val spark = (speckle - 0.82f) * 3.4f
                            col[0] += spark * 0.5f; col[1] += spark * 0.55f; col[2] += spark * 0.6f
                        }
                    }
                    Biome.CANYON -> {
                        val band = 0.5f + 0.5f * sin(v * 46f + h * 7f)
                        mix(ca, cb, band * 0.75f + 0.2f, scale, col)
                        val crack = ss(0.12f, 0.0f, cells)
                        col[0] *= 1f - crack * 0.35f
                        col[1] *= 1f - crack * 0.38f
                        col[2] *= 1f - crack * 0.35f
                    }
                    Biome.ISLANDS -> {
                        val grass = ss(0.52f, 0.68f, h)
                        mix(cb, ca, grass, scale, col)
                        val wet = ss(0.22f, 0.06f, h)
                        col[0] *= 1f - wet * 0.18f
                        col[1] *= 1f - wet * 0.14f
                        col[2] *= 1f - wet * 0.10f
                    }
                    Biome.AUTUMN -> {
                        val leaves = Noise.tileFbm(u, v, 24, seed + 307, 3)
                        mix(ca, cb, ss(0.3f, 0.8f, leaves), scale, col)
                    }
                    Biome.VOLCANIC -> {
                        mix(ca, cb, h * 0.6f, scale, col)
                        val ember = ss(0.22f, 0.02f, cells) * ss(0.35f, 0.75f, detail)
                        col[0] += ember * 0.95f
                        col[1] += ember * 0.28f
                        col[2] += ember * 0.06f
                    }
                    Biome.SKY -> {
                        mix(ca, cb, h, scale, col)
                        val vein = ss(0.45f, 0.4f, cells)
                        col[2] += vein * 0.06f
                    }
                }

                // cavity shading from the height field
                val shade = 0.80f + 0.34f * h
                col[0] = col[0].coerceIn(0f, 1f) * shade
                col[1] = col[1].coerceIn(0f, 1f) * shade
                col[2] = col[2].coerceIn(0f, 1f) * shade

                albedo[i * 4] = c255(col[0])
                albedo[i * 4 + 1] = c255(col[1])
                albedo[i * 4 + 2] = c255(col[2])
                albedo[i * 4 + 3] = c255(1f)

                // normal from wrapped height neighbours
                val xm = (x - 1 + size) % size
                val xp = (x + 1) % size
                val ym = (y - 1 + size) % size
                val yp = (y + 1) % size
                val dx = height[y * size + xp] - height[y * size + xm]
                val dy = height[yp * size + x] - height[ym * size + x]
                val strength = biome.normalStrength * 6.0f
                var nx = -dx * strength
                var ny = -dy * strength
                var nz = 1f
                val len = sqrt(nx * nx + ny * ny + nz * nz)
                nx /= len; ny /= len; nz /= len
                normal[i * 4] = c255(nx * 0.5f + 0.5f)
                normal[i * 4 + 1] = c255(ny * 0.5f + 0.5f)
                normal[i * 4 + 2] = c255(nz * 0.5f + 0.5f)
                normal[i * 4 + 3] = c255(1f)

                var r = biome.roughness * (0.86f + 0.26f * detail)
                if (biome == Biome.HIGHLANDS) r = mixf(r, 0.35f, ss(0.55f, 0.30f, cells))
                if (biome == Biome.VOLCANIC) r = mixf(r, 0.22f, ss(0.22f, 0.02f, cells) * 0.8f)
                if (biome == Biome.ISLANDS) r = mixf(r, 0.42f, ss(0.22f, 0.06f, h))
                r = r.coerceIn(0.05f, 1f)
                rough[i * 4] = c255(r)
                rough[i * 4 + 1] = c255(r)
                rough[i * 4 + 2] = c255(r)
                rough[i * 4 + 3] = c255(1f)
            }
        }
        return BakedMaps(size, albedo, normal, rough)
    }

    private fun mixf(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    // ------------------------------------------------------------------ foliage cards

    /** Alpha masked leaf canopy card; alpha in the albedo channel drives the mask. */
    fun canopy(biome: Biome, size: Int = 256): BakedMaps {
        val n = size * size
        val seed = 4000 + biome.ordinal * 53
        val albedo = ByteArray(n * 4)
        val normal = ByteArray(n * 4)
        val rough = ByteArray(n * 4)
        val ca = channels(biome.canopyA)
        val cb = channels(biome.canopyB)
        val col = FloatArray(3)
        val inv = 1f / size
        for (y in 0 until size) {
            val v = (y + 0.5f) * inv
            for (x in 0 until size) {
                val u = (x + 0.5f) * inv
                val i = y * size + x

                val leaf = Noise.tileCells(u, v, 11, seed)
                val clump = Noise.tileFbm(u, v, 5, seed + 13, 3)
                val fibre = Noise.tileFbm(u, v, 64, seed + 29, 2)

                var alpha = ss(0.62f, 0.30f, leaf) * ss(0.30f, 0.55f, clump)
                val edge = min(min(u, 1f - u), min(v, 1f - v))
                alpha *= ss(0.0f, 0.10f, edge)
                alpha = alpha.coerceIn(0f, 1f)

                mix(ca, cb, clump, 0.80f + 0.45f * fibre, col)
                val rim = ss(0.55f, 0.18f, leaf) * 0.25f
                col[0] += rim * 0.20f
                col[1] += rim * 0.26f
                col[2] += rim * 0.10f

                albedo[i * 4] = c255(col[0])
                albedo[i * 4 + 1] = c255(col[1])
                albedo[i * 4 + 2] = c255(col[2])
                albedo[i * 4 + 3] = c255(alpha)

                val dx = Noise.tileFbm(u + 0.004f, v, 32, seed + 61, 2) - Noise.tileFbm(u - 0.004f, v, 32, seed + 61, 2)
                val dy = Noise.tileFbm(u, v + 0.004f, 32, seed + 61, 2) - Noise.tileFbm(u, v - 0.004f, 32, seed + 61, 2)
                var nx = -dx * 22f
                var ny = -dy * 22f
                var nz = 1f
                val len = sqrt(nx * nx + ny * ny + nz * nz)
                nx /= len; ny /= len; nz /= len
                normal[i * 4] = c255(nx * 0.5f + 0.5f)
                normal[i * 4 + 1] = c255(ny * 0.5f + 0.5f)
                normal[i * 4 + 2] = c255(nz * 0.5f + 0.5f)
                normal[i * 4 + 3] = c255(1f)

                val r = (0.70f + 0.22f * fibre).coerceIn(0.1f, 1f)
                rough[i * 4] = c255(r)
                rough[i * 4 + 1] = c255(r)
                rough[i * 4 + 2] = c255(r)
                rough[i * 4 + 3] = c255(1f)
            }
        }
        return BakedMaps(size, albedo, normal, rough)
    }

    // ------------------------------------------------------------------ bark

    fun bark(size: Int = 256): BakedMaps {
        val n = size * size
        val seed = 9100
        val albedo = ByteArray(n * 4)
        val normal = ByteArray(n * 4)
        val rough = ByteArray(n * 4)
        val inv = 1f / size
        for (y in 0 until size) {
            val v = (y + 0.5f) * inv
            for (x in 0 until size) {
                val u = (x + 0.5f) * inv
                val i = y * size + x
                val ridge = Noise.tileFbm(u * 6f, v * 0.6f, 8, seed, 4)
                val fibre = Noise.tileFbm(u * 24f, v * 2f, 16, seed + 17, 3)
                val knot = ss(0.18f, 0.02f, Noise.tileCells(u, v, 5, seed + 41))

                val tone = 0.30f + 0.45f * ridge + 0.16f * fibre
                var r = tone * 0.78f
                var g = tone * 0.66f
                var b = tone * 0.52f
                r *= 1f - knot * 0.45f
                g *= 1f - knot * 0.45f
                b *= 1f - knot * 0.40f

                albedo[i * 4] = c255(r)
                albedo[i * 4 + 1] = c255(g)
                albedo[i * 4 + 2] = c255(b)
                albedo[i * 4 + 3] = c255(1f)

                val dx = Noise.tileFbm((u + 0.004f) * 6f, v * 0.6f, 8, seed, 4) - Noise.tileFbm((u - 0.004f) * 6f, v * 0.6f, 8, seed, 4)
                val dy = Noise.tileFbm(u, (v + 0.004f) * 0.6f, 8, seed, 4) - Noise.tileFbm(u, (v - 0.004f) * 0.6f, 8, seed, 4)
                var nx = -dx * 60f
                var ny = -dy * 60f
                var nz = 1f
                val len = sqrt(nx * nx + ny * ny + nz * nz)
                nx /= len; ny /= len; nz /= len
                normal[i * 4] = c255(nx * 0.5f + 0.5f)
                normal[i * 4 + 1] = c255(ny * 0.5f + 0.5f)
                normal[i * 4 + 2] = c255(nz * 0.5f + 0.5f)
                normal[i * 4 + 3] = c255(1f)

                val rGh = (0.82f + 0.12f * fibre).coerceIn(0f, 1f)
                rough[i * 4] = c255(rGh)
                rough[i * 4 + 1] = c255(rGh)
                rough[i * 4 + 2] = c255(rGh)
                rough[i * 4 + 3] = c255(1f)
            }
        }
        return BakedMaps(size, albedo, normal, rough)
    }

    // ------------------------------------------------------------------ plumage

    /** Layered feather scallops for the bird: rows of overlapping plates with barb striations. */
    fun plumage(size: Int = 512): BakedMaps {
        val n = size * size
        val seed = 5501
        val albedo = ByteArray(n * 4)
        val normal = ByteArray(n * 4)
        val rough = ByteArray(n * 4)
        val inv = 1f / size
        val rows = 16f
        for (y in 0 until size) {
            val v = (y + 0.5f) * inv
            for (x in 0 until size) {
                val u = (x + 0.5f) * inv
                val i = y * size + x

                val rv = v * rows
                val row = floor(rv)
                val fv = rv - row
                val uu = u * (5f + (row.toInt() % 3)) + row * 0.37f
                val fu = uu - floor(uu)

                // scalloped feather edges
                val curve = 0.5f - 0.5f * kotlin.math.cos(fu * Math.PI.toFloat() * 2f)
                val edge = ss(0.55f, 1.0f, fv + curve * 0.28f)
                val dark = edge * 0.45f

                val barb = 0.5f + 0.5f * sin(fu * 78f + row * 1.7f)
                val noise = Noise.tileFbm(u * 4f, v * 4f, 16, seed, 3)

                var tone = 0.72f + 0.20f * barb + 0.10f * noise - dark
                val sheen = ss(0.35f, 0.05f, abs(fv - 0.32f)) * 0.18f
                // neutral plumage: the bird's vertex colours decide the actual palette
                var r = tone + sheen * 0.32f
                var g = tone + sheen * 0.42f
                var b = tone + sheen * 0.58f

                albedo[i * 4] = c255(r)
                albedo[i * 4 + 1] = c255(g)
                albedo[i * 4 + 2] = c255(b)
                albedo[i * 4 + 3] = c255(1f)

                var nx = -(barb - 0.5f) * 0.55f
                var ny = (edge - 0.35f) * 0.8f
                var nz = 1f
                val len = sqrt(nx * nx + ny * ny + nz * nz)
                nx /= len; ny /= len; nz /= len
                normal[i * 4] = c255(nx * 0.5f + 0.5f)
                normal[i * 4 + 1] = c255(ny * 0.5f + 0.5f)
                normal[i * 4 + 2] = c255(nz * 0.5f + 0.5f)
                normal[i * 4 + 3] = c255(1f)

                val rGh = (0.44f + 0.22f * noise + dark * 0.25f).coerceIn(0f, 1f)
                rough[i * 4] = c255(rGh)
                rough[i * 4 + 1] = c255(rGh)
                rough[i * 4 + 2] = c255(rGh)
                rough[i * 4 + 3] = c255(1f)
            }
        }
        return BakedMaps(size, albedo, normal, rough)
    }

    // ------------------------------------------------------------------ water

    fun waterNormal(size: Int = 256): BakedMaps {
        val n = size * size
        val seed = 7717
        val height = FloatArray(n)
        val inv = 1f / size
        for (y in 0 until size) {
            val v = (y + 0.5f) * inv
            for (x in 0 until size) {
                val u = (x + 0.5f) * inv
                height[y * size + x] =
                    0.55f * Noise.tileFbm(u, v, 5, seed, 4) +
                        0.30f * Noise.tileFbm(u, v, 11, seed + 31, 3) +
                        0.15f * Noise.tileFbm(u, v, 23, seed + 67, 2)
            }
        }
        val blank = ByteArray(n * 4)
        val normal = ByteArray(n * 4)
        val rough = ByteArray(n * 4)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val i = y * size + x
                val xm = (x - 1 + size) % size
                val xp = (x + 1) % size
                val ym = (y - 1 + size) % size
                val yp = (y + 1) % size
                val dx = height[y * size + xp] - height[y * size + xm]
                val dy = height[yp * size + x] - height[ym * size + x]
                var nx = -dx * 26f
                var ny = -dy * 26f
                var nz = 1f
                val len = sqrt(nx * nx + ny * ny + nz * nz)
                nx /= len; ny /= len; nz /= len
                normal[i * 4] = c255(nx * 0.5f + 0.5f)
                normal[i * 4 + 1] = c255(ny * 0.5f + 0.5f)
                normal[i * 4 + 2] = c255(nz * 0.5f + 0.5f)
                normal[i * 4 + 3] = c255(1f)

                val r = (0.05f + 0.10f * (1f - height[i])).coerceIn(0f, 1f)
                rough[i * 4] = c255(r)
                rough[i * 4 + 1] = c255(r)
                rough[i * 4 + 2] = c255(r)
                rough[i * 4 + 3] = c255(1f)
                blank[i * 4 + 3] = c255(1f)
            }
        }
        return BakedMaps(size, blank, normal, rough)
    }

    /** Soft round particle sprite (white, radial falloff). */
    fun sparkle(size: Int = 64): BakedMaps {
        val n = size * size
        val albedo = ByteArray(n * 4)
        val normal = ByteArray(n * 4)
        val rough = ByteArray(n * 4)
        val c = (size - 1) * 0.5f
        for (y in 0 until size) {
            for (x in 0 until size) {
                val i = y * size + x
                val dx = (x - c) / c
                val dy = (y - c) / c
                val d = sqrt(dx * dx + dy * dy).coerceIn(0f, 1f)
                val a = (1f - d).let { it * it }
                albedo[i * 4] = c255(1f)
                albedo[i * 4 + 1] = c255(1f)
                albedo[i * 4 + 2] = c255(1f)
                albedo[i * 4 + 3] = c255(a)
                normal[i * 4 + 2] = c255(1f)
                normal[i * 4 + 3] = c255(1f)
                rough[i * 4 + 3] = c255(1f)
            }
        }
        return BakedMaps(size, albedo, normal, rough)
    }

    fun maxAnisotropy(): Float = 8f

    fun clampUnit(v: Float): Float = max(-1f, min(1f, v))
}