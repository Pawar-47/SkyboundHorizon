package com.pawar.skyboundhorizon.render

import com.pawar.skyboundhorizon.world.Biome

/**
 * Which real HD terrain set each region wears. The grass set dresses the two green regions, the
 * rock set the bare range, and the shared ground set is the fallback for anything else. Pure
 * data so the JVM tests can check every region has a set.
 */
object BiomeSets {
    const val GROUND = 0
    const val GRASS = 1
    const val ROCK = 2
    const val COUNT = 3

    fun of(biome: Biome): Int = when (biome) {
        Biome.MEADOW, Biome.FOREST -> GRASS
        Biome.MOUNTAIN -> ROCK
    }

    fun name(kind: Int): String = when (kind) {
        GRASS -> "grass"
        ROCK -> "rock"
        else -> "ground"
    }
}