package com.pawar.skyboundhorizon.game

/**
 * Workshop upgrades: bought in the Sanctuary with the shards earned in flight, stored by
 * [SaveData] and applied to the flight model when a flight starts. Pure math so the JVM
 * tests can check every cost and effect without a device.
 */
object Upgrades {

    const val WING = 0      // stamina regeneration
    const val TAILWIND = 1  // cruise and sprint speed
    const val EMBER = 2     // damage taken from drakes and the ground
    const val KEEN = 3      // shard pickup reach
    const val COUNT = 4
    const val MAX_LEVEL = 5

    private val names = arrayOf("Wing Strength", "Tailwind", "Ember Skin", "Keen Eye")

    private val lines = arrayOf(
        "Deeper wingbeats recover stamina faster while you glide.",
        "A steadier cruise and a stronger sprint across every sky.",
        "Thicker plumage shrugs off drake strikes and hard landings.",
        "You spot the next shard from further away.",
    )

    /** Cost of the first level of each upgrade, in shards. */
    private val baseCost = intArrayOf(300, 400, 350, 250)

    fun name(id: Int): String = names[id.coerceIn(0, COUNT - 1)]

    fun description(id: Int): String = lines[id.coerceIn(0, COUNT - 1)]

    fun maxLevel(): Int = MAX_LEVEL

    /** Cost of the next level: the base price rises with every level already bought. */
    fun cost(id: Int, level: Int): Int {
        val l = level.coerceIn(0, MAX_LEVEL)
        return baseCost[id.coerceIn(0, COUNT - 1)] * (l + 1)
    }

    fun canBuy(id: Int, level: Int, wallet: Int): Boolean =
        id in 0 until COUNT && level in 0 until MAX_LEVEL && wallet >= cost(id, level)

    /** +4 % cruise, boost and dive speed per level. */
    fun speedScale(level: Int): Float = 1f + 0.04f * level.coerceIn(0, MAX_LEVEL)

    /** +10 % stamina regeneration per level. */
    fun staminaScale(level: Int): Float = 1f + 0.10f * level.coerceIn(0, MAX_LEVEL)

    /** 8 % less damage taken per level, down to 60 %. */
    fun damageScale(level: Int): Float =
        (1f - 0.08f * level.coerceIn(0, MAX_LEVEL)).coerceIn(0.6f, 1f)

    /** 12 % wider shard pickup reach per level. */
    fun reachScale(level: Int): Float = 1f + 0.12f * level.coerceIn(0, MAX_LEVEL)
}
