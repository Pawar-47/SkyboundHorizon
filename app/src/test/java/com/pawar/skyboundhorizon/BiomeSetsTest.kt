package com.pawar.skyboundhorizon

import com.pawar.skyboundhorizon.render.BiomeSets
import com.pawar.skyboundhorizon.world.Biome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every region wears one of the real HD terrain sets, and each set dresses at least one. */
class BiomeSetsTest {

    @Test
    fun everyBiomeWearsARealSetAndEverySetIsUsed() {
        val used = BooleanArray(BiomeSets.COUNT)
        for (biome in Biome.all) {
            val set = BiomeSets.of(biome)
            assertTrue("set $set in range for ${biome.name}", set in 0 until BiomeSets.COUNT)
            used[set] = true
        }
        // the shared ground set is the fallback for anything unwritten, so no region wears it
        assertFalse("no region should wear the fallback ground set", used[BiomeSets.GROUND])
        for (i in 1 until BiomeSets.COUNT) {
            assertTrue("set ${BiomeSets.name(i)} must dress at least one region", used[i])
        }
        for (i in 0 until BiomeSets.COUNT) assertTrue(BiomeSets.name(i).isNotBlank())
        // the two green regions wear grass, the bare range wears rock
        assertEquals(BiomeSets.GRASS, BiomeSets.of(Biome.MEADOW))
        assertEquals(BiomeSets.GRASS, BiomeSets.of(Biome.FOREST))
        assertEquals(BiomeSets.ROCK, BiomeSets.of(Biome.MOUNTAIN))
    }

    @Test
    fun theWorldIsThreeRegionsOneLandscape() {
        // the single world: meadow, wood and range, in that order of opening altitude
        assertEquals(3, Biome.COUNT)
        assertTrue("the meadow is the lowest ground", Biome.MEADOW.treeDensity < Biome.FOREST.treeDensity)
        assertTrue("the range is the barest ground", Biome.MOUNTAIN.treeDensity < Biome.MEADOW.treeDensity)
        assertTrue("the range is the roughest", Biome.MOUNTAIN.rockDensity > Biome.FOREST.rockDensity)
        for (biome in Biome.all) {
            assertTrue("${biome.name} needs a name", biome.displayName.isNotBlank())
            assertTrue("${biome.name} needs a tint", biome.tintR > 0f && biome.tintG > 0f && biome.tintB > 0f)
        }
    }
}
