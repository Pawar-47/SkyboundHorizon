package com.pawar.skyboundhorizon.game

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * The settings toggle for camera shake: with the scale at zero an impact must leave the
 * camera exactly where it would have been, and with it on the impact must be felt.
 */
class CameraRigTest {

    @Test
    fun shakeScaleZeroSilencesImpactShake() {
        val player = Player()
        player.reset(0f, 300f, 0f, 0f)

        val still = CameraRig()
        still.snap(player)
        still.update(1f / 60f, player, 60f, false)

        val quiet = CameraRig()
        quiet.shakeScale = 0f
        quiet.snap(player)
        quiet.addShake(1f)
        quiet.update(1f / 60f, player, 60f, false)

        for (i in 0..2) {
            assertTrue(
                "camera shake off must not move the camera",
                abs(still.position[i] - quiet.position[i]) < 1e-4f
            )
        }
    }

    @Test
    fun defaultRigShakesOnAnImpact() {
        val player = Player()
        player.reset(0f, 300f, 0f, 0f)

        val still = CameraRig()
        still.snap(player)
        still.update(1f / 60f, player, 60f, false)

        val shaken = CameraRig()
        shaken.snap(player)
        shaken.addShake(1f)
        shaken.update(1f / 60f, player, 60f, false)

        assertTrue(
            "an impact must move the camera while shake is on",
            abs(still.position[0] - shaken.position[0]) > 1e-3f
        )
    }
}
