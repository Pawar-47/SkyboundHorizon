package com.pawar.skyboundhorizon.game

import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A storm drake: patrols at a distance, then telegraphs a strike with a pull-up and a long
 * living warning before it commits to a straight dash. A barrel roll during the telegraph makes
 * the strike miss, which is the whole point of the manoeuvre.
 *
 * Pure simulation: the renderer feeds it the player and poses its bird model.
 */
class Predator(private val lane: Int) {

    companion object {
        const val PATROL = 0
        const val TELEGRAPH = 1
        const val DASH = 2
        const val RECOVER = 3

        private const val PATROL_SPEED = 31f
        private const val DASH_SPEED = 64f
        private const val TELEGRAPH_TIME = 1.55f
        private const val DASH_TIME = 1.05f
        private const val RECOVER_TIME = 2.3f
        private const val STRIKE_RADIUS = 5.2f
    }

    val pos = floatArrayOf(0f, 0f, 0f)
    val forward = floatArrayOf(0f, 0f, 1f)
    val right = floatArrayOf(1f, 0f, 0f)
    val up = floatArrayOf(0f, 1f, 0f)

    var alive = false
        private set
    var state = PATROL
        private set
    var telegraph = 0f
        private set
    var flap = 0f
        private set
    var speed = PATROL_SPEED
        private set

    private var timer = 0f
    private var struck = false
    private var orbit = 0f
    private val dashDir = floatArrayOf(0f, 0f, 1f)
    private val desired = floatArrayOf(0f, 0f, 1f)

    fun spawn(px: Float, py: Float, pz: Float, heading: Float) {
        orbit = heading + if (lane % 2 == 0) 0.6f else -0.6f
        // ahead of the bird and near it, so the drake is in view from the tail camera;
        // it takes up station by orbiting back in as the patrol runs
        val dist = 38f + lane * 8f
        pos[0] = px + sin(heading) * dist + sin(orbit) * 18f
        pos[1] = py + 5f + lane * 2f
        pos[2] = pz - cos(heading) * dist - cos(orbit) * 18f
        forward[0] = 0f; forward[1] = 0f; forward[2] = -1f
        rebuildBasis()
        alive = true
        state = PATROL
        telegraph = 0f
        timer = 0f
        struck = false
        speed = PATROL_SPEED
    }

    fun despawn() {
        alive = false
        state = PATROL
        telegraph = 0f
    }

    /**
     * @return true when this frame's dash connects with the player.
     */
    fun update(dt: Float, player: Player, groundY: Float): Boolean {
        if (!alive) return false
        timer += dt
        var hit = false

        when (state) {
            PATROL -> {
                orbit += dt * 0.32f
                val radius = 46f + lane * 12f
                val tx = player.pos[0] + sin(orbit) * radius
                val tz = player.pos[2] - cos(orbit) * radius
                val ty = max(player.pos[1] + 7f, groundY + 8f)
                steer(tx, ty, tz, dt, 2.4f)
                speed += (PATROL_SPEED - speed) * minOf(1f, dt * 2f)
                telegraph = (telegraph - dt * 2f).coerceAtLeast(0f)

                val dx = player.pos[0] - pos[0]
                val dy = player.pos[1] - pos[1]
                val dz = player.pos[2] - pos[2]
                val dist = sqrt(dx * dx + dy * dy + dz * dz)
                if (dist < 95f) {
                    state = TELEGRAPH
                    timer = 0f
                    telegraph = 0f
                    // where the player will be if they keep going
                    dashDir[0] = player.pos[0] + player.forward[0] * 26f - pos[0]
                    dashDir[1] = player.pos[1] + player.forward[1] * 26f - pos[1]
                    dashDir[2] = player.pos[2] + player.forward[2] * 26f - pos[2]
                    normalize(dashDir)
                }
            }

            TELEGRAPH -> {
                // rear up and hover: the readable tell
                telegraph = (timer / TELEGRAPH_TIME).coerceIn(0f, 1f)
                val dx = player.pos[0] - pos[0]
                val dy = player.pos[1] - pos[1]
                val dz = player.pos[2] - pos[2]
                desired[0] = dx * 0.5f
                desired[1] = dy * 0.5f + 10f
                desired[2] = dz * 0.5f
                normalize(desired)
                blendForward(desired, dt * 3.4f)
                speed += (12f - speed) * minOf(1f, dt * 3f)
                if (timer >= TELEGRAPH_TIME) {
                    state = DASH
                    timer = 0f
                    struck = false
                    dashDir[0] = player.pos[0] + player.forward[0] * 18f - pos[0]
                    dashDir[1] = player.pos[1] + player.forward[1] * 18f - pos[1]
                    dashDir[2] = player.pos[2] + player.forward[2] * 18f - pos[2]
                    normalize(dashDir)
                }
            }

            DASH -> {
                forward[0] = dashDir[0]; forward[1] = dashDir[1]; forward[2] = dashDir[2]
                speed += (DASH_SPEED - speed) * minOf(1f, dt * 9f)
                telegraph = 1f
                val dx = player.pos[0] - pos[0]
                val dy = player.pos[1] - pos[1]
                val dz = player.pos[2] - pos[2]
                val dist = sqrt(dx * dx + dy * dy + dz * dz)
                if (!struck && dist < STRIKE_RADIUS) {
                    struck = true
                    hit = true
                }
                if (timer >= DASH_TIME || dist > 260f) {
                    state = RECOVER
                    timer = 0f
                }
            }

            else -> {
                telegraph = (1f - timer / RECOVER_TIME).coerceIn(0f, 1f) * 0.4f
                val tx = player.pos[0] + forward[0] * 90f
                val ty = player.pos[1] + 20f
                val tz = player.pos[2] + forward[2] * 90f
                steer(tx, ty, tz, dt, 1.6f)
                speed += (PATROL_SPEED * 1.35f - speed) * minOf(1f, dt * 1.5f)
                if (timer >= RECOVER_TIME) {
                    state = PATROL
                    timer = 0f
                }
            }
        }

        pos[0] += forward[0] * speed * dt
        pos[1] += forward[1] * speed * dt
        pos[2] += forward[2] * speed * dt

        // ---- altitude limits
        // The player flies low, so a drake that keeps its patrol height would never be seen.
        // It hunts just above the treetops, out of the way of a skim, and drops to the player's
        // own height for the dash. The floor keeps it off the grass.
        val floor = groundY + 2.5f
        if (pos[1] < floor) pos[1] = floor

        rebuildBasis()
        val beat = if (state == DASH) 12f else if (state == TELEGRAPH) 4.5f else 6.5f
        flap = (flap + dt * beat) % 6.2831855f
        return hit
    }

    /** Distance based urgency for the HUD, 0 when calm. */
    fun threat(player: Player): Float {
        if (!alive) return 0f
        val dx = player.pos[0] - pos[0]
        val dy = player.pos[1] - pos[1]
        val dz = player.pos[2] - pos[2]
        val dist = sqrt(dx * dx + dy * dy + dz * dz)
        val proximity = (1f - (dist - 20f) / 130f).coerceIn(0f, 1f)
        return when (state) {
            TELEGRAPH -> max(telegraph, proximity * 0.8f)
            DASH -> 1f
            PATROL -> proximity * 0.45f
            else -> telegraph * 0.5f
        }
    }

    private fun steer(x: Float, y: Float, z: Float, dt: Float, rate: Float) {
        desired[0] = x - pos[0]
        desired[1] = y - pos[1]
        desired[2] = z - pos[2]
        normalize(desired)
        blendForward(desired, dt * rate)
    }

    private fun blendForward(dir: FloatArray, t: Float) {
        val k = t.coerceIn(0f, 1f)
        forward[0] += (dir[0] - forward[0]) * k
        forward[1] += (dir[1] - forward[1]) * k
        forward[2] += (dir[2] - forward[2]) * k
        normalize(forward)
    }

    private fun rebuildBasis() {
        normalize(forward)
        // right = forward x worldUp
        var rx = forward[2]
        var rz = -forward[0]
        val rl = sqrt(rx * rx + rz * rz)
        if (rl > 1e-4f) {
            rx /= rl; rz /= rl
        } else {
            rx = 1f; rz = 0f
        }
        right[0] = rx; right[1] = 0f; right[2] = rz
        // up = right x forward
        up[0] = right[1] * forward[2] - right[2] * forward[1]
        up[1] = right[2] * forward[0] - right[0] * forward[2]
        up[2] = right[0] * forward[1] - right[1] * forward[0]
        val ul = sqrt(up[0] * up[0] + up[1] * up[1] + up[2] * up[2])
        if (ul > 1e-4f) {
            up[0] /= ul; up[1] /= ul; up[2] /= ul
        } else {
            up[1] = 1f
        }
    }

    private fun normalize(v: FloatArray) {
        val len = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        if (len > 1e-5f) {
            v[0] /= len; v[1] /= len; v[2] /= len
        }
    }

    fun headingTo(player: Player): Float {
        val dx = player.pos[0] - pos[0]
        val dz = player.pos[2] - pos[2]
        val d = sqrt(dx * dx + dz * dz)
        if (d < 1e-3f) return 0f
        val cosA = (dx * forward[0] + dz * forward[2]) / d
        return acos(cosA.coerceIn(-1f, 1f))
    }
}