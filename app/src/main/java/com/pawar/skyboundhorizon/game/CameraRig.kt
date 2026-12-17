package com.pawar.skyboundhorizon.game

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Chase camera locked directly behind the bird.
 *
 * It follows a smoothed flight axis rather than the bird's banked frame, so a barrel roll or a
 * hard turn never swings the camera off to one side: the bird stays in the middle of the frame
 * with its whole back to the player, and the horizon leans only enough to read the turn. The
 * camera sits on that axis and looks straight down it, so the view is never oblique.
 */
class CameraRig {

    val position = floatArrayOf(0f, 160f, 12f)
    val target = floatArrayOf(0f, 150f, 0f)
    val up = floatArrayOf(0f, 1f, 0f)
    var fov = Tuning.CAM_FOV
        private set

    /** 1 normally, 0 when the player turns camera shake off in settings. */
    var shakeScale = 1f

    private var shake = 0f
    private var time = 0f
    private var climbBoost = 0f
    private var skimDip = 0f

    /** Smoothed flight axis. The camera rides this, never the bird's instantaneous basis. */
    private var axisX = 0f
    private var axisY = 0f
    private var axisZ = -1f

    private fun snapAxis(player: Player) {
        axisX = player.forward[0]
        axisY = player.forward[1]
        axisZ = player.forward[2]
        normalizeAxis()
        climbBoost = 0f
        skimDip = 0f
    }

    private fun normalizeAxis() {
        val len = sqrt(axisX * axisX + axisY * axisY + axisZ * axisZ)
        if (len > 1e-5f) {
            axisX /= len; axisY /= len; axisZ /= len
        } else {
            axisX = 0f; axisY = 0f; axisZ = -1f
        }
    }

    fun snap(player: Player) {
        snapAxis(player)
        val dist = Tuning.CAM_DISTANCE
        position[0] = player.pos[0] - axisX * dist
        position[1] = player.pos[1] - axisY * dist + Tuning.CAM_HEIGHT
        position[2] = player.pos[2] - axisZ * dist
        target[0] = player.pos[0] + axisX * LOOK_AHEAD
        target[1] = player.pos[1] + axisY * LOOK_AHEAD + AIM_RISE
        target[2] = player.pos[2] + axisZ * LOOK_AHEAD
        setLevelUp()
    }

    fun addShake(amount: Float) {
        if (shakeScale <= 0f) return
        shake = (shake + amount * shakeScale).coerceAtMost(1.4f)
    }

    /**
     * The level up vector of the flight axis. right = axis x worldUp = (-az, 0, ax);
     * up = right x axis = (-ax*ay, ax^2 + az^2, -az*ay). Normalised, with world up as the
     * fallback for a vertical axis.
     */
    private fun setLevelUp() {
        val rx = -axisZ
        val rz = axisX
        val rl = sqrt(rx * rx + rz * rz)
        if (rl > 1e-4f) {
            val nrx = rx / rl
            val nrz = rz / rl
            up[0] = -nrz * axisY
            up[1] = nrz * axisX - nrx * axisZ
            up[2] = nrx * axisY
        } else {
            up[0] = 0f; up[1] = 1f; up[2] = 0f
        }
        val ul = sqrt(up[0] * up[0] + up[1] * up[1] + up[2] * up[2])
        if (ul > 1e-4f) {
            up[0] /= ul; up[1] /= ul; up[2] /= ul
        } else {
            up[0] = 0f; up[1] = 1f; up[2] = 0f
        }
    }

    fun update(dt: Float, player: Player, groundY: Float, cinematic: Boolean) {
        time += dt

        // Follow the flight axis with a short lag: enough to smooth a wobble, short enough
        // that the bird is always centred. A climb pulls the camera down and back slightly so
        // the view rises with the bird instead of staring at its tail.
        val axisK = 1f - exp(-dt * 9f)
        axisX += (player.forward[0] - axisX) * axisK
        axisY += (player.forward[1] - axisY) * axisK
        axisZ += (player.forward[2] - axisZ) * axisK
        normalizeAxis()

        climbBoost += ((0.18f * axisY.coerceAtLeast(0f)) - climbBoost) * (1f - exp(-dt * 5f))
        val zoom = if (cinematic) 1.45f else 1f
        val dist = Tuning.CAM_DISTANCE * zoom * (1f + climbBoost)
        val dx = player.pos[0] - axisX * dist
        val dy = player.pos[1] - axisY * dist + Tuning.CAM_HEIGHT * zoom
        val dz = player.pos[2] - axisZ * dist
        val k = 1f - exp(-dt * 14f)
        position[0] += (dx - position[0]) * k
        position[1] += (dy - position[1]) * k
        position[2] += (dz - position[2]) * k

        // Look straight down the axis a little ahead of the bird, aimed a touch high so the
        // whole bird sits low in the frame with its back to the player.
        val tk = 1f - exp(-dt * 16f)
        target[0] += ((player.pos[0] + axisX * LOOK_AHEAD) - target[0]) * tk
        target[1] += ((player.pos[1] + axisY * LOOK_AHEAD + AIM_RISE) - target[1]) * tk
        target[2] += ((player.pos[2] + axisZ * LOOK_AHEAD) - target[2]) * tk

        // The horizon stays exactly level: the world never tilts, so the view is never
        // oblique and only the bird's own bank shows the turn.
        setLevelUp()

        // Never clip through the ground: a skimmer's camera belongs in the grass with it.
        val floor = groundY + 0.7f
        if (position[1] < floor) position[1] = floor

        // a wing brushing the field kicks the camera once per contact
        if (player.skimming && skimDip <= 0f) skimDip = 1f
        if (skimDip > 0f) {
            position[1] += sin(time * 34f) * 0.05f * skimDip
            skimDip *= exp(-dt * 6f)
            if (skimDip < 0.01f) skimDip = 0f
        }

        if (shake > 0.001f) {
            val amp = shake * 0.28f
            position[0] += sin(time * 47f) * amp
            position[1] += cos(time * 53f) * amp * 0.7f
            position[2] += sin(time * 61f) * amp
            shake *= exp(-dt * 4.5f)
        }

        val speedT = ((player.speed - Tuning.BASE_SPEED) / (Tuning.BOOST_SPEED + Tuning.DIVE_SPEED)).coerceIn(0f, 1f)
        val targetFov = Tuning.CAM_FOV + (Tuning.CAM_FOV_BOOST - Tuning.CAM_FOV) * speedT
        fov += (targetFov - fov) * (1f - exp(-dt * 3.5f))
    }

    companion object {
        /**
         * How far ahead of the bird the camera aims and how far above it. A short look-ahead and a
         * small rise keep the bird itself at the centre of the view rather than small at the far end:
         * the view runs along the flight axis just above the camera's own height, so the bird's whole
         * back fills the near frame with its tail nearest the camera.
         */
        const val LOOK_AHEAD = 1.4f

        const val AIM_RISE = 0.30f
    }
}