package com.pawar.skyboundhorizon.render

import com.pawar.skyboundhorizon.world.Biome

/**
 * Which real HD terrain set each sky wears. The shared ground set covers the Sky Kingdom
 * and is the fallback; the grass set dresses the green regions and the rock set the stone
 * ones. Pure data so the JVM tests can check every biome has a set.
 */
object BiomeSets {
    const val GROUND = 0
    const val GRASS = 1
    const val ROCK = 2
    const val COUNT = 3

    fun of(biome: Biome): Int = when (biome) {
        Biome.FOREST, Biome.ISLANDS, Biome.AUTUMN -> GRASS
        Biome.HIGHLANDS, Biome.CANYON, Biome.VOLCANIC -> ROCK
        Biome.SKY -> GROUND
    }

    fun name(kind: Int): String = when (kind) {
        GRASS -> "grass"
        ROCK -> "rock"
        else -> "ground"
    }
}
