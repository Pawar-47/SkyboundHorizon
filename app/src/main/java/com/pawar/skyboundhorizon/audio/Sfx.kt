package com.pawar.skyboundhorizon.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool

/**
 * Menu sound effects from the JDSherbert UI pack (shipped in assets/audio).
 * Loaded once, played through a small SoundPool, and silent when the audio setting is off.
 */
object Sfx {

    private var pool: SoundPool? = null
    private var selectId = 0
    private var backId = 0
    private var openId = 0
    private var loaded = 0

    var enabled: Boolean = true
    var volume: Float = 0.55f

    fun init(context: Context) {
        if (pool != null) return
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val p = SoundPool.Builder()
            .setMaxStreams(4)
            .setAudioAttributes(attributes)
            .build()
        p.setOnLoadCompleteListener { _, _, status -> if (status == 0) loaded++ }
        pool = p
        selectId = load(context, "audio/ui_select.ogg")
        backId = load(context, "audio/ui_back.ogg")
        openId = load(context, "audio/ui_open.ogg")
    }

    private fun load(context: Context, path: String): Int {
        val p = pool ?: return 0
        return try {
            context.assets.openFd(path).use { fd ->
                p.load(fd.fileDescriptor, fd.startOffset, fd.length, 1)
            }
        } catch (t: Throwable) {
            0
        }
    }

    fun select() = play(selectId)
    fun back() = play(backId)
    fun open() = play(openId)

    private fun play(id: Int) {
        if (!enabled || id == 0) return
        try {
            pool?.play(id, volume, volume, 1, 0, 1.0f)
        } catch (t: Throwable) {
            // audio is never allowed to break the game
        }
    }

    fun release() {
        pool?.release()
        pool = null
        loaded = 0
        selectId = 0
        backId = 0
        openId = 0
    }

    fun ready(): Boolean = loaded > 0
}