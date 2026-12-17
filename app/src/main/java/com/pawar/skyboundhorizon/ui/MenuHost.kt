package com.pawar.skyboundhorizon.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.pawar.skyboundhorizon.audio.Sfx
import com.pawar.skyboundhorizon.game.Mode
import com.pawar.skyboundhorizon.game.Plumage
import com.pawar.skyboundhorizon.game.Route
import com.pawar.skyboundhorizon.game.SaveData
import com.pawar.skyboundhorizon.game.Snapshot
import com.pawar.skyboundhorizon.game.Upgrades
import com.pawar.skyboundhorizon.world.Biome
import com.pawar.skyboundhorizon.world.BiomeField
import com.pawar.skyboundhorizon.world.BiomeLore

/**
 * All non-flight screens: title (over the live 3D world), pause, results, settings and the
 * sanctuary. Built programmatically so there are no hidden layouts and no invisible text.
 */
class MenuHost(context: Context, private val save: SaveData) : FrameLayout(context) {

    var onPlay: () -> Unit = {}
    var onResume: () -> Unit = {}
    var onEndFlight: () -> Unit = {}
    var onHome: () -> Unit = {}
    var onSettings: () -> Unit = {}
    var onSanctuary: () -> Unit = {}
    var onBack: () -> Unit = {}
    var onQualityChanged: () -> Unit = {}
    var onAudioChanged: () -> Unit = {}
    var onWorkshop: () -> Unit = {}
    var onCustomise: () -> Unit = {}
    var onEncyclopedia: () -> Unit = {}
    var onMap: () -> Unit = {}
    var onLoadoutChanged: () -> Unit = {}

    private var screen = SCREEN_NONE
    private var progressView: TextView? = null
    private var progressBar: ProgressBar? = null

    /**
     * The same route the renderer flies. [Route] builds deterministically from the world field,
     * so this copy places every gate exactly where the world's rings are.
     */
    private val route = Route(BiomeField())

    companion object {
        const val SCREEN_NONE = -1
        const val SCREEN_LOADING = 0
        const val SCREEN_TITLE = 1
        const val SCREEN_PAUSE = 2
        const val SCREEN_RESULTS = 3
        const val SCREEN_SETTINGS = 4
        const val SCREEN_SANCTUARY = 5
        const val SCREEN_WORKSHOP = 6
        const val SCREEN_CUSTOMISE = 7
        const val SCREEN_ENCYCLOPEDIA = 8
        const val SCREEN_MAP = 9
        private const val DEEP = 0xFF05070E.toInt()
    }

    private fun clear() {
        removeAllViews()
        progressView = null
        progressBar = null
        screen = SCREEN_NONE
        // every screen but the loading one sits over the live 3D world
        setBackgroundColor(0)
    }

    fun hideAll() {
        if (screen == SCREEN_NONE) return
        clear()
    }

    // ------------------------------------------------------------------ loading

    fun showLoading(progress: Float, message: String = "SHAPING THE HORIZON") {
        val pct = (progress * 100f).toInt().coerceIn(0, 100)
        if (screen == SCREEN_LOADING) {
            progressView?.text = "$pct%   $message"
            progressBar?.progress = pct * 10
            return
        }
        clear()
        screen = SCREEN_LOADING
        setBackgroundColor(DEEP)

        val col = LinearLayout(context)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.addView(Ui.heading(context, "SKYBOUND", 40f).apply {
            setTextColor(Ui.TEXT)
            letterSpacing = 0.16f
        })
        col.addView(Ui.label(context, "H O R I Z O N", 15f, Ui.ACCENT, true, 0.42f))
        col.addView(Ui.spacer(context, 30f))

        val bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)
        bar.max = 1000
        bar.progress = pct * 10
        bar.progressTintList = ColorStateList.valueOf(Ui.ACCENT)
        bar.progressBackgroundTintList = ColorStateList.valueOf(0x33FFFFFF)
        progressBar = bar
        col.addView(bar, LinearLayout.LayoutParams(Ui.dpI(context, 260f), Ui.dpI(context, 4f)))

        col.addView(Ui.spacer(context, 14f))
        val p = Ui.label(context, "$pct%   $message", 11f, Ui.TEXT_DIM, false, 0.16f)
        progressView = p
        col.addView(p)

        addView(col, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    // ------------------------------------------------------------------ title

    fun showTitle(snap: Snapshot) {
        if (screen == SCREEN_TITLE) return
        clear()
        screen = SCREEN_TITLE

        // Everything scales with the screen: the title block, the three buttons and the stats
        // footer have to fit together on a short landscape phone, so the type follows the
        // smaller of the two screen dimensions and the leftover height goes to spacers.
        val w = resources.configuration.screenWidthDp
        val h = resources.configuration.screenHeightDp
        val titleSize = minOf(w * 0.085f, h * 0.100f).coerceIn(16f, 36f)
        val buttonWidth = (w * 0.50f).coerceIn(150f, 230f)
        val gap = if (h < 380) 6f else 12f

        val shade = View(context)
        shade.background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(0xF2050A14.toInt(), 0xB2050A14.toInt(), 0x00000000)
        )
        addView(shade, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val left = LinearLayout(context)
        left.orientation = LinearLayout.VERTICAL
        left.gravity = Gravity.CENTER_VERTICAL
        // the bottom inset keeps the last button clear of the stats footer
        left.setPadding(Ui.dpI(context, 26f), Ui.dpI(context, 8f), Ui.dpI(context, 14f), Ui.dpI(context, 34f))

        val kicker = Ui.label(context, "A   B I R D   F L I G H T   O D Y S S E Y", 9f, Ui.ACCENT, true, 0.30f)
        left.addView(kicker)
        left.addView(flex(0.5f))

        val title = Ui.heading(context, "SKYBOUND", titleSize)
        title.letterSpacing = 0.06f
        left.addView(title)
        val title2 = Ui.heading(context, "HORIZON", titleSize)
        title2.setTextColor(Ui.ACCENT)
        title2.letterSpacing = 0.06f
        left.addView(title2)

        left.addView(Ui.spacer(context, 8f))
        left.addView(Ui.label(context, "Skim the meadow. Thread the wood. Ride the range.", 12f, Ui.TEXT_DIM, false, 0.06f))
        left.addView(flex(0.5f))

        val fly = Ui.button(context, "Take flight", primary = true)
        fly.setOnClickListener { onPlay() }
        left.addView(fly, LinearLayout.LayoutParams(Ui.dpI(context, buttonWidth), LinearLayout.LayoutParams.WRAP_CONTENT))

        left.addView(Ui.spacer(context, gap))
        val sanctuary = Ui.button(context, "Sanctuary")
        sanctuary.setOnClickListener { onSanctuary() }
        left.addView(sanctuary, LinearLayout.LayoutParams(Ui.dpI(context, buttonWidth), LinearLayout.LayoutParams.WRAP_CONTENT))

        left.addView(Ui.spacer(context, gap))
        val settings = Ui.button(context, "Settings")
        settings.setOnClickListener { onSettings() }
        left.addView(settings, LinearLayout.LayoutParams(Ui.dpI(context, buttonWidth), LinearLayout.LayoutParams.WRAP_CONTENT))

        addView(left, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT, Gravity.START))

        // stats footer
        val footer = LinearLayout(context)
        footer.orientation = LinearLayout.HORIZONTAL
        footer.gravity = Gravity.CENTER_VERTICAL
        footer.setBackgroundColor(0xA6050A14.toInt())
        footer.setPadding(Ui.dpI(context, 26f), Ui.dpI(context, 10f), Ui.dpI(context, 26f), Ui.dpI(context, 10f))
        footer.addView(Ui.label(context, "LEVEL ${save.level}", 11f, Ui.TEXT, true, 0.14f))
        footer.addView(Ui.spacer(context, 0f))
        footer.addView(gap())
        footer.addView(Ui.label(context, "BEST ${Ui.comma(save.bestScore)}", 11f, Ui.GOLD, true, 0.14f))
        footer.addView(gap())
        footer.addView(Ui.label(context, "SHARDS ${Ui.comma(save.totalShards)}", 11f, Ui.ACCENT, true, 0.14f))
        footer.addView(gap())
        footer.addView(Ui.label(context, "XP ${save.xpIntoLevel}/${SaveData.XP_PER_LEVEL}", 11f, Ui.TEXT_DIM, false, 0.12f))
        val stamp = buildStamp()
        if (stamp.isNotEmpty()) {
            footer.addView(gap())
            footer.addView(Ui.label(context, stamp, 10f, Ui.TEXT_DIM, false, 0.08f))
        }
        val lp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        addView(footer, lp)
    }

    /**
     * The build the phone is running: the workflow stamps every APK with its run number and
     * commit, so a report about a screen can name the exact build it was seen in instead of
     * leaving which one was installed to be guessed.
     */
    @Suppress("DEPRECATION")
    private fun buildStamp(): String = try {
        val name = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        if (name.isNullOrEmpty()) "" else "v$name"
    } catch (t: Throwable) {
        ""
    }

    private fun gap(): View {
        val v = View(context)
        v.layoutParams = LinearLayout.LayoutParams(Ui.dpI(context, 22f), 1)
        return v
    }

    /**
     * Adds a centred panel that can never be taller or wider than the screen: the content
     * scrolls inside it instead of running off a short landscape display.
     */
    private fun addBoundedPanel(content: View, preferredWidthDp: Float) {
        val w = resources.configuration.screenWidthDp
        val h = resources.configuration.screenHeightDp
        val width = minOf(Ui.dpI(context, preferredWidthDp), Ui.dpI(context, (w - 24).toFloat()).coerceAtLeast(160))
        val maxHeight = Ui.dpI(context, (h - 16).toFloat()).coerceAtLeast(120)
        val scroll = ScrollView(context)
        scroll.isFillViewport = false
        scroll.addView(content)
        addView(scroll, LayoutParams(width, maxHeight, Gravity.CENTER))
    }

    /**
     * A spacer that takes a share of the height the fixed content leaves over, so a short
     * screen squeezes the air between the blocks instead of clipping the last button.
     */
    private fun flex(weight: Float): View {
        val v = View(context)
        val lp = LinearLayout.LayoutParams(1, 0)
        lp.weight = weight
        v.layoutParams = lp
        return v
    }

    // ------------------------------------------------------------------ pause

    fun showPause(snap: Snapshot) {
        if (screen == SCREEN_PAUSE) return
        clear()
        screen = SCREEN_PAUSE
        addView(Ui.scrim(context, 0xB3000000.toInt()), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val col = LinearLayout(context)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.setPadding(Ui.dpI(context, 30f), Ui.dpI(context, 26f), Ui.dpI(context, 30f), Ui.dpI(context, 22f))
        col.background = Ui.panelDrawable(context, 22f)

        col.addView(Ui.label(context, "FLIGHT PAUSED", 10f, Ui.ACCENT, true, 0.28f))
        col.addView(Ui.spacer(context, 6f))
        col.addView(Ui.heading(context, "${Ui.comma(snap.score)}", 34f))
        col.addView(Ui.label(context, "CURRENT SCORE", 9f, Ui.TEXT_DIM, false, 0.18f))
        col.addView(Ui.spacer(context, 16f))
        col.addView(Ui.statsRow(context, "Shards", "${snap.shards}", Ui.GOLD))
        col.addView(Ui.statsRow(context, "Biome", snap.biome, Ui.TEXT))
        col.addView(Ui.statsRow(context, "Distance", String.format("%.2f km", snap.distance / 1000f)))
        col.addView(Ui.spacer(context, 18f))
        val resume = Ui.button(context, "Resume flight", primary = true)
        resume.setOnClickListener { onResume() }
        col.addView(resume, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        col.addView(Ui.spacer(context, 10f))
        val settings = Ui.button(context, "Settings")
        settings.setOnClickListener { onSettings() }
        col.addView(settings, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        col.addView(Ui.spacer(context, 10f))
        val end = Ui.button(context, "End flight")
        end.setOnClickListener { onEndFlight() }
        col.addView(end, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        col.addView(Ui.spacer(context, 6f))
        val home = Ui.button(context, "Return to title")
        home.setOnClickListener { onHome() }
        col.addView(home, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val params = LayoutParams(Ui.dpI(context, 300f), LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        addBoundedPanel(col, 300f)
    }

    // ------------------------------------------------------------------ results

    // ------------------------------------------------------------------ results

    fun showResults(snap: Snapshot) {
        if (screen == SCREEN_RESULTS) return
        clear()
        screen = SCREEN_RESULTS
        addView(Ui.scrim(context, 0xB8000000.toInt()), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val col = LinearLayout(context)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.setPadding(Ui.dpI(context, 32f), Ui.dpI(context, 24f), Ui.dpI(context, 32f), Ui.dpI(context, 22f))
        col.background = Ui.panelDrawable(context, 22f)

        if (snap.newBest) {
            col.addView(Ui.label(context, "★  NEW PERSONAL BEST  ★", 10f, Ui.GOLD, true, 0.24f))
            col.addView(Ui.spacer(context, 8f))
        } else {
            col.addView(Ui.label(context, "FLIGHT COMPLETE", 10f, Ui.ACCENT, true, 0.26f))
            col.addView(Ui.spacer(context, 8f))
        }
        col.addView(Ui.heading(context, Ui.comma(snap.lastRunScore), 40f))
        col.addView(Ui.label(context, "SCORE", 9f, Ui.TEXT_DIM, false, 0.20f))
        col.addView(Ui.spacer(context, 16f))
        col.addView(Ui.statsRow(context, "Shards collected", "${snap.lastRunShards}", Ui.GOLD))
        col.addView(Ui.statsRow(context, "Gates cleared", "${snap.gatesCleared} of ${snap.gateTotal}", Ui.ACCENT))
        col.addView(Ui.statsRow(context, "Distance", String.format("%.2f km", snap.distance / 1000f)))
        col.addView(Ui.statsRow(context, "Air time", Ui.time(snap.elapsed)))
        col.addView(Ui.statsRow(context, "Experience", "+${snap.lastRunScore / 6} XP", Ui.ACCENT))
        col.addView(Ui.statsRow(context, "Best score", Ui.comma(save.bestScore), Ui.GOLD))
        col.addView(Ui.statsRow(context, "Best gates", Ui.comma(save.bestGates), Ui.ACCENT))
        col.addView(Ui.spacer(context, 18f))

        val again = Ui.button(context, "Fly again", primary = true)
        again.setOnClickListener { onPlay() }
        col.addView(again, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        col.addView(Ui.spacer(context, 10f))
        val home = Ui.button(context, "Title screen")
        home.setOnClickListener { onHome() }
        col.addView(home, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        addBoundedPanel(col, 330f)
    }

    // ------------------------------------------------------------------ settings

    fun showSettings() {
        clear()
        screen = SCREEN_SETTINGS
        addView(Ui.scrim(context, 0xC0000000.toInt()), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val col = LinearLayout(context)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(Ui.dpI(context, 26f), Ui.dpI(context, 20f), Ui.dpI(context, 26f), Ui.dpI(context, 18f))
        col.background = Ui.panelDrawable(context, 20f)

        col.addView(Ui.label(context, "SETTINGS", 11f, Ui.ACCENT, true, 0.28f))
        col.addView(Ui.spacer(context, 12f))
        col.addView(Ui.label(context, "RENDER QUALITY", 10.5f, Ui.TEXT_DIM, false, 0.18f))
        col.addView(Ui.spacer(context, 8f))

        val qualityRow = LinearLayout(context)
        qualityRow.orientation = LinearLayout.HORIZONTAL
        val names = arrayOf("PERFORMANCE", "BALANCED", "CINEMATIC")
        val chips = ArrayList<TextView>()
        for (i in names.indices) {
            val chip = Ui.button(context, names[i], primary = save.quality == i)
            chip.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 10.5f)
            chip.setPadding(0, Ui.dpI(context, 13f), 0, Ui.dpI(context, 13f))
            chip.setOnClickListener {
                save.quality = i
                Sfx.select()
                for (j in chips.indices) styleChip(chips[j], j == i)
                onQualityChanged()
            }
            chips.add(chip)
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            lp.rightMargin = Ui.dpI(context, 6f)
            qualityRow.addView(chip, lp)
        }
        col.addView(qualityRow)
        col.addView(Ui.spacer(context, 14f))

        col.addView(Ui.label(context, "PITCH CONTROL", 10.5f, Ui.TEXT_DIM, false, 0.18f))
        col.addView(Ui.spacer(context, 8f))
        val invert = Ui.button(context, if (save.invertPitch) "Inverted (flight stick)" else "Standard (pull up)")
        invert.setOnClickListener {
            save.invertPitch = !save.invertPitch
            Sfx.select()
            invert.text = if (save.invertPitch) "INVERTED (FLIGHT STICK)" else "STANDARD (PULL UP)"
        }
        col.addView(invert, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        col.addView(Ui.spacer(context, 14f))

        col.addView(Ui.label(context, "AUDIO", 10.5f, Ui.TEXT_DIM, false, 0.18f))
        col.addView(Ui.spacer(context, 8f))
        val sound = Ui.button(context, if (save.audio) "Sound on" else "Sound off")
        sound.setOnClickListener {
            save.audio = !save.audio
            Sfx.select()
            sound.text = if (save.audio) "SOUND ON" else "SOUND OFF"
            onAudioChanged()
        }
        col.addView(sound, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        col.addView(Ui.spacer(context, 14f))

        col.addView(Ui.label(context, "MOTION", 10.5f, Ui.TEXT_DIM, false, 0.18f))
        col.addView(Ui.spacer(context, 8f))
        val shakeBtn = Ui.button(context, if (save.shake) "Camera shake on" else "Camera shake off")
        shakeBtn.setOnClickListener {
            save.shake = !save.shake
            Sfx.select()
            shakeBtn.text = if (save.shake) "CAMERA SHAKE ON" else "CAMERA SHAKE OFF"
        }
        col.addView(shakeBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        col.addView(Ui.spacer(context, 14f))

        col.addView(Ui.label(context, "STICK SENSITIVITY", 10.5f, Ui.TEXT_DIM, false, 0.18f))
        col.addView(Ui.spacer(context, 8f))
        val sensitivityRow = LinearLayout(context)
        sensitivityRow.orientation = LinearLayout.HORIZONTAL
        val values = floatArrayOf(0.7f, 1.0f, 1.3f, 1.6f)
        val sensChips = ArrayList<TextView>()
        for (v in values) {
            val chip = Ui.button(context, String.format("%.1fx", v), primary = kotlin.math.abs(save.sensitivity - v) < 0.01f)
            chip.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 10.5f)
            chip.setPadding(0, Ui.dpI(context, 13f), 0, Ui.dpI(context, 13f))
            chip.setOnClickListener {
                save.sensitivity = v
                Sfx.select()
                for (j in sensChips.indices) styleChip(sensChips[j], kotlin.math.abs(values[j] - v) < 0.01f)
            }
            sensChips.add(chip)
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            lp.rightMargin = Ui.dpI(context, 6f)
            sensitivityRow.addView(chip, lp)
        }
        col.addView(sensitivityRow)
        col.addView(Ui.spacer(context, 18f))

        val back = Ui.button(context, "Back", primary = true)
        back.setOnClickListener { onBack() }
        col.addView(back, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        addBoundedPanel(col, 400f)
    }

    private fun styleChip(chip: TextView, active: Boolean) {
        val bg = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            if (active) intArrayOf(Ui.ACCENT, Ui.ACCENT_DEEP) else intArrayOf(0x33FFFFFF, 0x14FFFFFF)
        )
        bg.cornerRadius = Ui.dp(context, 12f)
        if (!active) bg.setStroke(Ui.dpI(context, 1f), 0x40FFFFFF)
        chip.background = bg
        chip.setTextColor(if (active) 0xFF04121F.toInt() else Ui.TEXT)
    }

    // -------------------------------------------------------- panel helpers

    private fun panelColumn(title: String): LinearLayout {
        val col = LinearLayout(context)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(Ui.dpI(context, 26f), Ui.dpI(context, 20f), Ui.dpI(context, 26f), Ui.dpI(context, 18f))
        col.background = Ui.panelDrawable(context, 20f)
        col.addView(Ui.label(context, title, 11f, Ui.ACCENT, true, 0.28f))
        col.addView(Ui.spacer(context, 12f))
        return col
    }

    private fun navButton(col: LinearLayout, title: String, detail: String, click: () -> Unit) {
        val b = Ui.button(context, title)
        // the panel it opens plays the swipe when it takes the screen over
        b.setOnClickListener { click() }
        col.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        col.addView(Ui.label(context, detail, 10f, Ui.TEXT_DIM, false, 0.04f))
    }

    private fun addBack(col: LinearLayout, show: () -> Unit) {
        val back = Ui.button(context, "Back", primary = true)
        back.setOnClickListener {
            Sfx.back()
            show()
        }
        col.addView(back, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    private fun levelPips(level: Int, color: Int): LinearLayout {
        val row = LinearLayout(context)
        row.orientation = LinearLayout.HORIZONTAL
        for (i in 0 until Upgrades.MAX_LEVEL) {
            val pip = View(context)
            val bg = GradientDrawable()
            bg.shape = GradientDrawable.RECTANGLE
            bg.cornerRadius = Ui.dp(context, 3f)
            bg.setColor(if (i < level) color else 0x33FFFFFF)
            pip.background = bg
            val lp = LinearLayout.LayoutParams(0, Ui.dpI(context, 6f), 1f)
            lp.rightMargin = Ui.dpI(context, 4f)
            row.addView(pip, lp)
        }
        return row
    }

    // ------------------------------------------------------------------ sanctuary

    /** The Sanctuary is the hub of the out-of-flight game: the Workshop, Customise and the codex. */
    fun showSanctuary() {
        clear()
        screen = SCREEN_SANCTUARY
        addView(Ui.scrim(context, 0xC0000000.toInt()), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val col = panelColumn("SANCTUARY")
        col.addView(Ui.heading(context, "Aerie, level ${save.level}", 26f))
        col.addView(Ui.label(context, "Wings that have flown the meadow, the wood and the range.", 11f, Ui.TEXT_DIM, false, 0.04f))
        col.addView(Ui.spacer(context, 14f))
        col.addView(Ui.statsRow(context, "Shards to spend", Ui.comma(save.wallet), Ui.GOLD))
        col.addView(Ui.statsRow(context, "Best gates in a flight", Ui.comma(save.bestGates), Ui.ACCENT))
        col.addView(Ui.statsRow(context, "Experience", "${save.xpIntoLevel} / ${SaveData.XP_PER_LEVEL}", Ui.ACCENT))
        col.addView(Ui.statsRow(context, "Total shards", Ui.comma(save.totalShards), Ui.GOLD))
        col.addView(Ui.statsRow(context, "Flights flown", Ui.comma(save.flights)))
        col.addView(Ui.statsRow(context, "Distance", String.format("%.1f km", save.distanceTotal / 1000f)))
        col.addView(Ui.statsRow(context, "Best score", Ui.comma(save.bestScore), Ui.GOLD))
        col.addView(Ui.spacer(context, 14f))
        navButton(col, "Workshop", "Spend shards on the wing, tail and eye.", onWorkshop)
        col.addView(Ui.spacer(context, 8f))
        navButton(col, "Customise", "Choose the plumage you fly in.", onCustomise)
        col.addView(Ui.spacer(context, 8f))
        navButton(col, "Field guide", "The meadow, the wood and the range.", onEncyclopedia)
        col.addView(Ui.spacer(context, 8f))
        navButton(col, "The loop", "The fourteen gates and what each one asks.", onMap)
        col.addView(Ui.spacer(context, 16f))
        addBack(col) { onBack() }

        addBoundedPanel(col, 400f)
    }

    // ------------------------------------------------------------------ workshop

    fun showWorkshop(announce: Boolean = true) {
        clear()
        if (announce) Sfx.swipe()
        screen = SCREEN_WORKSHOP
        addView(Ui.scrim(context, 0xC0000000.toInt()), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val col = panelColumn("WORKSHOP")
        col.addView(Ui.statsRow(context, "Shards to spend", Ui.comma(save.wallet), Ui.GOLD))
        col.addView(Ui.spacer(context, 10f))

        for (id in 0 until Upgrades.COUNT) {
            val level = save.upgrade(id)
            val maxed = level >= Upgrades.MAX_LEVEL
            val cost = Upgrades.cost(id, level)
            val affordable = !maxed && save.wallet >= cost

            col.addView(
                Ui.label(
                    context,
                    Upgrades.name(id).uppercase() + "  ·  LV $level/${Upgrades.MAX_LEVEL}",
                    11.5f, Ui.TEXT, true, 0.16f
                )
            )
            col.addView(Ui.label(context, Upgrades.description(id), 10f, Ui.TEXT_DIM, false, 0.03f))
            col.addView(Ui.spacer(context, 6f))
            col.addView(
                levelPips(level, Ui.GOLD),
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            )
            col.addView(Ui.spacer(context, 8f))

            val buy = Ui.button(
                context,
                if (maxed) "Fully upgraded" else "Upgrade  ·  ${Ui.comma(cost)} shards",
                primary = affordable
            )
            if (!affordable && !maxed) buy.setTextColor(Ui.TEXT_DIM)
            buy.setOnClickListener {
                if (maxed) return@setOnClickListener
                if (save.spend(cost)) {
                    save.setUpgrade(id, level + 1)
                    Sfx.select()
                    onLoadoutChanged()
                    showWorkshop(announce = false)
                } else {
                    Sfx.cancel()
                }
            }
            col.addView(buy, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            col.addView(Ui.spacer(context, 14f))
        }

        addBack(col) { showSanctuary() }
        addBoundedPanel(col, 400f)
    }

    // ------------------------------------------------------------------ customise

    fun showCustomise(announce: Boolean = true) {
        clear()
        if (announce) Sfx.swipe()
        screen = SCREEN_CUSTOMISE
        addView(Ui.scrim(context, 0xC0000000.toInt()), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val col = panelColumn("CUSTOMISE")
        val unlocked = Plumage.unlockedFor(save.level)
        col.addView(
            Ui.label(
                context,
                "A new plumage every second level ($unlocked of ${Plumage.COUNT} unlocked).",
                10f, Ui.TEXT_DIM, false, 0.04f
            )
        )
        col.addView(Ui.spacer(context, 10f))

        for (i in 0 until Plumage.COUNT) {
            val v = Plumage.of(i)
            val open = Plumage.unlocked(i, save.level)
            val active = save.plumage == i

            val row = LinearLayout(context)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(0, Ui.dpI(context, 6f), 0, Ui.dpI(context, 6f))

            val swatch = View(context)
            val bg = GradientDrawable()
            bg.cornerRadius = Ui.dp(context, 9f)
            bg.setColor(if (open) v.accent else 0xFF2A3342.toInt())
            bg.setStroke(Ui.dpI(context, 1f), 0x55FFFFFF)
            swatch.background = bg
            row.addView(swatch, LinearLayout.LayoutParams(Ui.dpI(context, 28f), Ui.dpI(context, 28f)))

            val texts = LinearLayout(context)
            texts.orientation = LinearLayout.VERTICAL
            texts.setPadding(Ui.dpI(context, 12f), 0, 0, 0)
            texts.addView(Ui.label(context, v.name.uppercase(), 12f, if (open) Ui.TEXT else Ui.TEXT_DIM, true, 0.14f))
            texts.addView(
                Ui.label(
                    context,
                    if (open) v.motto else "Unlocks at level ${Plumage.unlockLevel(i)}",
                    10f, Ui.TEXT_DIM, false, 0.03f
                )
            )
            row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            val pick = Ui.button(context, if (active) "Worn" else if (open) "Wear" else "Locked", primary = active)
            pick.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 10.5f)
            pick.setPadding(Ui.dpI(context, 14f), 0, Ui.dpI(context, 14f), 0)
            pick.minimumWidth = Ui.dpI(context, 92f)
            pick.setOnClickListener {
                if (!open) {
                    Sfx.cancel()
                } else if (save.plumage != i) {
                    save.plumage = i
                    Sfx.select()
                    onLoadoutChanged()
                    showCustomise(announce = false)
                }
            }
            row.addView(pick, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dpI(context, 48f)))
            col.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }

        col.addView(Ui.spacer(context, 14f))
        addBack(col) { showSanctuary() }
        addBoundedPanel(col, 420f)
    }

    // ------------------------------------------------------------- encyclopedia

    fun showEncyclopedia() {
        clear()
        Sfx.swipe()
        screen = SCREEN_ENCYCLOPEDIA
        addView(Ui.scrim(context, 0xC0000000.toInt()), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val col = panelColumn("FIELD GUIDE")
        col.addView(Ui.label(context, "The three places one valley is made of, and what each asks of a wing.", 10f, Ui.TEXT_DIM, false, 0.04f))
        col.addView(Ui.spacer(context, 10f))

        for (biome in Biome.all) {
            val row = LinearLayout(context)
            row.orientation = LinearLayout.HORIZONTAL
            row.setPadding(0, Ui.dpI(context, 7f), 0, Ui.dpI(context, 7f))

            val swatch = View(context)
            swatch.setBackgroundColor(biome.accent)
            row.addView(swatch, LinearLayout.LayoutParams(Ui.dpI(context, 5f), Ui.dpI(context, 62f)))

            val texts = LinearLayout(context)
            texts.orientation = LinearLayout.VERTICAL
            texts.setPadding(Ui.dpI(context, 12f), 0, 0, 0)
            texts.addView(Ui.label(context, biome.displayName.uppercase(), 12f, Ui.TEXT, true, 0.14f))
            texts.addView(Ui.label(context, BiomeLore.text(biome), 10f, Ui.TEXT_DIM, false, 0.03f))
            texts.addView(Ui.label(context, BiomeLore.hazard(biome), 9.5f, Ui.ACCENT, false, 0.06f))
            texts.addView(Ui.label(context, BiomeLore.role(biome), 9f, Ui.GOLD, false, 0.03f))
            row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            col.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }

        col.addView(Ui.spacer(context, 14f))
        addBack(col) { showSanctuary() }
        addBoundedPanel(col, 420f)
    }

    // ------------------------------------------------------------------ the loop

    /**
     * The loop panel: every gate in order, the beat it belongs to, the region it sits in and
     * how high it is, so a player can learn the route before flying it.
     */
    fun showMap(snap: Snapshot) {
        clear()
        Sfx.swipe()
        screen = SCREEN_MAP
        addView(Ui.scrim(context, 0xC0000000.toInt()), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val col = panelColumn("THE LOOP")
        col.addView(
            Ui.label(
                context,
                "Fourteen gates around one valley: low over the meadow, through a gap in the wood, " +
                    "up the range on the thermals, then the glide home.",
                10f, Ui.TEXT_DIM, false, 0.04f
            )
        )
        col.addView(Ui.spacer(context, 12f))
        if (snap.gateTotal > 0 && snap.mode == Mode.FLYING) {
            col.addView(Ui.label(context, "Flying to gate ${snap.gate} · ${snap.gateBeat}", 11f, Ui.ACCENT, true, 0.10f))
            col.addView(Ui.spacer(context, 10f))
        }

        for (i in 0 until Route.COUNT) {
            val region = Biome.all[route.regionOf(i)]
            val row = LinearLayout(context)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(0, Ui.dpI(context, 6f), 0, Ui.dpI(context, 6f))

            // the gate number in its region's colour
            val badge = Ui.label(context, String.format("%02d", i + 1), 12f, region.accent, true, 0.06f)
            badge.minimumWidth = Ui.dpI(context, 30f)
            row.addView(badge)

            val texts = LinearLayout(context)
            texts.orientation = LinearLayout.VERTICAL
            texts.setPadding(Ui.dpI(context, 8f), 0, 0, 0)
            texts.addView(Ui.label(context, route.beatOf(i).uppercase(), 11f, Ui.TEXT, true, 0.14f))
            texts.addView(Ui.label(context, region.displayName, 9.5f, Ui.TEXT_DIM, false, 0.03f))
            row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            row.addView(Ui.label(context, "${route.y[i].toInt()} m", 10f, Ui.TEXT_DIM, false, 0.08f))
            col.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }

        col.addView(Ui.spacer(context, 10f))
        col.addView(Ui.label(context, "${route.loopLength().toInt()} m around the loop.", 9.5f, Ui.TEXT_DIM, false, 0.03f))
        col.addView(Ui.spacer(context, 14f))
        addBack(col) { showSanctuary() }
        addBoundedPanel(col, 420f)
    }

    fun notVisible(): Boolean = screen == SCREEN_NONE
}