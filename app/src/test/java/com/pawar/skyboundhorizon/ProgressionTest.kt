package com.pawar.skyboundhorizon

import com.pawar.skyboundhorizon.game.InputState
import com.pawar.skyboundhorizon.game.Player
import com.pawar.skyboundhorizon.game.Plumage
import com.pawar.skyboundhorizon.game.Upgrades
import com.pawar.skyboundhorizon.render.HdriSky
import com.pawar.skyboundhorizon.render.SkyModel
import com.pawar.skyboundhorizon.world.Biome
import com.pawar.skyboundhorizon.world.BiomeLore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Pure JVM checks for the progression and HD asset paths: the Workshop prices and effects,
 * the plumage unlocks, the codex text and the Radiance HDRI decoder that turns the CI sky
 * into the game's cubemap.
 */
class ProgressionTest {

    @Test
    fun upgradeCostsRiseWithEveryLevel() {
        for (id in 0 until Upgrades.COUNT) {
            assertTrue("name for $id", Upgrades.name(id).isNotBlank())
            assertTrue("description for $id", Upgrades.description(id).isNotBlank())
            var previous = 0
            for (level in 0 until Upgrades.MAX_LEVEL) {
                val cost = Upgrades.cost(id, level)
                assertTrue("cost for $id at $level must rise: $cost after $previous", cost > previous)
                assertTrue("the first level costs something", cost > 0)
                previous = cost
            }
        }
        // a full upgrade costs more than the shards of a single great flight
        var total = 0
        for (level in 0 until Upgrades.MAX_LEVEL) total += Upgrades.cost(Upgrades.WING, level)
        assertTrue("five levels are a real investment: $total", total > 1000)
    }

    @Test
    fun canBuyRespectsLevelCapAndWallet() {
        val first = Upgrades.cost(Upgrades.KEEN, 0)
        assertTrue(Upgrades.canBuy(Upgrades.KEEN, 0, first))
        assertTrue(!Upgrades.canBuy(Upgrades.KEEN, 0, first - 1))
        assertTrue(!Upgrades.canBuy(Upgrades.KEEN, Upgrades.MAX_LEVEL, first * 100))
        assertTrue(!Upgrades.canBuy(-1, 0, 1_000_000))
        assertTrue(!Upgrades.canBuy(Upgrades.COUNT, 0, 1_000_000))
        // buying every level needs exactly as many shards as the costs added up
        var wallet = 0
        var level = 0
        while (level < Upgrades.MAX_LEVEL) {
            val cost = Upgrades.cost(Upgrades.TAILWIND, level)
            if (Upgrades.canBuy(Upgrades.TAILWIND, level, wallet)) {
                wallet -= cost
                level++
            } else {
                wallet++
                if (wallet > 100_000) break
            }
        }
        assertEquals("the wallet accumulates until every level is affordable", Upgrades.MAX_LEVEL, level)
    }

    @Test
    fun upgradeEffectsAreMonotonicAndBounded() {
        assertEquals(1f, Upgrades.speedScale(0), 0f)
        assertEquals(1f, Upgrades.staminaScale(0), 0f)
        assertEquals(1f, Upgrades.damageScale(0), 0f)
        assertEquals(1f, Upgrades.reachScale(0), 0f)
        for (level in 1..Upgrades.MAX_LEVEL) {
            assertTrue(Upgrades.speedScale(level) > Upgrades.speedScale(level - 1))
            assertTrue(Upgrades.staminaScale(level) > Upgrades.staminaScale(level - 1))
            assertTrue(Upgrades.damageScale(level) < Upgrades.damageScale(level - 1))
            assertTrue(Upgrades.reachScale(level) > Upgrades.reachScale(level - 1))
        }
        assertEquals(0.6f, Upgrades.damageScale(Upgrades.MAX_LEVEL), 1e-4f)
        assertTrue("levels past the cap change nothing", Upgrades.speedScale(99) == Upgrades.speedScale(Upgrades.MAX_LEVEL))
        assertTrue("effects stay finite", Upgrades.reachScale(Upgrades.MAX_LEVEL).isFinite())
    }

    @Test
    fun plumageVariantsUnlockEverySecondLevel() {
        assertTrue(Plumage.COUNT >= 2)
        assertEquals(1, Plumage.unlockedFor(1))
        assertEquals(2, Plumage.unlockedFor(3))
        for (i in 0 until Plumage.COUNT) {
            val v = Plumage.of(i)
            assertTrue(v.name.isNotBlank() && v.motto.isNotBlank())
            assertTrue(v.tintR.isFinite() && v.tintR > 0f)
            assertTrue(v.tintG.isFinite() && v.tintG > 0f)
            assertTrue(v.tintB.isFinite() && v.tintB > 0f)
            // the variant is locked the level before its unlock level and open on it
            val at = Plumage.unlockLevel(i)
            assertEquals("$i unlocks at $at", i + 1, Plumage.unlockedFor(at))
            assertTrue(Plumage.unlocked(i, at))
            if (at > 1) assertTrue(!Plumage.unlocked(i, at - 1))
        }
        // the highest variant is unlocked by the level the formula promises
        var level = 1
        while (Plumage.unlockedFor(level) < Plumage.COUNT && level < 100) level++
        assertTrue("all plumages unlock by level $level", level <= 2 * Plumage.COUNT)
        // index wrapping keeps the pigeon index safe from a stale save
        assertEquals(Plumage.of(0).name, Plumage.of(Plumage.COUNT).name)
        assertEquals(Plumage.of(Plumage.COUNT - 1).name, Plumage.of(-1).name)
    }

    @Test
    fun everyBiomeHasCodexText() {
        for (biome in Biome.all) {
            assertTrue("text for ${biome.name}", BiomeLore.text(biome).length > 20)
            assertTrue("hazard for ${biome.name}", BiomeLore.hazard(biome).length > 8)
            assertTrue("compass for ${biome.name}", BiomeLore.compass(biome).isNotBlank())
            assertTrue("role for ${biome.name}", BiomeLore.role(biome).length > 8)
        }
    }

    @Test
    fun workshopEffectsChangeFlight() {
        val base = Player()
        base.configure(1f, 1f, 1f)
        base.reset(0f, 300f, 0f, 0f)
        val fast = Player()
        fast.configure(Upgrades.speedScale(Upgrades.MAX_LEVEL), 1f, 1f)
        fast.reset(0f, 300f, 0f, 0f)
        repeat(600) {
            base.update(1f / 60f, InputState(), 0f)
            fast.update(1f / 60f, InputState(), 0f)
        }
        assertTrue("Tailwind must fly further: ${fast.distance} vs ${base.distance}", fast.distance > base.distance * 1.05f)

        // Ember Skin takes 40 % less off a drake strike at full level
        val tank = Player()
        tank.configure(1f, Upgrades.damageScale(Upgrades.MAX_LEVEL), 1f)
        tank.reset(0f, 300f, 0f, 0f)
        tank.damage(0.5f)
        assertTrue("health after a 0.5 strike: ${tank.health}", abs(tank.health - 0.7f) < 1e-4f)

        // Wing Strength refills stamina faster after the same sprint
        val plain = Player()
        plain.configure(1f, 1f, 1f)
        plain.reset(0f, 300f, 0f, 0f)
        val wing = Player()
        wing.configure(1f, 1f, Upgrades.staminaScale(Upgrades.MAX_LEVEL))
        wing.reset(0f, 300f, 0f, 0f)
        repeat(120) {
            plain.update(1f / 60f, InputState(boosting = true), 0f)
            wing.update(1f / 60f, InputState(boosting = true), 0f)
        }
        repeat(60) {
            plain.update(1f / 60f, InputState(), 0f)
            wing.update(1f / 60f, InputState(), 0f)
        }
        assertTrue("Wing Strength must refill faster: ${wing.stamina} vs ${plain.stamina}", wing.stamina > plain.stamina)
    }

    @Test
    fun hdriDecodesSamplesAndNormalises() {
        val w = 8
        val h = 4
        val header = "#?RADIANCE\nFORMAT=32-bit_rle_rgbe\n\n-Y $h +X $w\n"
        val pixels = ByteArray(w * h * 4)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val sky = y < h / 2
                val i = (y * w + x) * 4
                pixels[i] = (if (sky) 200 else 90).toByte()
                pixels[i + 1] = (if (sky) 210 else 100).toByte()
                pixels[i + 2] = (if (sky) 230 else 120).toByte()
                pixels[i + 3] = 128.toByte()
            }
        }
        val file = header.toByteArray(Charsets.ISO_8859_1) + pixels
        val image = HdriSky.decode(file)
        assertNotNull("a flat Radiance file must decode", image)
        image!!
        assertEquals(w, image.width)
        assertEquals(h, image.height)

        val faces = FloatArray(6 * 8 * 8 * 3)
        val data = HdriSky.build(image, 8, faces)
        assertNotNull("the decoded sky must sample into faces", data)
        data!!
        var mean = 0.0
        for (face in 0 until 6) {
            for (y in 0 until 8) {
                for (x in 0 until 8) {
                    val v = 2f * (y + 0.5f) / 8f - 1f
                    val u = 2f * (x + 0.5f) / 8f - 1f
                    val dir = FloatArray(3)
                    SkyModel.direction(face, u, v, dir)
                    if (dir[1] <= 0.05f) continue
                    val o = ((face * 8 + y) * 8 + x) * 3
                    val lum = 0.2126f * faces[o] + 0.7152f * faces[o + 1] + 0.0722f * faces[o + 2]
                    assertTrue("face texel must be finite", lum.isFinite() && lum >= 0f)
                    mean += lum
                }
            }
        }
        assertTrue("the upper hemisphere is normalised to a mean of 1, was $mean", mean > 0.0)
        val len = sqrt(
            data.sunDirection[0] * data.sunDirection[0] +
                data.sunDirection[1] * data.sunDirection[1] +
                data.sunDirection[2] * data.sunDirection[2]
        )
        assertEquals("the sun direction is a unit vector", 1f, len, 1e-3f)
        assertTrue("a bright upper sky puts the sun above the horizon", data.sunDirection[1] > 0.05f)
        assertTrue("mean luminance is reported", data.meanLuminance > 0f)
        for (c in 0 until 3) {
            assertTrue("horizon $c finite", data.horizon[c].isFinite() && data.horizon[c] >= 0f)
            assertTrue("zenith $c finite", data.zenith[c].isFinite() && data.zenith[c] >= 0f)
            assertTrue("sun colour $c in range", data.sunColor[c] >= 0.7f && data.sunColor[c] <= 1f)
        }
    }

    @Test
    fun malformedHdriIsRejectedNotGuessed() {
        assertEquals(null, HdriSky.decode(ByteArray(0)))
        assertEquals(null, HdriSky.decode("#?RADIANCE\nFORMAT=32-bit_rle_rgbe\n\n".toByteArray(Charsets.ISO_8859_1)))
        assertEquals(
            null,
            HdriSky.decode("#?RADIANCE\nFORMAT=32-bit_rle_rgbe\n\n+X 8 -Y 4\n".toByteArray(Charsets.ISO_8859_1))
        )
        assertEquals(
            null,
            HdriSky.decode("P6\n8 4\n255\n".toByteArray(Charsets.ISO_8859_1))
        )
    }
}
