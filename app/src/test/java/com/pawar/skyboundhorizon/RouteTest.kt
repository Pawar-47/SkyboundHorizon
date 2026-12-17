package com.pawar.skyboundhorizon

import com.pawar.skyboundhorizon.game.Route
import com.pawar.skyboundhorizon.world.BiomeField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/**
 * The flight route: fourteen gates around one valley. These checks are the level-design gate —
 * the loop must close, every gate must be clear of the ground, every gate must be reachable from
 * the one before it, and the pass test must fire exactly once per gate.
 */
class RouteTest {

    private val field = BiomeField()
    private val route = Route(field)

    @Test
    fun theLoopIsFourteenGatesAndCloses() {
        assertEquals(14, Route.COUNT)
        assertEquals(Route.COUNT, route.x.size)
        for (i in 0 until Route.COUNT) {
            assertTrue("gate $i is finite", route.finiteAt(i))
        }
        // the last gate connects back to the first, so the loop has no dead end
        val dx = route.x[0] - route.x[Route.COUNT - 1]
        val dz = route.z[0] - route.z[Route.COUNT - 1]
        val gap = sqrt(dx * dx + dz * dz)
        assertTrue("the loop must close, last to first was $gap m", gap < 300f)
        assertTrue("the loop has real length", route.loopLength() > 800f)
    }

    @Test
    fun everyGateIsClearOfTheGroundAndClimbable() {
        for (i in 0 until Route.COUNT) {
            assertTrue("gate $i must sit clear of the ground", route.isFarFromGround(i))
            assertTrue(
                "gate $i to ${i + 1} must be reachable by the flight model",
                route.climbIsReachable(i, i + 1)
            )
            assertTrue("gate $i must be near the one before it", route.withinReach(i))
        }
    }

    @Test
    fun theRouteOpensLowAndClimbsTheRange() {
        // the first gates are low meadow air, the range gates are high
        assertTrue("the opening gate must be low, was ${route.y[0]}", route.y[0] < 60f)
        var rangeTop = 0f
        for (i in 9..11) if (route.y[i] > rangeTop) rangeTop = route.y[i]
        assertTrue("the range gates must climb, top was $rangeTop", rangeTop > route.y[0] + 40f)
        // the gates come down off the range and glide home low: the last is not the highest
        var highest = 0f
        for (i in 0 until Route.COUNT) if (route.y[i] > highest) highest = route.y[i]
        assertTrue("the loop must come home low, last ${route.y[Route.COUNT - 1]} of $highest",
            route.y[Route.COUNT - 1] < highest - 20f)
        assertTrue("the last beat is the glide home", route.beatOf(Route.COUNT - 1) == "Glide home")

        // ground clearance: a gate is defined as ground + its waypoint height, so no gate is
        // buried and none is over the treeline without a climb
        for (i in 0 until Route.COUNT) {
            val clearance = route.y[i] - route.ground[i]
            assertTrue("gate $i clears its ground by $clearance m", clearance >= Route.GATE_RADIUS)
        }
    }

    @Test
    fun passingAGateAdvancesOnceAndOnlyOnContact() {
        route.reset()
        assertEquals(0, route.cleared)
        assertEquals(0, route.next)
        // far away: no pass
        assertTrue(!route.update(route.x[0] + 500f, route.y[0], route.z[0]))
        assertEquals(0, route.next)
        // right on it: one pass, then the route moves on
        assertTrue(route.update(route.x[0], route.y[0], route.z[0]))
        assertEquals(1, route.cleared)
        assertEquals(1, route.next)
        assertEquals(1, route.streak)
        // standing on the same spot again does not clear the next gate
        assertTrue(!route.update(route.x[0], route.y[0], route.z[0]))
        assertEquals(1, route.cleared)
    }

    @Test
    fun theWholeLoopCanBeFlownThrough() {
        route.reset()
        for (i in 0 until Route.COUNT) {
            assertTrue("gate $i must be passable", route.update(route.x[i], route.y[i], route.z[i]))
        }
        assertEquals(Route.COUNT, route.cleared)
        assertEquals("the loop wraps back to the first gate", 0, route.next)
    }

    @Test
    fun theCuesPointAtTheRightGate() {
        route.reset()
        val d = route.distanceToNext(route.x[0], route.y[0], route.z[0])
        assertEquals("standing on the gate is zero distance", 0f, d, 0.01f)
        val h = route.heightToNext(route.y[0] - 10f)
        assertTrue("the gate is above a bird ten metres under it", h > 9f)
        val bearing = route.bearingToNext(route.x[0], route.z[0] + 50f)
        assertTrue("the bearing is a compass heading", bearing >= 0f && bearing < 360f)
    }

    @Test
    fun everyGateBelongsToAReadableBeat() {
        val beats = HashSet<String>()
        for (i in 0 until Route.COUNT) {
            val beat = route.beatOf(i)
            assertTrue("beat $i must be named", beat.isNotBlank())
            beats.add(beat)
            assertTrue("gate $i must land in a region", route.regionOf(i) in 0..2)
        }
        assertTrue("the loop must have a few distinct beats, had ${beats.size}", beats.size >= 4)
    }

    @Test
    fun aRunSeedDriftsTheRouteButKeepsItValid() {
        val a = Route(field)
        val b = Route(field)
        a.build(seed = 0)
        b.build(seed = 7)
        // both are flyable; the gates differ a little so every run is not identical
        for (i in 0 until Route.COUNT) {
            assertTrue("seeded gate $i is clear", b.isFarFromGround(i))
            assertTrue("seeded gate $i is finite", b.finiteAt(i))
        }
        assertTrue("the seed moves the route", a.x[0] != b.x[0] || a.z[0] != b.z[0])
    }
}