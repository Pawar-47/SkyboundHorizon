package com.pawar.skyboundhorizon

import android.os.Build
import java.util.Collections

/**
 * On-device diagnostics.
 *
 * The game is built by CI and installed on a phone, so there is no logcat to read. Everything
 * important (device ABI, engine creation, each renderer init stage, the first frame, and any
 * exception) is recorded here and painted on screen as small monospace text until the renderer
 * has proven itself with a run of healthy frames.
 */
object Diag {

    private val lines = Collections.synchronizedList(ArrayList<String>())
    private val seen = HashSet<String>()
    @Volatile
    private var prefs: android.content.SharedPreferences? = null

    @Volatile
    var fatal: String? = null
        private set

    @Volatile
    var healthy = false

    @Volatile
    var frames = 0

    private val device: String by lazy {
        val abis = Build.SUPPORTED_ABIS?.joinToString(",") ?: "?"
        "${Build.MANUFACTURER} ${Build.MODEL}  api ${Build.VERSION.SDK_INT}  abi $abis"
    }

    fun log(message: String) {
        synchronized(lines) {
            lines.add(message)
            while (lines.size > 18) lines.removeAt(0)
        }
        // mirrored to logcat so the CI emulator run shows the same startup story
        try {
            android.util.Log.println(android.util.Log.INFO, "Skybound", message)
        } catch (t: Throwable) {
        }
        persist()
    }

    fun once(key: String, message: String) {
        synchronized(seen) {
            if (!seen.add(key)) return
        }
        log(message)
    }

    /**
     * Keeps the tail of the log in preferences, so if the renderer dies natively the next launch
     * still shows which step it reached.
     */
    fun attach(context: android.content.Context) {
        if (prefs != null) return
        val p = context.getSharedPreferences("skybound_diag", android.content.Context.MODE_PRIVATE)
        prefs = p
        val previous = p.getString("log", null) ?: return
        synchronized(lines) {
            if (lines.isEmpty()) {
                for (line in previous.lines().filter { it.isNotBlank() }.takeLast(12)) {
                    lines.add("prev| $line")
                }
            }
        }
    }

    private fun persist() {
        val p = prefs ?: return
        val snapshot = synchronized(lines) { lines.joinToString("\n") }
        try {
            p.edit().putString("log", snapshot).apply()
        } catch (t: Throwable) {
            // never let diagnostics break the game
        }
    }

    /**
     * Records which step is running, so a native crash inside it is visible on the next launch
     * and the renderer can start in a reduced mode instead of dying again.
     */
    fun beginStage(name: String) {
        try {
            prefs?.edit()?.putString("stage", name)?.apply()
        } catch (t: Throwable) {
        }
    }

    fun endStage() {
        beginStage("")
    }

    fun previousStage(): String = try {
        prefs?.getString("stage", "") ?: ""
    } catch (t: Throwable) {
        ""
    }

    fun fail(message: String, t: Throwable? = null) {
        fatal = message
        log("FAIL $message")
        if (t != null) {
            val head = t.javaClass.simpleName + ": " + (t.message ?: "")
            once("s$head", "  " + head.take(160))
            var cause = t.cause
            var depth = 0
            while (cause != null && depth < 2) {
                val c = cause.javaClass.simpleName + ": " + (cause.message ?: "")
                once("c$c", "  <- " + c.take(160))
                cause = cause.cause
                depth++
            }
            val frame = t.stackTrace.firstOrNull()
            if (frame != null) once("f$frame", "  @ ${frame.fileName}:${frame.lineNumber}")
        }
    }

    fun text(): String {
        val sb = StringBuilder()
        sb.append(device).append('\n')
        sb.append("frames ").append(frames)
        if (healthy) sb.append("  ok") else sb.append("  waiting")
        sb.append('\n')
        synchronized(lines) {
            for (i in lines.indices.reversed()) {
                sb.append(lines[i]).append('\n')
            }
        }
        return sb.toString().trimEnd()
    }

    fun reset() {
        synchronized(lines) { lines.clear() }
        synchronized(seen) { seen.clear() }
        fatal = null
        healthy = false
        frames = 0
    }
}