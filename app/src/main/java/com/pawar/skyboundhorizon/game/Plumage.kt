package com.pawar.skyboundhorizon.game

/**
 * Plumage variants. Every variant multiplies the shared baked feather material with its own
 * tint, so the whole flock keeps one texture set and a variant costs a single material
 * instance. New variants unlock every second level.
 */
object Plumage {

    class Variant(
        val name: String,
        val motto: String,
        val tintR: Float,
        val tintG: Float,
        val tintB: Float,
        val accent: Int,
    )

    private val variants = arrayOf(
        Variant(
            "Golden Eagle", "The classic crown of the skies.",
            1.00f, 1.00f, 1.00f, 0xFFFFC46B.toInt()
        ),
        Variant(
            "Storm Petrel", "Slate wings over a winter sea.",
            0.70f, 0.82f, 0.98f, 0xFF8FC8FF.toInt()
        ),
        Variant(
            "Ember Hawk", "Smoke and cinders from Volcanic Reach.",
            1.12f, 0.66f, 0.48f, 0xFFFF7A4A.toInt()
        ),
        Variant(
            "Frost Gyrfalcon", "White wings out of the Frozen Highlands.",
            0.92f, 1.02f, 1.14f, 0xFFBEE7FF.toInt()
        ),
        Variant(
            "Dusk Owl", "Quiet feathers for the night flight.",
            0.52f, 0.56f, 0.78f, 0xFFB8A9FF.toInt()
        ),
        Variant(
            "Sun Kite", "Gold washed legs over a bright horizon.",
            1.14f, 1.08f, 0.92f, 0xFFFFE39A.toInt()
        ),
    )

    val COUNT: Int get() = variants.size

    fun of(index: Int): Variant {
        val n = variants.size
        return variants[((index % n) + n) % n]
    }

    /** How many variants the account has unlocked: one more every second level. */
    fun unlockedFor(level: Int): Int =
        (1 + (level.coerceAtLeast(1) - 1) / 2).coerceAtMost(variants.size)

    fun unlocked(index: Int, level: Int): Boolean = index in 0 until unlockedFor(level)

    /** The level at which a variant unlocks, for the locked rows in Customise. */
    fun unlockLevel(index: Int): Int = 1 + index.coerceAtLeast(0) * 2
}
