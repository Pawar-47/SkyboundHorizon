package com.pawar.skyboundhorizon

import com.pawar.skyboundhorizon.game.Flock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM checks for the valley's flock: the orbit around the player, the tangent heading, the
 * low wake-up height just above the treetops and the bounded ring radii.
 */
class FlockTest {

    @Test
    fun theFlockWakesOnceThePlayerIsOffTheGround() {
        val flock = Flock(4)
        flock.update(0.05f, 0f, 4f, 0f)
        assertFalse("a bird on the deck must not wake the flock", flock.awake)
        flock.update(0.05f, 0f, 40f, 0f)
        assertTrue(flock.awake)
        // it circles just above the player, low enough to be met on a skim
        for (i in 0 until 4) {
            val rise = flock.y[i] - 40f
            assertTrue("the flock must fly above the player, was $rise", rise > 0f && rise < 30f)
        }
    }

    @Test
    fun everyBirdStaysOnItsRingAroundThePlayer() {
        val flock = Flock(6)
        for (step in 0 until 200) flock.update(0.05f, 12f, 300f, -8f)
        for (i in 0 until 6) {
            val dx = flock.x[i] - 12f
            val dz = flock.z[i] + 8f
            val r = kotlin.math.sqrt(dx * dx + dz * dz)
            assertEquals(flock.radius[i], r, 0.02f)
            assertTrue("radius must stay in its band: ${flock.radius[i]}",
                flock.radius[i] >= Flock.MIN_RADIUS && flock.radius[i] <= Flock.MAX_RADIUS)
            assertTrue("the flock flies above the player", flock.y[i] > 300f)
        }
    }

    @Test
    fun theHeadingPointsAlongTheTangent() {
        val flock = Flock(3)
        flock.update(0.05f, 0f, 300f, 0f)
        for (i in 0 until 3) {
            // the tangent of the ring is (cos a, 0, sin a), which is the heading vector
            val len = kotlin.math.sqrt(
                flock.forwardX(i) * flock.forwardX(i) + flock.forwardZ(i) * flock.forwardZ(i)
            )
            assertEquals(1f, len, 1e-4f)
        }
    }

    @Test
    fun theWingBeatAdvancesWithTime() {
        val flock = Flock(2)
        flock.update(0.1f, 0f, 300f, 0f)
        val first = flock.flap[0]
        flock.update(0.1f, 0f, 300f, 0f)
        assertTrue("the beat must move forward", flock.flap[0] != first)
    }

    @Test
    fun anEmptyFlockIsHarmless() {
        val flock = Flock(0)
        flock.update(0.05f, 0f, 300f, 0f)
        assertTrue(flock.awake)
        assertTrue(flock.x.isEmpty())
    }
}
