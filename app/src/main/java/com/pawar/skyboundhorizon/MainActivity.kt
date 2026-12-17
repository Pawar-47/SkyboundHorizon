package com.pawar.skyboundhorizon

import android.app.Activity
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import com.pawar.skyboundhorizon.audio.Sfx
import com.pawar.skyboundhorizon.game.Controls
import com.pawar.skyboundhorizon.game.InputState
import com.pawar.skyboundhorizon.game.Mode
import com.pawar.skyboundhorizon.game.PadInput
import com.pawar.skyboundhorizon.game.SaveData
import com.pawar.skyboundhorizon.game.Snapshot
import com.pawar.skyboundhorizon.game.UiCommand
import com.pawar.skyboundhorizon.ui.HudView
import com.pawar.skyboundhorizon.ui.MenuHost
import com.pawar.skyboundhorizon.ui.Ui
import kotlin.math.abs

class MainActivity : Activity() {

    private lateinit var save: SaveData
    private lateinit var gameView: GameView
    private lateinit var hud: HudView
    private lateinit var menu: MenuHost
    private lateinit var diagView: TextView

    private val uiHandler = Handler(Looper.getMainLooper())
    private var lastMode = -2
    private var subScreen = false

    // Touch, keyboard and gamepad are merged into one flight stick.
    private var touchInput = InputState()
    private val pad = PadInput()
    private var lastHealth = 1f
    private var lastShards = 0
    private var lowHealthSpoken = false
    private var drakeSpoken = false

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

        val root = FrameLayout(this)
        // Transparent: the 3D SurfaceView is the background. An opaque root would hide it on
        // any device that does not punch the surface hole (see GameView's OPAQUE format).
        root.setBackgroundColor(0)

        gameView = GameView(this, save)
        root.addView(gameView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        hud = HudView(this)
        hud.snapshotProvider = { gameView.snapshot() }
        hud.inputListener = { state ->
            touchInput = state
            pushInput()
        }
        hud.pauseListener = {
            Sfx.popupOpen()
            gameView.send(UiCommand.PAUSE)
        }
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

        // The cutout and the system gesture bars are kept clear of the HUD and the menus;
        // the 3D view keeps drawing edge to edge behind them.
        root.setOnApplyWindowInsetsListener { _, insets ->
            applySafeArea(insets)
            insets
        }

        setContentView(root)
        // After setContentView: the window has a decor view only once the content is installed,
        // and window.insetsController throws when the decor view is still null.
        enterImmersive()
    }

    private fun updateDiagnostics() {
        val text = Diag.text()
        if (diagView.text.toString() != text) diagView.text = text
        // The panel is for a build that failed, not part of the game: it only appears when
        // something actually went wrong, so it can never sit on top of the UI.
        diagView.visibility = if (Diag.fatal != null) View.VISIBLE else View.GONE
    }

    private fun wireMenu() {
        menu.onPlay = {
            Sfx.open()
            gameView.send(UiCommand.START_FLIGHT)
        }
        menu.onResume = {
            Sfx.open()
            gameView.send(UiCommand.RESUME)
        }
        menu.onEndFlight = {
            Sfx.popupClose()
            gameView.send(UiCommand.END_FLIGHT)
        }
        menu.onHome = {
            Sfx.back()
            gameView.send(UiCommand.QUIT_TO_TITLE)
        }
        menu.onSettings = {
            Sfx.open()
            subScreen = true
            menu.showSettings()
        }
        menu.onSanctuary = {
            Sfx.open()
            subScreen = true
            menu.showSanctuary()
        }
        menu.onBack = {
            Sfx.back()
            subScreen = false
            if (lastMode == Mode.PAUSED) menu.showPause(gameView.snapshot())
            else menu.showTitle(gameView.snapshot())
        }
        menu.onQualityChanged = { gameView.send(UiCommand.APPLY_QUALITY) }
        menu.onAudioChanged = {
            Sfx.enabled = save.audio
            Sfx.setAmbientOn(save.audio)
        }
        // The Sanctuary hub: the panels play their own open sound as they are tapped.
        menu.onWorkshop = {
            subScreen = true
            menu.showWorkshop()
        }
        menu.onCustomise = {
            subScreen = true
            menu.showCustomise()
        }
        menu.onEncyclopedia = {
            subScreen = true
            menu.showEncyclopedia()
        }
        menu.onMap = {
            subScreen = true
            menu.showMap(gameView.snapshot())
        }
        menu.onLoadoutChanged = { gameView.send(UiCommand.APPLY_LOADOUT) }
    }

    private fun sync(snapshot: Snapshot) {
        // Impact and pickup feedback on the device's own haptics, through the system
        // setting and never outside a flight.
        if (snapshot.mode == Mode.FLYING) {
            val hurt = snapshot.health < lastHealth - 0.02f
            if (hurt) {
                hud.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            }
            if (snapshot.shards > lastShards) {
                hud.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            }
            // The drake telegraph is drawn on the canvas HUD, so a screen reader is told once
            // when a strike becomes incoming, and again on the next drake after a pause.
            val threatened = snapshot.threat >= 0.08f
            if (threatened && !drakeSpoken) {
                drakeSpoken = true
                hud.announceForAccessibility("Storm drake incoming, roll to evade")
            }
            if (!threatened) drakeSpoken = false
            // Screen readers cannot see the canvas HUD, so a drop in health is spoken once.
            if (hurt && snapshot.health < 0.3f && !lowHealthSpoken) {
                lowHealthSpoken = true
                hud.announceForAccessibility("Health low")
            }
        }
        lastHealth = snapshot.health
        lastShards = snapshot.shards

        if (snapshot.mode != lastMode) {
            lastMode = snapshot.mode
            subScreen = false
            if (snapshot.mode != Mode.FLYING) lowHealthSpoken = false
            // A mode change releases every held control: a key held for the pause must not
            // still be steering when the flight resumes.
            pad.clear()
            touchInput = InputState()
            pushInput()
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
                    // the HUD is drawn over the world and takes the flight touches itself
                    hud.bringToFront()
                    menu.hideAll()
                    hud.announceForAccessibility("Flight started")
                }
                Mode.PAUSED -> {
                    hud.visibility = View.VISIBLE
                    menu.showPause(snapshot)
                    menu.announceForAccessibility("Flight paused")
                }
                Mode.RESULTS -> {
                    hud.visibility = View.GONE
                    menu.showResults(snapshot)
                    menu.announceForAccessibility("Flight complete, score ${snapshot.lastRunScore}")
                }
            }
            return
        }
        if (snapshot.mode == Mode.LOADING) {
            menu.showLoading(snapshot.loading)
        }
    }

    private fun pushInput() {
        gameView.setInput(Controls.merge(touchInput, pad.state()))
    }

    /**
     * In flight every touch belongs to the flight controls. The HUD is routed the event first,
     * before the view tree can hand it to anything else, so a view left over the 3D surface (a
     * menu that has not finished clearing, or a press that started on Take flight) can never
     * swallow the stick again, and the bird answers the very first touch.
     */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (gameView.snapshot().mode == Mode.FLYING && hud.handleTouchEvent(event)) return true
        return super.dispatchTouchEvent(event)
    }

    // ---------------------------------------------------------------- safe area

    private fun applySafeArea(insets: WindowInsets) {
        var l = 0
        var t = 0
        var r = 0
        var b = 0
        if (Build.VERSION.SDK_INT >= 28) {
            val cut = insets.displayCutout
            if (cut != null) {
                l = cut.safeInsetLeft
                t = cut.safeInsetTop
                r = cut.safeInsetRight
                b = cut.safeInsetBottom
            }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            val gesture = insets.systemGestureInsets
            l = maxOf(l, gesture.left)
            r = maxOf(r, gesture.right)
            b = maxOf(b, gesture.bottom)
        }
        hud.setSafeArea(l, t, r, b)
        menu.setPadding(l, t, r, b)
    }

    // ------------------------------------------------------- keyboard and gamepad

    private fun keyAction(code: Int): Int = when (code) {
        KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_DPAD_LEFT -> PadInput.LEFT
        KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_DPAD_RIGHT -> PadInput.RIGHT
        KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_DPAD_UP -> PadInput.UP
        KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_DPAD_DOWN -> PadInput.DOWN
        KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT,
        KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_R2 -> PadInput.BOOST
        KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT,
        KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_L2 -> PadInput.DIVE
        KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_BUTTON_A -> PadInput.ROLL
        else -> -1
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val mode = gameView.snapshot().mode
        val action = keyAction(event.keyCode)
        if (action >= 0 && mode == Mode.FLYING) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                pad.set(action, true)
            } else if (event.action == KeyEvent.ACTION_UP) {
                pad.set(action, false)
            }
            pushInput()
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_P -> {
                    if (mode == Mode.FLYING) {
                        gameView.send(UiCommand.PAUSE)
                        return true
                    }
                    if (mode == Mode.PAUSED && !subScreen) {
                        gameView.send(UiCommand.RESUME)
                        return true
                    }
                }
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER -> {
                    if (mode == Mode.TITLE && !subScreen) {
                        Sfx.open()
                        gameView.send(UiCommand.START_FLIGHT)
                        return true
                    }
                    if (mode == Mode.PAUSED && !subScreen) {
                        Sfx.open()
                        gameView.send(UiCommand.RESUME)
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_MOVE &&
            gameView.snapshot().mode == Mode.FLYING && isJoystick(event)
        ) {
            val x = axis(event, MotionEvent.AXIS_X, MotionEvent.AXIS_HAT_X)
            val y = axis(event, MotionEvent.AXIS_Y, MotionEvent.AXIS_HAT_Y)
            pad.axisX = x
            pad.axisY = -y
            pad.triggerBoost = axis(event, MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS)
            pad.triggerDive = axis(event, MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE)
            pushInput()
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    private fun isJoystick(event: MotionEvent): Boolean {
        val source = event.source
        return (source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
    }

    private fun axis(event: MotionEvent, primary: Int, fallback: Int): Float {
        val a = event.getAxisValue(primary)
        val v = if (abs(a) > 0.001f) a else event.getAxisValue(fallback)
        return v.coerceIn(-1f, 1f)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            // A notification shade or a system dialog takes every pointer: never leave a
            // held key or trigger steering in the background.
            pad.clear()
            pushInput()
        }
    }

    // ---------------------------------------------------------------- lifecycle

    override fun onResume() {
        super.onResume()
        Diag.log("activity resumed")
        enterImmersive()
        Sfx.enabled = save.audio
        Sfx.setAmbientOn(save.audio)
        gameView.onHostResume()
        uiHandler.removeCallbacks(poller)
        uiHandler.post(poller)
        if (lastMode == Mode.FLYING) gameView.send(UiCommand.PAUSE)
    }

    override fun onPause() {
        super.onPause()
        Sfx.setAmbientOn(false)
        uiHandler.removeCallbacks(poller)
        if (lastMode == Mode.FLYING) gameView.send(UiCommand.PAUSE)
        pad.clear()
        touchInput = InputState()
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
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.decorView.windowInsetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                )
        }
        window.attributes = window.attributes.also {
            if (Build.VERSION.SDK_INT >= 28) {
                it.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }
}
