package com.pawar.skyboundhorizon.game

import kotlin.math.cos
import kotlin.math.sin

/**
 * The Sky Kingdom's flock: a handful of ambient birds circling far above the cloud deck around
 * the player, each flying along the tangent of its own ring. Pure simulation, so the JVM tests
 * pin the orbit and the wake-up height; the renderer poses one real bird GLB per member.
 */
class Flock(val count: Int = DEFAULT_COUNT) {

    companion object {
        const val DEFAULT_COUNT = 7

        /**
         * The flock now lives in the same air the player does: it circles a little above the
         * treetops, so a low pass under it is the way you meet it. It keeps clear of the
         * ground itself.
         */
        const val ALTITUDE = 8f
        const val TAU = 6.2831855f

        private const val MIN_RADIUS = 34f
        private const val MAX_RADIUS = 78f
    }

    val x = FloatArray(count)
    val y = FloatArray(count)
    val z = FloatArray(count)
    val heading = FloatArray(count)
    val flap = FloatArray(count)
    val orbit = FloatArray(count)
    val radius = FloatArray(count)
    val height = FloatArray(count)
    val speed = FloatArray(count)

    /** True when the flock should be visible: high enough above the canyons. */
    var awake = false
        private set

    init {
        for (i in 0 until count) {
            orbit[i] = i * TAU / count.coerceAtLeast(1)
            radius[i] = MIN_RADIUS + (MAX_RADIUS - MIN_RADIUS) * ((i * 37) % 11) / 10f
            height[i] = 5f + (i * 53) % 9 * 2.0f
            speed[i] = 0.30f + (i * 29) % 7 * 0.03f
            flap[i] = i * 0.9f
        }
    }

    /** Circles the flock around the player; [dt] is the simulation step. */
    fun update(dt: Float, px: Float, py: Float, pz: Float) {
        awake = py > ALTITUDE
        if (!awake) return
        val step = dt.coerceIn(0f, 0.1f)
        for (i in 0 until count) {
            orbit[i] = (orbit[i] + speed[i] * step) % TAU
            val a = orbit[i]
            x[i] = px + sin(a) * radius[i]
            z[i] = pz - cos(a) * radius[i]
            y[i] = py + height[i] + sin(a * 3f + i) * 4f
            // the tangent of the ring is the direction of flight
            heading[i] = a
            flap[i] = (flap[i] + step * 7.5f) % TAU
        }
    }

    /** Unit forward vector of bird [i] (its heading is measured from -Z toward +X). */
    fun forwardX(i: Int): Float = cos(heading[i])
    fun forwardZ(i: Int): Float = sin(heading[i])
}
