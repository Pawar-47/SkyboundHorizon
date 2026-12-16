package com.pawar.skyboundhorizon.game

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Arcade bird flight. Heading/pitch drive a real orthonormal basis, the bank is a smoothed
 * function of the turn rate (so the bird leans into turns), and manoeuvres spend stamina.
 */
class Player {

    val pos = floatArrayOf(0f, 150f, 0f)
    val forward = floatArrayOf(0f, 0f, -1f)
    val right = floatArrayOf(1f, 0f, 0f)
    val up = floatArrayOf(0f, 1f, 0f)

    var heading = 0f
        private set
    var pitch = 0f
        private set
    var bank = 0f
        private set
    var speed = Tuning.BASE_SPEED
        private set
    var health = 1f
        private set
    var stamina = 1f
        private set
    var rollTime = 0f
        private set
    var rollCooldown = 0f
        private set
    var invulnerable = 0f
        private set
    var distance = 0f
        private set
    var boosting = false
        private set
    var diving = false
        private set
    var flapPhase = 0f
        private set
    var crashed = false
        private set
    var lastDamage = 0f
        private set

    private var yawRate = 0f

    // Workshop effects, set when a flight starts; 1 means no upgrade is bought.
    private var speedScale = 1f
    private var damageScale = 1f
    private var staminaScale = 1f

    fun configure(speed: Float, damage: Float, stamina: Float) {
        speedScale = speed.coerceIn(0.8f, 1.6f)
        damageScale = damage.coerceIn(0.4f, 1f)
        staminaScale = stamina.coerceIn(0.5f, 2f)
    }

    fun reset(x: Float, y: Float, z: Float, headingRad: Float = 0f) {
        pos[0] = x; pos[1] = y; pos[2] = z
        heading = headingRad
        pitch = 0f
        bank = 0f
        speed = Tuning.BASE_SPEED
        health = 1f
        stamina = 1f
        rollTime = 0f
        rollCooldown = 0f
        invulnerable = 0f
        distance = 0f
        crashed = false
        lastDamage = 0f
        boosting = false
        diving = false
        recomputeBasis()
    }

    fun update(dt: Float, input: InputState, groundHeight: Float) {
        if (crashed) return
        lastDamage = 0f

        // ---- rotation
        val targetYaw = input.stickX * Tuning.YAW_RATE
        yawRate += (targetYaw - yawRate) * minOf(1f, dt * 9f)
        heading += yawRate * dt

        val targetPitch = input.stickY * Tuning.PITCH_RATE
        pitch = (pitch + targetPitch * dt).coerceIn(-Tuning.MAX_PITCH, Tuning.MAX_PITCH)
        if (abs(targetPitch) < 0.01f) {
            // ease back to level slowly when the stick is centred
            pitch *= (1f - minOf(1f, dt * 0.35f))
        }
        // gentle automatic roll-out so you cannot stall on a wingtip
        bank += ((-yawRate * 0.62f) - bank) * minOf(1f, dt * 3.2f)

        // ---- manoeuvres
        if (rollCooldown > 0f) rollCooldown -= dt
        if (rollTime > 0f) {
            rollTime -= dt
            if (rollTime <= 0f) rollCooldown = Tuning.ROLL_COOLDOWN
        }
        if (input.roll && rollTime <= 0f && rollCooldown <= 0f && stamina > Tuning.ROLL_COST) {
            rollTime = Tuning.ROLL_TIME
            stamina -= Tuning.ROLL_COST
            invulnerable = Tuning.ROLL_TIME + 0.25f
        }
        if (invulnerable > 0f) invulnerable -= dt

        boosting = input.boosting && stamina > 0.01f
        diving = input.diving
        if (boosting) {
            stamina = (stamina - dt * Tuning.STAMINA_DRAIN).coerceAtLeast(0f)
        } else {
            stamina = (stamina + dt * Tuning.STAMINA_REGEN * staminaScale).coerceAtMost(1f)
        }

        // ---- speed
        val diveFactor = (-pitch).coerceIn(-1f, 1f)
        val targetSpeed = (Tuning.BASE_SPEED +
            (if (boosting) Tuning.BOOST_SPEED else 0f) +
            (if (diving) Tuning.DIVE_SPEED else 0f) +
            diveFactor * 16f) * speedScale
        speed += (targetSpeed - speed) * minOf(1f, dt * 1.4f)
        speed = speed.coerceIn(8f, 78f * speedScale)

        recomputeBasis()

        val step = speed * dt
        pos[0] += forward[0] * step
        pos[1] += forward[1] * step
        pos[2] += forward[2] * step
        distance += step

        // ---- ground contact
        val floor = groundHeight + 2.2f
        if (pos[1] < floor) {
            pos[1] = floor
            speed = (speed * 0.55f).coerceAtLeast(9f)
            if (pitch < 0f) pitch = 0.02f
            if (invulnerable <= 0f) {
                val dmg = Tuning.CRASH_DAMAGE * dt * 2.4f * damageScale
                health = (health - dmg).coerceAtLeast(0f)
                lastDamage = dmg
            }
            if (health <= 0f) crashed = true
        }

        // wings beat harder while climbing or boosting
        val beatRate = 7.0f + (-pitch).coerceIn(-1f, 1f) * 2.5f + (if (boosting) 3.5f else 0f)
        flapPhase += dt * beatRate
        if (flapPhase > 6.2831855f) flapPhase -= 6.2831855f
    }

    fun applyRollVisual(): Float {
        if (rollTime <= 0f) return 0f
        val t = 1f - (rollTime / Tuning.ROLL_TIME)
        return t * 6.2831855f
    }

    /** External damage (predator strike). Ignored while invulnerable or after a crash. */
    fun damage(amount: Float) {
        if (crashed || invulnerable > 0f) return
        val dmg = amount * damageScale
        health = (health - dmg).coerceAtLeast(0f)
        lastDamage = dmg
        if (health <= 0f) crashed = true
    }

    private fun recomputeBasis() {
        val cp = cos(pitch)
        val sp = sin(pitch)
        val sh = sin(heading)
        val ch = cos(heading)
        forward[0] = cp * sh
        forward[1] = sp
        forward[2] = -cp * ch

        // right = forward x worldUp
        var rx = forward[1] * 0f - forward[2] * 1f
        var ry = forward[2] * 0f - forward[0] * 0f
        var rz = forward[0] * 1f - forward[1] * 0f
        val rl = sqrt(rx * rx + ry * ry + rz * rz)
        if (rl > 1e-4f) {
            rx /= rl; ry /= rl; rz /= rl
        } else {
            rx = 1f; ry = 0f; rz = 0f
        }

        // up = right x forward
        var ux = ry * forward[2] - rz * forward[1]
        var uy = rz * forward[0] - rx * forward[2]
        var uz = rx * forward[1] - ry * forward[0]
        val ul = sqrt(ux * ux + uy * uy + uz * uz)
        if (ul > 1e-4f) {
            ux /= ul; uy /= ul; uz /= ul
        } else {
            ux = 0f; uy = 1f; uz = 0f
        }

        // bank the frame around the forward axis
        val b = bank + applyRollVisual()
        val cb = cos(b)
        val sb = sin(b)
        right[0] = rx * cb - ux * sb
        right[1] = ry * cb - uy * sb
        right[2] = rz * cb - uz * sb
        up[0] = ux * cb + rx * sb
        up[1] = uy * cb + ry * sb
        up[2] = uz * cb + rz * sb
    }

    fun headingDegrees(): Float {
        var deg = Math.toDegrees(heading.toDouble()).toFloat() % 360f
        if (deg < 0f) deg += 360f
        return deg
    }
}