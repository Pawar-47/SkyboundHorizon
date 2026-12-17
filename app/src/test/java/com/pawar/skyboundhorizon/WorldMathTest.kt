package com.pawar.skyboundhorizon

import com.pawar.skyboundhorizon.game.Controls
import com.pawar.skyboundhorizon.game.InputState
import com.pawar.skyboundhorizon.game.PadInput
import com.pawar.skyboundhorizon.game.Player
import com.pawar.skyboundhorizon.game.Tuning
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
    fun allThreeRegionsAppear() {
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
        assertEquals("every region should be reachable in a 24 km square", Biome.COUNT, seen.size)
    }

    @Test
    fun theMeadowIsTheWidestRegion() {
        // most of the valley is open grass, so the opening hour of flight is over meadow
        val field = BiomeField()
        val counts = IntArray(Biome.COUNT)
        var total = 0
        var x = -8000f
        while (x <= 8000f) {
            var z = -8000f
            while (z <= 8000f) {
                counts[field.dominant(x, z)]++
                total++
                z += 320f
            }
            x += 320f
        }
        val meadow = counts[Biome.MEADOW.ordinal].toFloat() / total
        assertTrue("the meadow should cover a third or more of the valley, was $meadow", meadow > 0.33f)
    }

    @Test
    fun theWoodAndTheRangeAreRealGround() {
        // the region anchors must sit where the warp actually reaches, or a region that is
        // named, described and flown collapses into a rare speck of the map
        val field = BiomeField()
        val counts = IntArray(Biome.COUNT)
        var total = 0
        var x = -8000f
        while (x <= 8000f) {
            var z = -8000f
            while (z <= 8000f) {
                counts[field.dominant(x, z)]++
                total++
                z += 320f
            }
            x += 320f
        }
        val wood = counts[Biome.FOREST.ordinal].toFloat() / total
        val range = counts[Biome.MOUNTAIN.ordinal].toFloat() / total
        assertTrue("the wood must be real ground, was $wood", wood > 0.08f)
        assertTrue("the range must be real ground, was $range", range > 0.12f)
    }

    @Test
    fun theRangeLiftsTheBirdAndTheMeadowDoesNot() {
        // thermals are the only free climb, so they must exist over the range and not the grass
        val field = BiomeField()
        var rangeLift = 0f
        var rangeCount = 0
        var meadowLift = 0f
        var meadowCount = 0
        var x = -9000f
        while (x <= 9000f) {
            var z = -9000f
            while (z <= 9000f) {
                val lift = field.thermal(x, z)
                assertTrue("lift must be finite and bounded at $x,$z: $lift", lift.isFinite() && lift in 0f..1f)
                when (field.dominant(x, z)) {
                    Biome.MOUNTAIN.ordinal -> { rangeLift += lift; rangeCount++ }
                    Biome.MEADOW.ordinal -> { meadowLift += lift; meadowCount++ }
                }
                z += 200f
            }
            x += 200f
        }
        assertTrue("the range must be sampled", rangeCount > 0 && meadowCount > 0)
        val range = rangeLift / rangeCount
        val meadow = meadowLift / meadowCount
        assertTrue("the range should carry real lift, was $range", range > 0.15f)
        assertTrue("the meadow should carry almost none, was $meadow", meadow < 0.05f)
        assertTrue("the range must lift more than the meadow", range > meadow * 3f)
    }

    @Test
    fun theBirdFliesJustAboveHeadHeight() {
        // a walker's eyes are at about 1.7 m; the wing skims just above that, never higher
        assertTrue("clearance must be walking height, was ${Tuning.GROUND_CLEARANCE}",
            Tuning.GROUND_CLEARANCE > 1.0f && Tuning.GROUND_CLEARANCE < 3.0f)
        val player = Player()
        player.reset(0f, 40f, 0f, 0f)
        val ground = 30f
        // dip the nose gently, then release: the bird settles into a shallow glide, skims the
        // field, and neither sinks through it nor loses health for brushing the grass
        var t = 0f
        while (t < 4f) {
            val stick = if (t < 0.4f) -0.35f else 0f
            player.update(1f / 60f, InputState(stickY = stick), ground)
            t += 1f / 60f
        }
        assertTrue("the bird must never sink below the clearance, was ${player.pos[1] - ground}",
            player.pos[1] - ground >= Tuning.GROUND_CLEARANCE - 0.01f)
        assertTrue("a shallow skim must be free, health was ${player.health}", player.health > 0.95f)
    }

    @Test
    fun theStickClimbsAndDescendsTheBird() {
        val up = Player()
        up.reset(0f, 60f, 0f, 0f)
        val down = Player()
        down.reset(0f, 300f, 0f, 0f)
        repeat(90) {
            up.update(1f / 60f, InputState(stickY = 1f), 0f)
            down.update(1f / 60f, InputState(stickY = -1f), 0f)
        }
        assertTrue("the stick must climb, back of the bird rose to ${up.pos[1]}", up.pos[1] > 60f)
        assertTrue("the stick must descend, bird fell to ${down.pos[1]}", down.pos[1] < 300f)

        // and it steers left and right as well
        val left = Player()
        left.reset(0f, 200f, 0f, 0f)
        val right = Player()
        right.reset(0f, 200f, 0f, 0f)
        repeat(60) {
            left.update(1f / 60f, InputState(stickX = -1f), 0f)
            right.update(1f / 60f, InputState(stickX = 1f), 0f)
        }
        assertTrue("the bird must turn", left.pos[0] < -5f || right.pos[0] > 5f)
        assertTrue("the two turns must go opposite ways", left.pos[0] * right.pos[0] < 0f)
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
        // A 96x96 grid cannot land on a half-degree sun disc, so aim at it directly. The
        // day sky is stored relative (near 1, like Filament's own environment maps), so the
        // sun must be many times the sky rather than 8000x it.
        val sun = SkyModel.defaultSunDirection
        val rgb = SkyModel.radiance(sun[0], sun[1], sun[2])
        val disc = SkyModel.clamp(maxOf(rgb[0], maxOf(rgb[1], rgb[2])))
        // the cloud deck can pass in front of the sun, so the disc is still many times the sky
        assertTrue("the sun disc must still be bright, was $disc", disc > 5f)
        assertTrue("the sun disc must still fit a half float, was $disc", disc <= maxHalf)
        // and the ordinary sky between the clouds must be visible, not black
        assertTrue("the sky must not be crushed to black, peaked at $peak", peak > 0.5f)
    }

    @Test
    fun theSkyIsDaylightAndMeetsTheWorldAtItsHorizon() {
        // The world is lit by a clear afternoon sky: a pale blue horizon and a deep blue
        // zenith, not the amber of a sunset, and below the horizon a green-grey haze of distant
        // land - so the sky meets the fogged terrain and the water without a seam.
        val sky = com.pawar.skyboundhorizon.render.SkyModel
        val zenith = sky.radiance(0f, 1f, 0f)
        val horizon = sky.radiance(0f, 0.02f, 1f)
        val haze = sky.radiance(0f, -0.5f, 1f)
        for (c in 0..2) {
            assertTrue("the zenith is finite", zenith[c].isFinite())
            assertTrue("the horizon is finite", horizon[c].isFinite())
            assertTrue("the haze is finite", haze[c].isFinite())
        }
        assertTrue("the zenith is blue, was ${zenith[0]},${zenith[1]},${zenith[2]}",
            zenith[2] > zenith[0] * 1.4f && zenith[1] < zenith[2])
        assertTrue("the horizon is pale blue, was ${horizon[0]},${horizon[1]},${horizon[2]}",
            horizon[2] >= horizon[1] && horizon[1] >= horizon[0] && horizon[0] < 0.86f)
        // the sky's own sun is high, so the light is daylight rather than a low amber sun
        assertTrue("the sun must ride high, was ${sky.defaultSunDirection[1]}",
            sky.defaultSunDirection[1] > 0.6f)
        // the haze under the horizon is a grey-green land tone, not black and not a photo
        assertTrue("the haze must be visible, was ${haze[0]},${haze[1]},${haze[2]}",
            haze[0] > 0.3f && haze[1] > 0.3f && haze[2] > 0.3f)
        assertTrue("the haze must be greenish, was ${haze[0]},${haze[1]},${haze[2]}",
            haze[1] >= haze[0])
        // and the sky stays inside the half float range the cubemap stores
        for (face in 0 until 6) {
            for (i in 0 until 8) {
                for (j in 0 until 8) {
                    val value = sky.storedRadiance(face, 2f * (i + 0.5f) / 8f - 1f, 2f * (j + 0.5f) / 8f - 1f)
                    assertTrue("stored radiance must be finite and non-negative", value.isFinite() && value >= 0f)
                    assertTrue("stored radiance must fit a half float, was $value", value <= 65504f)
                }
            }
        }
    }

    @Test
    fun theSkyHarmonicsLightTheGroundFromTheRightSide() {
        // The diffuse sky light comes from the sky's own harmonics: a surface facing the sky must
        // be lit more than one facing the ground, and the level must agree with the sky's own
        // luminance rather than being flat or blown out.
        val sh = FloatArray(27)
        SkyModel.project(sh)
        for (i in 0 until 27) assertTrue("coefficient $i must be finite", sh[i].isFinite())
        val up = FloatArray(3)
        val down = FloatArray(3)
        val side = FloatArray(3)
        SkyModel.irradiance(sh, 0f, 1f, 0f, up)
        SkyModel.irradiance(sh, 0f, -1f, 0f, down)
        SkyModel.irradiance(sh, 1f, 0f, 0f, side)
        for (c in 0..2) {
            assertTrue("the upward sky light must be positive", up[c] > 0.1f)
            assertTrue("a level surface must be lit from the side", side[c] > 0f)
        }
        // the sky must not be one flat ambient: the light has to depend on which way the face
        // turns, and the blue sky it throws is the brighter side of it
        var varies = false
        for (c in 0..2) if (abs(up[c] - down[c]) > 0.005f) varies = true
        assertTrue("the harmonics must vary with the surface's facing", varies)
        assertTrue("the blue sky must light more from above than from below, was ${up[2]} and ${down[2]}",
            up[2] > down[2])
        // a real daylight sky's mean radiance is a fraction of its horizon, so the irradiance over
        // pi lands well under the sun disc (about 90) and well above black
        assertTrue("the diffuse sky light must stay in daylight units, was ${up[0]},${up[1]},${up[2]}",
            up[0] > 0.15f && up[0] < 4f)
        // the sky is blue rather than amber, so its light must not come out warm
        assertTrue("the sky light must be blue, was ${up[0]},${up[1]},${up[2]}", up[2] >= up[0])
    }

    @Test
    fun theRegionsWearNaturalGreens() {
        // the two green regions must tint the real grass set green (green above red), and the
        // bare range must stay neutral: no region may push the ground amber
        assertTrue("the meadow must be green", Biome.MEADOW.tintG > Biome.MEADOW.tintR)
        assertTrue("the wood must be green", Biome.FOREST.tintG > Biome.FOREST.tintR)
        assertTrue("the wood must be darker than the meadow", Biome.FOREST.tintG < Biome.MEADOW.tintG)
        assertTrue("the range must be neutral, was ${Biome.MOUNTAIN.tintR}",
            abs(Biome.MOUNTAIN.tintR - Biome.MOUNTAIN.tintG) < 0.06f)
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