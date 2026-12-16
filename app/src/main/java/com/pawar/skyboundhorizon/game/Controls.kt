package com.pawar.skyboundhorizon.game

import kotlin.math.abs

/**
 * Combines the touch controls with a keyboard or gamepad, and turns key and axis input into
 * the same [InputState] the flight model already reads. Pure Kotlin so the mapping is
 * covered by the JVM tests.
 */
object Controls {
    /** Deflection below this counts as centred, so a resting stick never steers. */
    const val DEADZONE = 0.18f

    fun deadzone(value: Float): Float = if (abs(value) < DEADZONE) 0f else value.coerceIn(-1f, 1f)

    fun merge(touch: InputState, pad: InputState): InputState = InputState(
        stickX = (touch.stickX + deadzone(pad.stickX)).coerceIn(-1f, 1f),
        stickY = (touch.stickY + deadzone(pad.stickY)).coerceIn(-1f, 1f),
        boosting = touch.boosting || pad.boosting,
        diving = touch.diving || pad.diving,
        roll = touch.roll || pad.roll,
    )
}

/** Logical controls a key or gamepad button can hold down. */
class PadInput {

    companion object {
        const val LEFT = 0
        const val RIGHT = 1
        const val UP = 2
        const val DOWN = 3
        const val BOOST = 4
        const val DIVE = 5
        const val ROLL = 6

        private const val TRIGGER = 0.35f
    }

    private val held = HashSet<Int>()

    /** Left stick in flight convention: x right, y up (pull up). */
    var axisX = 0f
    var axisY = 0f

    /** Analogue triggers, 0..1. */
    var triggerBoost = 0f
    var triggerDive = 0f

    fun set(action: Int, pressed: Boolean) {
        if (pressed) held.add(action) else held.remove(action)
    }

    fun isHeld(action: Int): Boolean = action in held

    fun clear() {
        held.clear()
        axisX = 0f
        axisY = 0f
        triggerBoost = 0f
        triggerDive = 0f
    }

    fun state(): InputState {
        var x = Controls.deadzone(axisX)
        var y = Controls.deadzone(axisY)
        if (LEFT in held) x -= 1f
        if (RIGHT in held) x += 1f
        if (UP in held) y += 1f
        if (DOWN in held) y -= 1f
        return InputState(
            stickX = x.coerceIn(-1f, 1f),
            stickY = y.coerceIn(-1f, 1f),
            boosting = BOOST in held || triggerBoost > TRIGGER,
            diving = DIVE in held || triggerDive > TRIGGER,
            roll = ROLL in held,
        )
    }
}
