package com.pawar.skyboundhorizon.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.Handler
import android.os.Looper

/**
 * Game audio: the JDSherbert UI pack (assets/audio) through a small SoundPool, and one looping
 * forest ambience (assets/ambient/forest.ogg) through a MediaPlayer that ducks under a drake
 * strike. Every sound is optional: a missing file or a failed player is simply silent, and audio
 * is never allowed to break the game.
 */
object Sfx {

    private var pool: SoundPool? = null
    private var appContext: Context? = null
    private var selectId = 0
    private var select2Id = 0
    private var backId = 0
    private var openId = 0
    private var errorId = 0
    private var popupOpenId = 0
    private var popupCloseId = 0
    private var loaded = 0

    private var ambient: MediaPlayer? = null
    private var ambientOn = false
    private val main = Handler(Looper.getMainLooper())
    private val unduck = Runnable {
        try {
            ambient?.setVolume(ambientVolume, ambientVolume)
        } catch (t: Throwable) {
            // ignore: a released player has nothing to restore
        }
    }

    var enabled: Boolean = true
    var volume: Float = 0.55f
    var ambientVolume: Float = 0.28f

    fun init(context: Context) {
        val app = context.applicationContext
        appContext = app
        if (pool != null) return
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val p = SoundPool.Builder()
            .setMaxStreams(6)
            .setAudioAttributes(attributes)
            .build()
        p.setOnLoadCompleteListener { _, _, status -> if (status == 0) loaded++ }
        pool = p
        selectId = load(app, "audio/ui_select.ogg")
        select2Id = load(app, "audio/ui_select2.ogg")
        backId = load(app, "audio/ui_back.ogg")
        openId = load(app, "audio/ui_open.ogg")
        errorId = load(app, "audio/ui_error.ogg")
        popupOpenId = load(app, "audio/ui_popup_open.ogg")
        popupCloseId = load(app, "audio/ui_popup_close.ogg")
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

    fun select() = play(selectId, 1.0f)
    fun back() = play(backId, 1.0f)
    fun open() = play(openId, 1.0f)
    fun popupOpen() = play(popupOpenId, 1.0f)
    fun popupClose() = play(popupCloseId, 1.0f)

    /** Shard pickup: the select chime lifted a few semitones so the streak reads as rising. */
    fun pickup() = play(select2Id, 1.30f)

    /** Drake strike: the error hit, pitched down, and the ambience ducks under it. */
    fun strike() {
        play(errorId, 0.86f)
        duckAmbient()
    }

    private fun play(id: Int, rate: Float) {
        if (!enabled || id == 0) return
        try {
            pool?.play(id, volume, volume, 1, 0, rate)
        } catch (t: Throwable) {
            // audio is never allowed to break the game
        }
    }

    private fun duckAmbient() {
        val mp = ambient ?: return
        try {
            mp.setVolume(ambientVolume * 0.35f, ambientVolume * 0.35f)
            main.removeCallbacks(unduck)
            main.postDelayed(unduck, 650L)
        } catch (t: Throwable) {
            // ignore: audio must never crash a frame
        }
    }

    /** Starts or stops the looping forest ambience. The file is optional. */
    fun setAmbientOn(on: Boolean) {
        ambientOn = on && enabled
        val mp = ambient
        if (!ambientOn) {
            try {
                if (mp != null && mp.isPlaying) mp.pause()
            } catch (t: Throwable) {
                // ignore
            }
            return
        }
        if (mp != null) {
            try {
                if (!mp.isPlaying) mp.start()
            } catch (t: Throwable) {
                // ignore
            }
            return
        }
        val context = appContext ?: return
        try {
            val player = MediaPlayer()
            context.assets.openFd("ambient/forest.ogg").use { fd ->
                player.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
            }
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            player.isLooping = true
            player.setVolume(ambientVolume, ambientVolume)
            player.prepare()
            player.start()
            ambient = player
        } catch (t: Throwable) {
            ambient = null
        }
    }

    fun release() {
        main.removeCallbacks(unduck)
        try {
            ambient?.release()
        } catch (t: Throwable) {
            // ignore
        }
        ambient = null
        ambientOn = false
        pool?.release()
        pool = null
        loaded = 0
        selectId = 0
        select2Id = 0
        backId = 0
        openId = 0
        errorId = 0
        popupOpenId = 0
        popupCloseId = 0
    }

    fun ready(): Boolean = loaded > 0
}
