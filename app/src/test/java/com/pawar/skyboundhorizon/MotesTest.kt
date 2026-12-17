package com.pawar.skyboundhorizon

import com.pawar.skyboundhorizon.game.Motes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM checks for the flight motes: the fixed pool, the fade over a mote's life, the
 * drag on its shed speed and the reuse of dead slots.
 */
class MotesTest {

    @Test
    fun aFreshMoteFadesFromZeroToOne() {
        val motes = Motes(4)
        val slot = motes.spawn(
            Motes.TRAIL, 1f, 2f, 3f, 0f, 0f, 0f, 0.8f, 0.3f, 1f, 0.8f, 0.4f
        )
        assertEquals(0, slot)
        assertEquals(1, motes.aliveCount)
        assertEquals(0f, motes.fade(slot), 1e-5f)
        assertTrue(motes.isAlive(slot))
        motes.update(0.4f)
        assertEquals(0.5f, motes.fade(slot), 1e-4f)
        // half of the 0.8 s life is left after 0.4 s, matching the fade above
        assertEquals(0.4f, motes.life[slot], 1e-4f)
        motes.update(0.4f)
        assertFalse(motes.isAlive(slot))
        assertEquals(0, motes.aliveCount)
        assertEquals(1f, motes.fade(slot), 1e-4f)
    }

    @Test
    fun dragSlowsTheShedSpeed() {
        val motes = Motes(2)
        motes.spawn(Motes.DUST, 0f, 0f, 0f, 10f, 0f, 0f, 1f, 0.2f)
        motes.update(0.1f)
        // the mote moves, and its velocity is damped on the way
        assertEquals(1f, motes.x[0], 1e-3f)
        assertTrue("speed must drop: ${motes.vx[0]}", motes.vx[0] < 10f)
        assertTrue(motes.vx[0] > 0f)
    }

    @Test
    fun thePoolNeverExceedsItsCapacity() {
        val motes = Motes(3)
        for (i in 0 until 10) {
            motes.spawn(Motes.TRAIL, i.toFloat(), 0f, 0f, 0f, 0f, 0f, 5f, 0.3f)
        }
        assertEquals(3, motes.aliveCount)
        // the oldest slots are the ones recycled
        assertEquals(9f, motes.x.maxOrNull() ?: 0f, 1e-5f)
    }

    @Test
    fun aDeadSlotIsReusedBeforeTheOldest() {
        val motes = Motes(3)
        motes.spawn(Motes.TRAIL, 0f, 0f, 0f, 0f, 0f, 0f, 0.1f, 0.3f)
        motes.spawn(Motes.TRAIL, 1f, 0f, 0f, 0f, 0f, 0f, 0.1f, 0.3f)
        motes.update(0.2f)
        assertEquals(0, motes.aliveCount)
        val slot = motes.spawn(Motes.DUST, 7f, 0f, 0f, 0f, 0f, 0f, 0.5f, 0.3f)
        assertEquals(0, slot)
        assertEquals(7f, motes.x[0], 1e-5f)
        assertEquals(Motes.DUST, motes.kind[0])
    }

    @Test
    fun anEmptyPoolIsHarmless() {
        val motes = Motes(0)
        assertEquals(-1, motes.spawn(Motes.TRAIL, 0f, 0f, 0f, 0f, 0f, 0f, 1f, 0.2f))
        motes.update(0.1f)
        assertEquals(0, motes.aliveCount)
        assertFalse(motes.isAlive(0))
        assertEquals(1f, motes.fade(5), 1e-5f)
    }
}
