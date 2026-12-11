package com.pawar.skyboundhorizon

import com.pawar.skyboundhorizon.game.InputState
import com.pawar.skyboundhorizon.game.Player
import com.pawar.skyboundhorizon.render.TextureBaker
import com.pawar.skyboundhorizon.world.Biome
import com.pawar.skyboundhorizon.world.BiomeField
import com.pawar.skyboundhorizon.world.Noise
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Pure JVM checks for the parts that do not need Filament: noise, biome blending, terrain
 * height, the flight model and the texture baker. These catch math regressions that would
 * otherwise only show up as a black screen on a phone.
 */
class WorldMathTest {

    @Test
    fun biomeWeightsAreNormalisedAndContinuous() {
        val field = BiomeField()
        val w = FloatArray(Biome.COUNT)
        val samples = floatArrayOf(-4200f, -300f, 0f, 37f, 900f, 5120f)
        for (x in samples) {
            for (z in samples) {
                field.weights(x, z, w)
                var sum = 0f
                for (i in 0 until Biome.COUNT) {
                    assertTrue("weight $i must be finite", w[i].isFinite())
                    assertTrue("weight $i >= 0", w[i] >= 0f)
                    sum += w[i]
                }
                assertTrue("weights sum to 1, was $sum", abs(sum - 1f) < 1e-3f)
            }
        }
    }

    @Test
    fun allSevenBiomesAppear() {
        val field = BiomeField()
        val seen = HashSet<Int>()
        var x = -12000f
        while (x <= 12000f) {
            var z = -12000f
            while (z <= 12000f) {
                seen.add(field.dominant(x, z))
                z += 480f
            }
            x += 480f
        }
        assertEquals("every biome should be reachable in a 24 km square", Biome.COUNT, seen.size)
    }

    @Test
    fun terrainHeightsAreFiniteAndBounded() {
        val field = BiomeField()
        var x = -6000f
        while (x <= 6000f) {
            var z = -6000f
            while (z <= 6000f) {
                val h = field.height(x, z)
                assertTrue("height at $x,$z was $h", h.isFinite())
                assertTrue("height at $x,$z out of range: $h", h > -260f && h < 620f)
                z += 260f
            }
            x += 260f
        }
    }

    @Test
    fun noiseIsDeterministicAndInRange() {
        for (i in 0 until 400) {
            val x = i * 3.7f - 700f
            val z = i * -1.9f + 210f
            val a = Noise.fbm(x, z, 99, 4)
            val b = Noise.fbm(x, z, 99, 4)
            assertEquals(a, b, 0f)
            assertTrue("fbm in [0,1]: $a", a >= 0f && a <= 1f)
            val r = Noise.ridged(x, z, 7, 3)
            assertTrue("ridged in [0,1]: $r", r >= 0f && r <= 1f)
        }
    }

    @Test
    fun flightModelMovesForwardAndSurvivesTerrain() {
        val player = Player()
        player.reset(0f, 200f, 0f, 0f)
        val ground = 60f
        var t = 0f
        while (t < 20f) {
            player.update(1f / 60f, InputState(), ground)
            t += 1f / 60f
        }
        assertTrue("bird must travel", player.distance > 100f)
        assertTrue("bird must stay above the ground", player.pos[1] >= ground)
        assertTrue("position is finite", player.pos[0].isFinite() && player.pos[1].isFinite())
        assertTrue("basis stays orthonormal", abs(player.forward[0] * player.right[0] +
            player.forward[1] * player.right[1] + player.forward[2] * player.right[2]) < 1e-3f)
    }

    @Test
    fun boostDrainsStaminaAndStaminaRegenerates() {
        val player = Player()
        player.reset(0f, 300f, 0f, 0f)
        repeat(120) { player.update(1f / 60f, InputState(boosting = true), 0f) }
        assertTrue("boosting must cost stamina", player.stamina < 0.75f)
        val after = player.stamina
        repeat(120) { player.update(1f / 60f, InputState(), 0f) }
        assertTrue("stamina must come back", player.stamina > after)
    }

    @Test
    fun bakedTextureSetsHaveTheRightShape() {
        for (biome in Biome.values()) {
            val maps = TextureBaker.terrain(biome, 64)
            val expected = 64 * 64 * 4
            assertEquals(expected, maps.albedo.size)
            assertEquals(expected, maps.normal.size)
            assertEquals(expected, maps.roughness.size)
            // albedo must not be a flat colour and normals must be unit-ish (z > 0)
            var minByte = 255
            var maxByte = 0
            for (i in 0 until 64 * 64) {
                val v = maps.albedo[i * 4].toInt() and 0xFF
                if (v < minByte) minByte = v
                if (v > maxByte) maxByte = v
                val nz = maps.normal[i * 4 + 2].toInt() and 0xFF
                assertTrue("normal z must point outwards", nz > 90)
            }
            assertTrue("albedo needs variation", maxByte - minByte > 8)
        }
    }

    @Test
    fun plumageAndWaterBakesAreValid() {
        val plumage = TextureBaker.plumage(64)
        assertEquals(64 * 64 * 4, plumage.albedo.size)
        val water = TextureBaker.waterNormal(64)
        assertEquals(64 * 64 * 4, water.normal.size)
    }
}