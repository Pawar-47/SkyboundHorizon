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
    const val BASE_SPEED = 22.0f
    const val BOOST_SPEED = 27.0f
    const val DIVE_SPEED = 18.0f
    const val YAW_RATE = 1.35f
    const val PITCH_RATE = 1.05f
    const val MAX_PITCH = 1.42f
    const val STAMINA_DRAIN = 0.30f
    const val STAMINA_REGEN = 0.16f
    const val ROLL_COST = 0.16f
    const val ROLL_TIME = 0.62f
    const val ROLL_COOLDOWN = 0.35f
    const val CRASH_DAMAGE = 0.55f

    /**
     * How low the bird flies. A walker stands with their eyes at about 1.7 m, and the wing
     * skims just above that: the world reads at human scale, hedgerows and trunks rush past,
     * and the mountains are something you look up at until you choose to climb. Steering up
     * is always free, so the ceiling is the sky, not the terrain.
     */
    const val GROUND_CLEARANCE = 1.4f

    /** A vertical descent faster than this is a hard landing; below it, the wing just skims. */
    const val HARD_LANDING = 22.0f

    /**
     * The chase camera sits directly at the bird's tail and aims at the bird itself: [CAM_DISTANCE]
     * behind, [CAM_HEIGHT] above it, and the view runs along the flight axis. The bird is therefore
     * in the lower-middle of the frame, large and centred, seen from straight behind its back, and
     * the whole bird stays in the picture at every attitude and field of view.
     */
    const val CAM_DISTANCE = 4.4f
    const val CAM_HEIGHT = 0.45f
    const val CAM_FOV = 68.0f
    const val CAM_FOV_BOOST = 78.0f
}