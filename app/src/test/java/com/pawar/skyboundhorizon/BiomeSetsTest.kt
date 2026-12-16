package com.pawar.skyboundhorizon

import com.pawar.skyboundhorizon.render.BiomeSets
import com.pawar.skyboundhorizon.world.Biome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every sky wears one of the three real HD terrain sets, and each set dresses at least one sky. */
class BiomeSetsTest {

    @Test
    fun everyBiomeWearsARealSetAndEverySetIsUsed() {
        val used = BooleanArray(BiomeSets.COUNT)
        for (biome in Biome.all) {
            val set = BiomeSets.of(biome)
            assertTrue("set $set in range for ${biome.name}", set in 0 until BiomeSets.COUNT)
            used[set] = true
        }
        for (i in 0 until BiomeSets.COUNT) {
            assertTrue("set ${BiomeSets.name(i)} must dress at least one sky", used[i])
            assertTrue(BiomeSets.name(i).isNotBlank())
        }
        // the green skies wear grass, the stone skies rock, and the Sky Kingdom ground
        assertEquals(BiomeSets.GRASS, BiomeSets.of(Biome.FOREST))
        assertEquals(BiomeSets.GRASS, BiomeSets.of(Biome.ISLANDS))
        assertEquals(BiomeSets.GRASS, BiomeSets.of(Biome.AUTUMN))
        assertEquals(BiomeSets.ROCK, BiomeSets.of(Biome.HIGHLANDS))
        assertEquals(BiomeSets.ROCK, BiomeSets.of(Biome.CANYON))
        assertEquals(BiomeSets.ROCK, BiomeSets.of(Biome.VOLCANIC))
        assertEquals(BiomeSets.GROUND, BiomeSets.of(Biome.SKY))
    }
}
