package com.pawar.skyboundhorizon

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import com.pawar.skyboundhorizon.audio.Sfx
import com.pawar.skyboundhorizon.game.Mode
import com.pawar.skyboundhorizon.game.SaveData
import com.pawar.skyboundhorizon.game.Snapshot
import com.pawar.skyboundhorizon.game.UiCommand
import com.pawar.skyboundhorizon.ui.HudView
import com.pawar.skyboundhorizon.ui.MenuHost
import com.pawar.skyboundhorizon.ui.Ui

class MainActivity : Activity() {

    private lateinit var save: SaveData
    private lateinit var gameView: GameView
    private lateinit var hud: HudView
    private lateinit var menu: MenuHost
    private lateinit var diagView: TextView

    private val uiHandler = Handler(Looper.getMainLooper())
    private var lastMode = -2
    private var subScreen = false

    private val poller = object : Runnable {
        override fun run() {
            sync(gameView.snapshot())
            updateDiagnostics()
            uiHandler.postDelayed(this, 90)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Diag.attach(this)
        Diag.log("activity created")
        save = SaveData(this)
        Sfx.init(this)
        Sfx.enabled = save.audio
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enterImmersive()

        val root = FrameLayout(this)
        root.setBackgroundColor(0xFF05070E.toInt())

        gameView = GameView(this, save)
        root.addView(gameView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        hud = HudView(this)
        hud.snapshotProvider = { gameView.snapshot() }
        hud.inputListener = { state -> gameView.setInput(state) }
        hud.pauseListener = { gameView.send(UiCommand.PAUSE) }
        hud.visibility = View.GONE
        root.addView(hud, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        menu = MenuHost(this, save)
        wireMenu()
        root.addView(menu, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        diagView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 7.5f)
            setTextColor(0xFF8FE8FF.toInt())
            setBackgroundColor(0xD905070E.toInt())
            setPadding(Ui.dpI(this@MainActivity, 8f), Ui.dpI(this@MainActivity, 6f), Ui.dpI(this@MainActivity, 8f), Ui.dpI(this@MainActivity, 6f))
            visibility = View.GONE
        }
        root.addView(
            diagView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            )
        )

        setContentView(root)
    }

    private fun updateDiagnostics() {
        val text = Diag.text()
        if (diagView.text.toString() != text) diagView.text = text
        // The panel is for a build that failed, not part of the game: it only appears when
        // something actually went wrong, so it can never sit on top of the UI.
        diagView.visibility = if (Diag.fatal != null) View.VISIBLE else View.GONE
    }

    private fun wireMenu() {
        menu.onPlay = { gameView.send(UiCommand.START_FLIGHT) }
        menu.onResume = { gameView.send(UiCommand.RESUME) }
        menu.onEndFlight = { gameView.send(UiCommand.END_FLIGHT) }
        menu.onHome = { gameView.send(UiCommand.QUIT_TO_TITLE) }
        menu.onSettings = {
            subScreen = true
            menu.showSettings()
        }
        menu.onSanctuary = {
            subScreen = true
            menu.showSanctuary()
        }
        menu.onBack = {
            subScreen = false
            if (lastMode == Mode.PAUSED) menu.showPause(gameView.snapshot())
            else menu.showTitle(gameView.snapshot())
        }
        menu.onQualityChanged = { gameView.send(UiCommand.APPLY_QUALITY) }
    }

    private fun sync(snapshot: Snapshot) {
        if (snapshot.mode != lastMode) {
            lastMode = snapshot.mode
            subScreen = false
            when (snapshot.mode) {
                Mode.LOADING -> {
                    hud.visibility = View.GONE
                    menu.showLoading(snapshot.loading)
                }
                Mode.TITLE -> {
                    hud.visibility = View.GONE
                    menu.showTitle(snapshot)
                }
                Mode.FLYING -> {
                    hud.visibility = View.VISIBLE
                    menu.hideAll()
                }
                Mode.PAUSED -> {
                    hud.visibility = View.VISIBLE
                    menu.showPause(snapshot)
                }
                Mode.RESULTS -> {
                    hud.visibility = View.GONE
                    menu.showResults(snapshot)
                }
            }
            return
        }
        if (snapshot.mode == Mode.LOADING) {
            menu.showLoading(snapshot.loading)
        }
    }

    override fun onResume() {
        super.onResume()
        Diag.log("activity resumed")
        enterImmersive()
        gameView.onHostResume()
        uiHandler.removeCallbacks(poller)
        uiHandler.post(poller)
        if (lastMode == Mode.FLYING) gameView.send(UiCommand.PAUSE)
    }

    override fun onPause() {
        super.onPause()
        uiHandler.removeCallbacks(poller)
        if (lastMode == Mode.FLYING) gameView.send(UiCommand.PAUSE)
        gameView.onHostPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        uiHandler.removeCallbacks(poller)
        gameView.shutdown()
        Sfx.release()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        when (lastMode) {
            Mode.FLYING -> gameView.send(UiCommand.PAUSE)
            Mode.PAUSED -> gameView.send(UiCommand.RESUME)
            Mode.RESULTS -> gameView.send(UiCommand.QUIT_TO_TITLE)
            else -> super.onBackPressed()
        }
    }

    @Suppress("DEPRECATION")
    private fun enterImmersive() {
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            )
        window.attributes = window.attributes.also {
            if (android.os.Build.VERSION.SDK_INT >= 27) {
                it.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }
}