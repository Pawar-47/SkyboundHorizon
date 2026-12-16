package com.pawar.skyboundhorizon.render

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Radiance (.hdr) HDRI sky, as pure math with no Filament objects.
 *
 * The CI builds an equirectangular Radiance file from the EveningSky HDRI and ships it in the
 * APK; here it is decoded, sampled into the same six-face cubemap layout the procedural sky
 * uses, and normalised so the upper hemisphere averages to 1.0: [SkySystem] then scales it by
 * [SkyModel.LUMINANCE] exactly like its own sky, and [SkyModel.clamp] keeps the Sun inside the
 * half-float range. The brightest texel gives the sun direction and colour, and the horizon and
 * zenith samples drive fog and UI tinting, so the whole atmosphere comes from one real image.
 *
 * Kept free of Android imports so the JVM tests can decode and sample synthetic HDRIs.
 */
object HdriSky {

    class Image(val width: Int, val height: Int, val rgb: FloatArray)

    class Data(
        val faces: FloatArray,
        val sunDirection: FloatArray,
        val sunColor: FloatArray,
        val horizon: FloatArray,
        val zenith: FloatArray,
        val meanLuminance: Float,
    )

    private const val TAU = (2.0 * PI).toFloat()

    /** Decodes a Radiance HDR (RGBE) file, flat or run-length encoded. Null if malformed. */
    fun decode(bytes: ByteArray): Image? {
        var pos = 0
        fun nextLine(): String? {
            if (pos >= bytes.size) return null
            val start = pos
            while (pos < bytes.size && bytes[pos] != '\n'.code.toByte()) pos++
            val end = pos
            if (pos < bytes.size) pos++
            var e = end
            if (e > start && bytes[e - 1] == '\r'.code.toByte()) e--
            return String(bytes, start, e - start, Charsets.ISO_8859_1).trim()
        }

        val magic = nextLine() ?: return null
        if (!magic.startsWith("#?")) return null
        var resolution: String? = null
        while (true) {
            val line = nextLine() ?: break
            if (line.isEmpty()) {
                resolution = nextLine()
                break
            }
        }
        val res = resolution ?: return null
        val tokens = res.split(Regex("\\s+"))
        if (tokens.size < 4) return null
        val axis0 = tokens[0]
        val axis1 = tokens[2]
        if (axis0.length < 2 || axis1.length < 2) return null
        if (axis0[1] != 'Y' || axis1[1] != 'X') return null
        val height = tokens[1].toIntOrNull() ?: return null
        val width = tokens[3].toIntOrNull() ?: return null
        if (width <= 0 || height <= 0 || width > 8192 || height > 4096) return null
        val topDown = axis0[0] == '-'

        val rgb = FloatArray(width * height * 3)
        val scan = ByteArray(width * 4)
        var offset = pos

        for (y in 0 until height) {
            if (offset + 4 > bytes.size) break
            val r = bytes[offset].toInt() and 0xFF
            val g = bytes[offset + 1].toInt() and 0xFF
            val b = bytes[offset + 2].toInt() and 0xFF
            val e = bytes[offset + 3].toInt() and 0xFF
            val scanWidth = (b shl 8) or e
            if (r == 2 && g == 2 && scanWidth == width) {
                // new-style RLE: four channels of runs, then literals
                offset += 4
                for (c in 0 until 4) {
                    var x = 0
                    while (x < width && offset < bytes.size) {
                        val count = bytes[offset++].toInt() and 0xFF
                        if (count == 0) break
                        if (count > 128) {
                            val n = count - 128
                            if (offset >= bytes.size) break
                            val value = bytes[offset++]
                            val end = minOf(width, x + n)
                            while (x < end) {
                                scan[x * 4 + c] = value
                                x++
                            }
                        } else {
                            val n = minOf(width - x, count, bytes.size - offset)
                            for (i in 0 until n) scan[(x + i) * 4 + c] = bytes[offset + i]
                            offset += count
                            x += n
                        }
                    }
                    if (x < width) break
                }
            } else {
                // flat scanline: four bytes per pixel
                if (offset + width * 4 > bytes.size) break
                System.arraycopy(bytes, offset, scan, 0, width * 4)
                offset += width * 4
            }

            val row = if (topDown) y else height - 1 - y
            val base = row * width * 3
            for (x in 0 until width) {
                val exponent = scan[x * 4 + 3].toInt() and 0xFF
                if (exponent == 0) continue
                val scale = Math.scalb(1.0f, exponent - 136)
                val o = (x * 4)
                rgb[base + x * 3] = ((scan[o].toInt() and 0xFF) + 0.5f) * scale
                rgb[base + x * 3 + 1] = ((scan[o + 1].toInt() and 0xFF) + 0.5f) * scale
                rgb[base + x * 3 + 2] = ((scan[o + 2].toInt() and 0xFF) + 0.5f) * scale
            }
        }
        return Image(width, height, rgb)
    }

    /**
     * Samples [image] into [faces] (6 * n * n * 3, [SkyModel.direction] layout) and normalises
     * the upper hemisphere to a mean luminance of 1. Returns the data or null when the image
     * holds no light at all.
     */
    fun build(image: Image, faceSize: Int, faces: FloatArray): Data? {
        val dir = FloatArray(3)
        val rgb = FloatArray(3)
        var o = 0
        var sum = 0.0
        var samples = 0
        var best = -1f
        var bestX = 0f
        var bestY = 1f
        var bestZ = 0f
        var bestR = 1f
        var bestG = 1f
        var bestB = 1f

        for (face in 0 until 6) {
            for (y in 0 until faceSize) {
                val v = 2.0f * (y + 0.5f) / faceSize - 1.0f
                for (x in 0 until faceSize) {
                    val u = 2.0f * (x + 0.5f) / faceSize - 1.0f
                    SkyModel.direction(face, u, v, dir)
                    sample(image, dir[0], dir[1], dir[2], rgb)
                    faces[o++] = rgb[0]
                    faces[o++] = rgb[1]
                    faces[o++] = rgb[2]
                    if (dir[1] > 0.05f) {
                        val lum = 0.2126f * rgb[0] + 0.7152f * rgb[1] + 0.0722f * rgb[2]
                        sum += lum
                        samples++
                        if (lum > best && rgb[0] >= 0f && rgb[1] >= 0f && rgb[2] >= 0f) {
                            best = lum
                            bestX = dir[0]; bestY = dir[1]; bestZ = dir[2]
                            bestR = rgb[0]; bestG = rgb[1]; bestB = rgb[2]
                        }
                    }
                }
            }
        }
        if (samples == 0 || sum <= 1e-9) return null
        val mean = (sum / samples).toFloat()
        val scale = 1f / mean
        for (i in faces.indices) faces[i] = faces[i] * scale

        val sunDirection = SkyModel.normalized(bestX, bestY, bestZ)
        val peak = max(bestR, max(bestG, bestB)).coerceAtLeast(1e-6f)
        val sunColor = floatArrayOf(
            (bestR / peak).coerceIn(0.72f, 1.0f),
            (bestG / peak).coerceIn(0.72f, 1.0f),
            (bestB / peak).coerceIn(0.72f, 1.0f),
        )

        sample(image, 0f, 0.03f, 1f, rgb)
        val horizon = tinted(rgb, 0.80f)
        sample(image, 0f, 1f, 0f, rgb)
        val zenith = tinted(rgb, 0.75f)

        return Data(faces, sunDirection, sunColor, horizon, zenith, mean)
    }

    /** A unit-brightness version of a sky sample, so fog and UI never go neon. */
    private fun tinted(rgb: FloatArray, peak: Float): FloatArray {
        val m = max(rgb[0], max(rgb[1], rgb[2]))
        return if (m <= 1e-6f) {
            floatArrayOf(0.62f, 0.70f, 0.80f)
        } else {
            floatArrayOf(
                (rgb[0] / m * peak).coerceIn(0f, 1f),
                (rgb[1] / m * peak).coerceIn(0f, 1f),
                (rgb[2] / m * peak).coerceIn(0f, 1f),
            )
        }
    }

    /** Bilinear look-up of a direction in the equirectangular image. */
    fun sample(image: Image, dx: Float, dy: Float, dz: Float, out: FloatArray) {
        val u = 0.5f + atan2(dx, dz) / TAU
        val v = acos(dy.coerceIn(-1f, 1f)) / PI.toFloat()
        val w = image.width
        val h = image.height
        val fx = u * w - 0.5f
        val fy = (v * h - 0.5f).coerceIn(0f, (h - 1).toFloat())
        val x0 = floor(fx).toInt()
        val y0 = floor(fy).toInt().coerceIn(0, h - 1)
        val y1 = (y0 + 1).coerceAtMost(h - 1)
        val tx = fx - floor(fx)
        val ty = fy - y0
        val ax = ((x0 % w) + w) % w
        val bx = ((x0 + 1) % w + w) % w
        val i00 = (y0 * w + ax) * 3
        val i10 = (y0 * w + bx) * 3
        val i01 = (y1 * w + ax) * 3
        val i11 = (y1 * w + bx) * 3
        val rgb = image.rgb
        for (c in 0 until 3) {
            val top = rgb[i00 + c] + (rgb[i10 + c] - rgb[i00 + c]) * tx
            val bottom = rgb[i01 + c] + (rgb[i11 + c] - rgb[i01 + c]) * tx
            val value = top + (bottom - top) * ty
            out[c] = if (value.isFinite() && value > 0f) value else 0f
        }
    }

    /** The elevation of a direction in degrees, for the sun intensity. */
    fun elevationDegrees(direction: FloatArray): Float =
        Math.toDegrees(kotlin.math.asin(direction[1].toDouble().coerceIn(-1.0, 1.0))).toFloat()

    @Suppress("unused")
    private fun luminance(r: Float, g: Float, b: Float): Float =
        0.2126f * r + 0.7152f * g + 0.0722f * b

    @Suppress("unused")
    private fun length(x: Float, y: Float, z: Float): Float = sqrt(x * x + y * y + z * z)

    @Suppress("unused")
    private fun close(a: Float, b: Float): Boolean = abs(a - b) < 1e-4f
}
