package com.pawar.skyboundhorizon.game

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Third person chase camera with spring damping, bank coupling (the horizon leans slightly with
 * the bird) and a speed driven FOV kick.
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

    fun snap(player: Player) {
        val dist = Tuning.CAM_DISTANCE
        position[0] = player.pos[0] - player.forward[0] * dist + player.up[0] * Tuning.CAM_HEIGHT
        position[1] = player.pos[1] - player.forward[1] * dist + player.up[1] * Tuning.CAM_HEIGHT
        position[2] = player.pos[2] - player.forward[2] * dist + player.up[2] * Tuning.CAM_HEIGHT
        target[0] = player.pos[0] + player.forward[0] * 8f
        target[1] = player.pos[1] + player.forward[1] * 8f
        target[2] = player.pos[2] + player.forward[2] * 8f
        up[0] = player.up[0] * 0.34f
        up[1] = 1f * 0.66f + player.up[1] * 0.34f
        up[2] = player.up[2] * 0.34f
        normalize(up)
    }

    fun addShake(amount: Float) {
        if (shakeScale <= 0f) return
        shake = (shake + amount * shakeScale).coerceAtMost(1.4f)
    }

    fun update(dt: Float, player: Player, groundY: Float, cinematic: Boolean) {
        time += dt
        val dist = if (cinematic) Tuning.CAM_DISTANCE * 1.45f else Tuning.CAM_DISTANCE
        val height = if (cinematic) Tuning.CAM_HEIGHT * 1.5f else Tuning.CAM_HEIGHT

        val dx = player.pos[0] - player.forward[0] * dist + player.up[0] * height
        val dy = player.pos[1] - player.forward[1] * dist + player.up[1] * height
        val dz = player.pos[2] - player.forward[2] * dist + player.up[2] * height

        val k = 1f - exp(-dt * 7.5f)
        position[0] += (dx - position[0]) * k
        position[1] += (dy - position[1]) * k
        position[2] += (dz - position[2]) * k

        val tk = 1f - exp(-dt * 12f)
        target[0] += ((player.pos[0] + player.forward[0] * 9f) - target[0]) * tk
        target[1] += ((player.pos[1] + player.forward[1] * 9f) - target[1]) * tk
        target[2] += ((player.pos[2] + player.forward[2] * 9f) - target[2]) * tk

        // lean the horizon with the bird, damped so it never feels drunk
        val lean = if (cinematic) 0.18f else 0.30f
        up[0] += (player.up[0] * lean + 0f * (1f - lean) - up[0]) * (1f - exp(-dt * 4f))
        up[1] += (player.up[1] * lean + 1f * (1f - lean) - up[1]) * (1f - exp(-dt * 4f))
        up[2] += (player.up[2] * lean - up[2]) * (1f - exp(-dt * 4f))
        normalize(up)

        // never clip through a hill
        if (position[1] < groundY + 2.5f) position[1] = groundY + 2.5f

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

    private fun normalize(v: FloatArray) {
        val len = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        if (len > 1e-5f) {
            v[0] /= len; v[1] /= len; v[2] /= len
        } else {
            v[1] = 1f
        }
    }
}