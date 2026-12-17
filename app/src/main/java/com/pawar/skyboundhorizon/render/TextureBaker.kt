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
                    // the meadow is nearly flat turf with only a little relief
                    Biome.MEADOW -> h = h * 0.85f + detail * 0.15f
                    // the wood gets an uneven, root-turned floor
                    Biome.FOREST -> h = h * 0.60f + (1f - cells) * 0.40f
                    // the range is broken stone: sharp plates with deep cracks between them
                    Biome.MOUNTAIN -> h = h * 0.35f + (1f - cells) * 0.65f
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
                    Biome.MEADOW -> {
                        // turf with individual blades, and a scatter of small meadow flowers
                        val blades = Noise.tileFbm(u, v, 128, seed + 211, 2)
                        val fine = Noise.tileCells(u, v, 44, seed + 307)
                        mix(ca, cb, ss(0.30f, 0.78f, h), scale * (0.70f + 0.58f * blades), col)
                        // dry patches where the sun has burned the grass
                        val dry = ss(0.62f, 0.86f, Noise.tileFbm(u, v, 7, seed + 419, 2))
                        col[0] = mixf(col[0], 0.46f, dry * 0.35f)
                        col[1] = mixf(col[1], 0.44f, dry * 0.32f)
                        col[2] = mixf(col[2], 0.24f, dry * 0.30f)
                        // flower heads: tiny bright cells on the finest lattice
                        if (fine < 0.11f) {
                            val petal = if (fine < 0.055f) 0f else 1f
                            col[0] = col[0] * 0.35f + (if (petal == 0f) 0.96f else 0.92f) * 0.65f
                            col[1] = col[1] * 0.35f + (if (petal == 0f) 0.94f else 0.86f) * 0.65f
                            col[2] = col[2] * 0.35f + (if (petal == 0f) 0.68f else 0.28f) * 0.65f
                        }
                    }
                    Biome.FOREST -> {
                        // leaf litter and moss: dark silt broken by patches of green
                        val litter = Noise.tileCells(u, v, 26, seed + 223)
                        val moss = ss(0.55f, 0.85f, Noise.tileFbm(u, v, 9, seed + 311, 3))
                        mix(ca, cb, ss(0.35f, 0.72f, h), scale, col)
                        col[0] = col[0] * (1f - moss * 0.42f) + 0.20f * moss * 0.42f
                        col[1] = col[1] * (1f - moss * 0.42f) + 0.42f * moss * 0.42f
                        col[2] = col[2] * (1f - moss * 0.42f) + 0.17f * moss * 0.42f
                        // fallen leaves catching the light
                        if (litter < 0.10f) {
                            col[0] = mixf(col[0], 0.62f, 0.55f)
                            col[1] = mixf(col[1], 0.46f, 0.55f)
                            col[2] = mixf(col[2], 0.20f, 0.55f)
                        }
                    }
                    Biome.MOUNTAIN -> {
                        // grey plates, dark cracks, and snow lying in the hollows
                        val plate = ss(0.55f, 0.28f, cells)
                        mix(ca, cb, h * 0.75f, scale, col)
                        col[0] = col[0] * (1f - plate * 0.30f) + 0.30f * plate * 0.30f
                        col[1] = col[1] * (1f - plate * 0.30f) + 0.31f * plate * 0.30f
                        col[2] = col[2] * (1f - plate * 0.30f) + 0.34f * plate * 0.30f
                        // snow collects where the surface dips, and sparkles at the crests
                        val snow = ss(0.34f, 0.62f, h + 0.18f * Noise.tileFbm(u, v, 6, seed + 733, 3))
                        col[0] = mixf(col[0], 0.94f, snow * 0.88f)
                        col[1] = mixf(col[1], 0.96f, snow * 0.88f)
                        col[2] = mixf(col[2], 0.99f, snow * 0.88f)
                        if (speckle > 0.85f && snow < 0.4f) {
                            val spark = (speckle - 0.85f) * 3.2f
                            col[0] += spark * 0.5f; col[1] += spark * 0.52f; col[2] += spark * 0.55f
                        }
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
                // snow and wet stone are far smoother than the grass or the litter around them
                if (biome == Biome.MOUNTAIN) {
                    val snow = ss(0.34f, 0.62f, h + 0.18f * Noise.tileFbm(u, v, 6, seed + 733, 3))
                    r = mixf(r, 0.30f, snow * 0.9f)
                    r = mixf(r, 0.62f, ss(0.55f, 0.28f, cells) * 0.5f)
                }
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