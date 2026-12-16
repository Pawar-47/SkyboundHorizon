package com.pawar.skyboundhorizon

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.google.android.filament.Engine
import com.pawar.skyboundhorizon.core.SkyboundRenderer
import com.pawar.skyboundhorizon.game.InputState
import com.pawar.skyboundhorizon.game.SaveData
import com.pawar.skyboundhorizon.game.Snapshot
import android.graphics.PixelFormat

/**
 * Renders Skybound on its own thread. The Engine and every Filament object live on this thread;
 * the UI thread only touches [setInput], [send] and [snapshot].
 */
class GameView(context: Context, private val save: SaveData) : SurfaceView(context), SurfaceHolder.Callback {

    companion object {
        private const val TAG = "Skybound/View"
    }

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var frameCallback: Choreographer.FrameCallback? = null

    @Volatile
    private var renderer: SkyboundRenderer? = null
    private var engine: Engine? = null

    @Volatile
    private var loopEnabled = false
    private var lastFrameNanos = 0L

    init {
        holder.addCallback(this)
        // OPAQUE, not RGBA_8888: a surface with an alpha channel is composited as translucent,
        // so it never punches its hole in the window and the opaque root background covers the
        // whole 3D view. That is a black world with a perfectly healthy renderer behind it.
        holder.setFormat(PixelFormat.OPAQUE)
        isFocusable = true
        keepScreenOn = true
        ensureThread()
    }

    private fun ensureThread() {
        if (thread != null) return
        val t = HandlerThread("skybound-render", android.os.Process.THREAD_PRIORITY_DISPLAY)
        t.start()
        thread = t
        val h = Handler(t.looper)
        handler = h
        frameCallback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) = onFrame(frameTimeNanos)
        }
    }

    private fun startLoop() {
        if (loopEnabled) return
        val h = handler ?: return
        val cb = frameCallback ?: return
        loopEnabled = true
        h.post { Choreographer.getInstance().postFrameCallback(cb) }
    }

    private fun onFrame(frameTimeNanos: Long) {
        val cb = frameCallback
        if (cb != null && loopEnabled) {
            Choreographer.getInstance().postFrameCallback(cb)
        }
        if (!loopEnabled) return
        val r = renderer ?: return
        val dt = if (lastFrameNanos == 0L) 1f / 60f
        else ((frameTimeNanos - lastFrameNanos) / 1_000_000_000.0).toFloat()
        lastFrameNanos = frameTimeNanos
        try {
            r.frame(frameTimeNanos, dt)
            frameFailures = 0
        } catch (t: Throwable) {
            frameFailures++
            Diag.fail("frame #$frameFailures", t)
            Log.e(TAG, "frame failed", t)
            // keep trying - one bad frame must not leave a permanently black surface
            if (frameFailures > 240) loopEnabled = false
        }
    }

    private var frameFailures = 0
    private var nativesLoaded = false

    /**
     * Filament's JNI entry points only exist once its native libraries are loaded. On some
     * devices nothing triggers the static initialiser before Engine.create(), which surfaces as
     * "No implementation found for ...nCreateBuilder". Load them ourselves, and report plainly
     * if a load fails.
     */
    private fun loadNatives(): Boolean {
        if (nativesLoaded) return true
        // Filament.java's static initialiser is the documented entry point: it installs the
        // Android platform and loads filament-jni. Nothing else in our code touches that class,
        // which is why the JNI methods were unregistered on device.
        try {
            com.google.android.filament.Filament.init()
            Diag.log("filament platform ready")
        } catch (t: Throwable) {
            Diag.fail("Filament.init", t)
        }
        var core = false
        for (lib in arrayOf("filament-jni", "filament-utils-jni", "gltfio-jni")) {
            try {
                System.loadLibrary(lib)
                Diag.log("loaded $lib")
                if (lib == "filament-jni") core = true
            } catch (t: Throwable) {
                // Only filament-jni is required. The glTF loader and the Kotlin helpers are
                // optional and simply not shipped, so their absence is not a failure.
                if (lib == "filament-jni") Diag.fail("load $lib", t) else Diag.log("no $lib")
            }
        }
        nativesLoaded = core
        return core
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        ensureThread()
        handler?.post {
            if (!loadNatives()) {
                loopEnabled = false
                return@post
            }
            try {
                var e = engine
                if (e == null) {
                    e = Engine.create()
                    engine = e
                    Diag.log("engine created")
                }
                var r = renderer
                if (r == null) {
                    r = SkyboundRenderer(context, save)
                    r.init(e)
                    renderer = r
                }
                r.resize(width, height)
                r.attachSurface(holder.surface)
                Diag.log("surface attached")
                lastFrameNanos = 0L
                startLoop()
            } catch (t: Throwable) {
                Diag.fail("startup", t)
                Log.e(TAG, "could not start the renderer", t)
            }
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        handler?.post { renderer?.resize(width, height) }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        loopEnabled = false
        handler?.post {
            renderer?.detachSurface()
        }
    }

    // ------------------------------------------------------------------ UI thread API

    fun setInput(state: InputState) {
        renderer?.input = state
    }

    fun send(command: Int) {
        renderer?.command(command)
    }

    fun snapshot(): Snapshot = renderer?.snapshot ?: Snapshot()

    fun onHostResume() {
        if (holder.surface.isValid) startLoop()
    }

    fun onHostPause() {
        loopEnabled = false
    }

    fun shutdown() {
        loopEnabled = false
        val h = handler
        if (h != null) {
            h.post {
                try {
                    renderer?.destroy()
                } catch (t: Throwable) {
                    Log.e(TAG, "renderer destroy failed", t)
                }
                renderer = null
                try {
                    engine?.destroy()
                } catch (t: Throwable) {
                    Log.e(TAG, "engine destroy failed", t)
                }
                engine = null
            }
            h.postDelayed({ thread?.quitSafely() }, 250)
        }
        handler = null
        thread = null
    }
}