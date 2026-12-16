package com.pawar.skyboundhorizon.render

/**
 * What the renderer needs from a bird in the scene: the sculpted [BirdModel] with its two
 * segment flapping wings, or a real glTF bird ([GltfBird]) placed as a whole.
 */
interface BirdActor {

    var visible: Boolean

    /** Places the bird with a right/up/forward basis, and animates the wing beat. */
    fun pose(
        px: Float, py: Float, pz: Float,
        rx: Float, ry: Float, rz: Float,
        ux: Float, uy: Float, uz: Float,
        fx: Float, fy: Float, fz: Float,
        flapPhase: Float,
        bank: Float = 0f,
    )

    fun destroy()
}
