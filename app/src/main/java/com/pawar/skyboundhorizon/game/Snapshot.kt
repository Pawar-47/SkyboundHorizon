package com.pawar.skyboundhorizon.game

/** Immutable view of the simulation, published once per frame for the HUD and menus. */
data class Snapshot(
    val mode: Int = Mode.LOADING,
    val health: Float = 1f,
    val stamina: Float = 1f,
    val speed: Float = 0f,
    val altitude: Float = 0f,
    val heading: Float = 0f,
    val score: Int = 0,
    val shards: Int = 0,
    val biome: String = "",
    val distance: Float = 0f,
    val elapsed: Float = 0f,
    val loading: Float = 0f,
    val level: Int = 1,
    val xp: Int = 0,
    val best: Int = 0,
    val boosting: Boolean = false,
    val rollReady: Boolean = true,
    val threat: Float = 0f,
    val lastRunShards: Int = 0,
    val lastRunScore: Int = 0,
    val newBest: Boolean = false,
    val fps: Int = 0,
    val message: String? = null,

    // ---- the sky-gate route
    /** The gate being flown to, 1-based, for the HUD counter. */
    val gate: Int = 1,
    val gateTotal: Int = 1,
    /** Compass bearing of that gate, degrees clockwise from north. */
    val gateBearing: Float = 0f,
    /** Metres to that gate. */
    val gateDistance: Float = 0f,
    /** Metres the gate sits above or below the bird: positive means climb. */
    val gateHeight: Float = 0f,
    /** Gates cleared this flight, and the unbroken run of them. */
    val gatesCleared: Int = 0,
    val gateStreak: Int = 0,
    /** The beat of the loop the next gate belongs to ("The wood", "The range", …). */
    val gateBeat: String = "",
    /** Thermal strength under the bird, 0..1, for the lift cue. */
    val thermal: Float = 0f,
    /** True while the wing is brushing the ground. */
    val skimming: Boolean = false,
)

object Mode {
    const val LOADING = 0
    const val TITLE = 1
    const val FLYING = 2
    const val PAUSED = 3
    const val RESULTS = 4
}

object UiCommand {
    const val START_FLIGHT = 1
    const val PAUSE = 2
    const val RESUME = 3
    const val END_FLIGHT = 4
    const val QUIT_TO_TITLE = 5
    const val APPLY_QUALITY = 6
    const val APPLY_LOADOUT = 7
}