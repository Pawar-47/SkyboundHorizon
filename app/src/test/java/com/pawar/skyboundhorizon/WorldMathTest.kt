package com.pawar.skyboundhorizon

import com.pawar.skyboundhorizon.game.Controls
import com.pawar.skyboundhorizon.game.InputState
import com.pawar.skyboundhorizon.game.PadInput
import com.pawar.skyboundhorizon.game.Player
import com.pawar.skyboundhorizon.render.SkyModel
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

    @Test
    fun touchAndPadInputsMergeWithinRange() {
        val touch = InputState(stickX = 0.7f, stickY = -0.4f, boosting = true)
        val pad = InputState(stickX = 0.6f, stickY = 0.5f, diving = true, roll = true)
        val merged = Controls.merge(touch, pad)
        assertEquals(1f, merged.stickX, 1e-4f)
        assertEquals(0.1f, merged.stickY, 1e-4f)
        assertTrue("boost from touch is kept", merged.boosting)
        assertTrue("dive from the pad is kept", merged.diving)
        assertTrue("roll from the pad is kept", merged.roll)

        // a resting stick must not steer at all
        val resting = Controls.merge(touch, InputState(stickX = 0.05f, stickY = -0.05f))
        assertEquals(touch.stickX, resting.stickX, 1e-4f)
        assertEquals(touch.stickY, resting.stickY, 1e-4f)
        assertTrue("the deadzone swallows a resting stick", Controls.DEADZONE > 0.05f)
    }

    @Test
    fun skyRadianceStaysInsideHalfFloatRange() {
        // half floats top out at 65504; an Inf texel poisons the mips and the IBL with NaN
        val maxHalf = 65504f
        var peak = 0f
        for (face in 0 until 6) {
            for (i in 0 until 96) {
                for (j in 0 until 96) {
                    val value = SkyModel.storedRadiance(
                        face,
                        2f * (i + 0.5f) / 96f - 1f,
                        2f * (j + 0.5f) / 96f - 1f
                    )
                    assertTrue("radiance must be finite", value.isFinite())
                    assertTrue("radiance must not be negative, was $value", value >= 0f)
                    if (value > peak) peak = value
                }
            }
        }
        assertTrue("radiance must fit a half float, peaked at $peak", peak <= maxHalf)
        // A 96x96 grid cannot land on a half-degree sun disc, so aim at it directly. The sky
        // must still be daylight-bright rather than crushed to black by the clamp.
        val sun = SkyModel.defaultSunDirection
        val rgb = SkyModel.radiance(sun[0], sun[1], sun[2])
        val disc = SkyModel.clamp(maxOf(rgb[0], maxOf(rgb[1], rgb[2])) * SkyModel.LUMINANCE)
        assertTrue("the sun disc must still be bright, was $disc", disc > 40000f)
        assertTrue("the sun disc must still fit a half float, was $disc", disc <= maxHalf)
        // and the ordinary sky between the clouds must be visible, not black
        assertTrue("the sky must not be crushed to black, peaked at $peak", peak > 500f)
    }

    @Test
    fun padMapsKeysStickAndTriggersToFlightControls() {
        val pad = PadInput()
        pad.set(PadInput.UP, true)
        pad.set(PadInput.LEFT, true)
        pad.set(PadInput.ROLL, true)
        val held = pad.state()
        assertEquals(-1f, held.stickX, 1e-4f)
        assertEquals(1f, held.stickY, 1e-4f)
        assertTrue(held.roll)
        assertTrue(!held.boosting && !held.diving)

        pad.clear()
        pad.axisX = 0.64f
        pad.axisY = -0.5f
        pad.triggerBoost = 0.8f
        val stick = pad.state()
        assertEquals(0.64f, stick.stickX, 1e-4f)
        assertEquals(-0.5f, stick.stickY, 1e-4f)
        assertTrue("the right trigger boosts", stick.boosting)
        assertTrue(!stick.roll && !stick.diving)

        // keys and the stick add up and cancel when they oppose
        pad.set(PadInput.RIGHT, true)
        pad.set(PadInput.DOWN, true)
        val opposed = pad.state()
        assertEquals(1f, opposed.stickX, 1e-4f)
        assertEquals(-1f, opposed.stickY, 1e-4f)

        // clearing releases every held control
        pad.clear()
        val idle = pad.state()
        assertEquals(0f, idle.stickX, 0f)
        assertEquals(0f, idle.stickY, 0f)
        assertTrue(!idle.boosting && !idle.diving && !idle.roll)
    }
}