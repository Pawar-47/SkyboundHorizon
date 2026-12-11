package com.pawar.skyboundhorizon.world

import kotlin.math.floor

/**
 * Deterministic, allocation-free value noise. Everything in the world is derived from this:
 * terrain, biome placement, texture baking and object scattering, so a single seed reproduces
 * the whole planet.
 */
object Noise {

    fun hash(x: Int, y: Int, seed: Int): Int {
        var h = x * 374761393 + y * 668265263 + seed * 1442695041
        h = (h xor (h ushr 13)) * 1274126177
        return h xor (h ushr 16)
    }

    /** Uniform value in [0,1). */
    fun rand(x: Int, y: Int, seed: Int): Float = (hash(x, y, seed) ushr 8) * (1.0f / 16777216.0f)

    fun value(x: Float, y: Float, seed: Int): Float {
        val xi = floor(x).toInt()
        val yi = floor(y).toInt()
        val fx = x - xi
        val fy = y - yi
        val u = fx * fx * (3.0f - 2.0f * fx)
        val v = fy * fy * (3.0f - 2.0f * fy)

        val a = rand(xi, yi, seed)
        val b = rand(xi + 1, yi, seed)
        val c = rand(xi, yi + 1, seed)
        val d = rand(xi + 1, yi + 1, seed)

        val ab = a + (b - a) * u
        val cd = c + (d - c) * u
        return ab + (cd - ab) * v
    }

    fun fbm(x: Float, y: Float, seed: Int, octaves: Int, lacunarity: Float = 2.03f, gain: Float = 0.5f): Float {
        var amp = 0.5f
        var freq = 1.0f
        var sum = 0.0f
        var norm = 0.0f
        for (o in 0 until octaves) {
            // rotate each octave to hide the lattice alignment of value noise
            val angle = o * 0.73f
            val ca = kotlin.math.cos(angle)
            val sa = kotlin.math.sin(angle)
            val px = (x * ca - y * sa) * freq
            val py = (x * sa + y * ca) * freq
            sum += amp * value(px, py, seed + o * 131)
            norm += amp
            amp *= gain
            freq *= lacunarity
        }
        return if (norm > 0.0f) sum / norm else 0.0f
    }

    /** Ridged multifractal in [0,1]; sharp crests, good for mountains. */
    fun ridged(x: Float, y: Float, seed: Int, octaves: Int): Float {
        var amp = 0.5f
        var freq = 1.0f
        var sum = 0.0f
        var norm = 0.0f
        for (o in 0 until octaves) {
            val n = value(x * freq, y * freq, seed + o * 977)
            val r = 1.0f - kotlin.math.abs(n * 2.0f - 1.0f)
            sum += amp * r * r
            norm += amp
            amp *= 0.5f
            freq *= 2.07f
        }
        return if (norm > 0.0f) sum / norm else 0.0f
    }

    // ---- tileable variants, used by the texture baker (u,v in [0,1)) ----

    private fun wrap(i: Int, p: Int): Int {
        val m = i % p
        return if (m < 0) m + p else m
    }

    fun tileValue(x: Float, y: Float, period: Int, seed: Int): Float {
        val xi = floor(x).toInt()
        val yi = floor(y).toInt()
        val fx = x - xi
        val fy = y - yi
        val u = fx * fx * (3.0f - 2.0f * fx)
        val v = fy * fy * (3.0f - 2.0f * fy)

        val x0 = wrap(xi, period)
        val x1 = wrap(xi + 1, period)
        val y0 = wrap(yi, period)
        val y1 = wrap(yi + 1, period)

        val a = rand(x0, y0, seed)
        val b = rand(x1, y0, seed)
        val c = rand(x0, y1, seed)
        val d = rand(x1, y1, seed)

        val ab = a + (b - a) * u
        val cd = c + (d - c) * u
        return ab + (cd - ab) * v
    }

    /** Seamless fbm over the unit square. */
    fun tileFbm(u: Float, v: Float, basePeriod: Int, seed: Int, octaves: Int): Float {
        var amp = 0.5f
        var sum = 0.0f
        var norm = 0.0f
        var period = basePeriod
        for (o in 0 until octaves) {
            sum += amp * tileValue(u * period, v * period, period, seed + o * 313)
            norm += amp
            amp *= 0.5f
            period *= 2
        }
        return if (norm > 0.0f) sum / norm else 0.0f
    }

    /** Seamless cellular (Worley) noise over the unit square, F1 distance in [0,1]. */
    fun tileCells(u: Float, v: Float, cells: Int, seed: Int): Float {
        val x = u * cells
        val y = v * cells
        val xi = floor(x).toInt()
        val yi = floor(y).toInt()
        var best = 8.0f
        for (dy in -1..1) {
            for (dx in -1..1) {
                val cx = xi + dx
                val cy = yi + dy
                val wx = wrap(cx, cells)
                val wy = wrap(cy, cells)
                val px = cx + rand(wx, wy, seed)
                val py = cy + rand(wx, wy, seed + 7919)
                val ddx = px - x
                val ddy = py - y
                val d = ddx * ddx + ddy * ddy
                if (d < best) best = d
            }
        }
        return kotlin.math.sqrt(best).coerceIn(0.0f, 1.0f)
    }
}