package com.pawar.skyboundhorizon.game

import com.pawar.skyboundhorizon.world.BiomeField
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The flight route: a closed loop of sky gates that starts low in the meadow, runs through a
 * gap in the wood, climbs the mountain shoulders on the thermals and drops back down to the
 * grass. It is hand-authored, not generated, so it teaches the controls in order:
 *
 *  1-3  meadow, low and wide     — learn to steer and hold a line
 *  4-6  meadow into the treeline — learn to climb with the pitch control
 *  7-9  the wood, tight and low  — learn to turn without clipping the canopy
 * 10-12 the range, on thermals  — learn to use lift instead of stamina
 * 13-14 the glide home          — a rest beat before the loop closes
 *
 * Pure simulation of positions and pass tests, so the JVM tests can check that the loop closes,
 * that every gate is reachable from the one before it, and that none is buried in the ground.
 */
class Route(private val field: BiomeField) {

    companion object {
        /** How far off the gate's centre a bird may pass and still count it. */
        const val GATE_RADIUS = 8.5f

        /** Waypoints: angle around the loop (radians), distance from the start (m), height. */
        private val WAYPOINTS = arrayOf(
            // meadow: the opening run, low over open grass
            floatArrayOf(0.00f, 130f, 9f),
            floatArrayOf(0.26f, 150f, 11f),
            floatArrayOf(0.52f, 168f, 12f),
            // climbing out of the grass toward the treeline
            floatArrayOf(0.80f, 185f, 18f),
            floatArrayOf(1.08f, 200f, 26f),
            floatArrayOf(1.36f, 212f, 34f),
            // the wood: tight turns between the crowns
            floatArrayOf(1.68f, 224f, 30f),
            floatArrayOf(2.02f, 238f, 26f),
            floatArrayOf(2.36f, 250f, 34f),
            // the range: on the thermals, up the saddles
            floatArrayOf(2.72f, 262f, 58f),
            floatArrayOf(3.10f, 250f, 76f),
            floatArrayOf(3.50f, 232f, 62f),
            // the glide home: a long rest beat back to the start
            floatArrayOf(4.05f, 200f, 30f),
            floatArrayOf(4.75f, 160f, 14f),
        )

        const val COUNT = 14
    }

    /** Gate centres, filled by [build]. */
    val x = FloatArray(WAYPOINTS.size)
    val y = FloatArray(WAYPOINTS.size)
    val z = FloatArray(WAYPOINTS.size)

    /** Ground height under each gate, so the ring is always clear of the terrain. */
    val ground = FloatArray(WAYPOINTS.size)

    /** Index of the gate the player is flying to. */
    var next = 0
        private set

    /** Gates cleared this flight. */
    var cleared = 0
        private set

    /** Gates cleared since the last miss/restart, used for the streak readout. */
    var streak = 0
        private set

    /** True for one frame when a gate is passed. */
    var justPassed = false
        private set

    var buildCount = 0
        private set

    init {
        build()
    }

    /** Places every gate from the waypoint table, lifted clear of whatever is under it. */
    fun build(seed: Int = 0) {
        val sample = FloatArray(4)
        for (i in 0 until COUNT) {
            val w = WAYPOINTS[i % WAYPOINTS.size]
            // a small deterministic drift per run so the loop is not identical every flight
            val drift = if (seed == 0) 0f else ((seed * 37 + i * 53) % 21 - 10) * 0.6f
            val angle = w[0] + drift * 0.004f
            val dist = w[1] + drift
            x[i] = sin(angle) * dist
            z[i] = -cos(angle) * dist
            field.sample(x[i], z[i], sample)
            ground[i] = sample[0]
            // never closer than the gate radius to the ground, so the ring is always flyable
            y[i] = maxOf(ground[i] + w[2], ground[i] + GATE_RADIUS + 1.5f)
        }
        buildCount++
    }

    fun reset() {
        next = 0
        cleared = 0
        streak = 0
        justPassed = false
    }

    /**
     * Tests a frame against the gate the player is flying to.
     *
     * @return true when a gate was just passed. The caller gives score and a stamina refund.
     */
    fun update(px: Float, py: Float, pz: Float): Boolean {
        justPassed = false
        val dx = px - x[next]
        val dy = py - y[next]
        val dz = pz - z[next]
        val d2 = dx * dx + dy * dy + dz * dz
        if (d2 > GATE_RADIUS * GATE_RADIUS) return false
        justPassed = true
        cleared++
        streak++
        next = (next + 1) % COUNT
        return true
    }

    /** A gate missed so long ago that the route stopped reading: skip ahead, keep the loop. */
    fun skipAhead() {
        streak = 0
        next = (next + 1) % COUNT
    }

    /** Distance to the gate being flown to, for the HUD cursor and compass. */
    fun distanceToNext(px: Float, py: Float, pz: Float): Float {
        val dx = px - x[next]
        val dy = py - y[next]
        val dz = pz - z[next]
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    /** Compass bearing of the next gate from the player, degrees clockwise from north. */
    fun bearingToNext(px: Float, pz: Float): Float {
        val dx = x[next] - px
        val dz = z[next] - pz
        var deg = Math.toDegrees(atan2(dx.toDouble(), (-dz).toDouble())).toFloat()
        if (deg < 0f) deg += 360f
        return deg
    }

    /** Height of the next gate above the player's own, for the climb/descend cue. */
    fun heightToNext(py: Float): Float = y[next] - py

    /** Which region a gate sits in, for the route line on the map. */
    fun regionOf(index: Int): Int = field.dominant(x[index % COUNT], z[index % COUNT])

    /** How the loop is paced, one word per gate, for the route panel. */
    fun beatOf(index: Int): String {
        val i = index % COUNT
        return when {
            i < 3 -> "Open grass"
            i < 6 -> "Climbing out"
            i < 9 -> "The wood"
            i < 12 -> "The range"
            else -> "Glide home"
        }
    }

    /** Total length of the loop in metres, so a flight's progress can be reported in percent. */
    fun loopLength(): Float {
        var total = 0f
        for (i in 0 until COUNT) {
            val j = (i + 1) % COUNT
            val dx = x[j] - x[i]
            val dy = y[j] - y[i]
            val dz = z[j] - z[i]
            total += sqrt(dx * dx + dy * dy + dz * dz)
        }
        return total
    }

    /** True when the two gates' heights differ by less than the bird can climb in one gate. */
    fun climbIsReachable(from: Int, to: Int): Boolean {
        val a = from % COUNT
        val b = to % COUNT
        val dx = x[b] - x[a]
        val dz = z[b] - z[a]
        val flat = sqrt(dx * dx + dz * dz)
        val rise = y[b] - y[a]
        // the flight model climbs at about 1.4 m per metre travelled at full pitch
        return rise <= flat * 1.4f + GATE_RADIUS
    }

    fun isFarFromGround(index: Int): Boolean =
        y[index % COUNT] - ground[index % COUNT] >= GATE_RADIUS

    fun withinReach(index: Int): Boolean {
        val a = index % COUNT
        val b = (index + 1) % COUNT
        val dx = x[b] - x[a]
        val dz = z[b] - z[a]
        return sqrt(dx * dx + dz * dz) < 260f
    }

    fun finiteAt(index: Int): Boolean {
        val i = index % COUNT
        return x[i].isFinite() && y[i].isFinite() && z[i].isFinite() && abs(y[i]) < 4000f
    }
}