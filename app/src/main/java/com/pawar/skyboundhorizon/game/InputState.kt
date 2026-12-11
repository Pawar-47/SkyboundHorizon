package com.pawar.skyboundhorizon.game

/** What the HUD reports to the simulation every frame. */
data class InputState(
    val stickX: Float = 0f,
    val stickY: Float = 0f,
    val boosting: Boolean = false,
    val diving: Boolean = false,
    val roll: Boolean = false,
)

/** Shared shaping constants so the tuning lives in one place. */
object Tuning {
    const val BASE_SPEED = 25.0f
    const val BOOST_SPEED = 30.0f
    const val DIVE_SPEED = 20.0f
    const val YAW_RATE = 1.35f
    const val PITCH_RATE = 1.05f
    const val MAX_PITCH = 1.42f
    const val STAMINA_DRAIN = 0.30f
    const val STAMINA_REGEN = 0.16f
    const val ROLL_COST = 0.16f
    const val ROLL_TIME = 0.62f
    const val ROLL_COOLDOWN = 0.35f
    const val CRASH_DAMAGE = 0.55f
    const val CAM_DISTANCE = 7.5f
    const val CAM_HEIGHT = 1.85f
    const val CAM_FOV = 62.0f
    const val CAM_FOV_BOOST = 74.0f
}