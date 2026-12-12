package com.pawar.skyboundhorizon.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import com.pawar.skyboundhorizon.game.InputState
import com.pawar.skyboundhorizon.game.Snapshot
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The in-flight HUD, drawn with Canvas over the 3D surface: health and stamina, compass ribbon,
 * score, biome pill, speed/altitude and the touch controls (stick, boost, dive, roll) with
 * cooldown arcs. No XML, no text views: one pass, one paint set, 60 fps.
 */
class HudView(context: Context) : View(context) {

    var snapshotProvider: () -> Snapshot = { Snapshot() }
    var inputListener: (InputState) -> Unit = {}
    var pauseListener: () -> Unit = {}

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val bold = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
    }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }

    private var w = 0f
    private var h = 0f
    private var dp = 1f

    private val panelRect = RectF()
    private val scoreRect = RectF()
    private val pauseRect = RectF()
    private var stickBaseX = 0f
    private var stickBaseY = 0f
    private var stickRadius = 0f
    private var knobX = 0f
    private var knobY = 0f
    private var boostX = 0f
    private var boostY = 0f
    private var boostR = 0f
    private var rollX = 0f
    private var rollY = 0f
    private var rollR = 0f
    private var diveX = 0f
    private var diveY = 0f
    private var diveR = 0f

    private var stickPointer = -1
    private var stickVecX = 0f
    private var stickVecY = 0f
    private var boostPointer = -1
    private var rollPointer = -1
    private var divePointer = -1

    private val ticker = object : Runnable {
        override fun run() {
            invalidate()
            postOnAnimation(this)
        }
    }

    init {
        setWillNotDraw(false)
        isClickable = true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postOnAnimation(ticker)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(ticker)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(width: Int, height: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(width, height, oldw, oldh)
        w = width.toFloat()
        h = height.toFloat()
        dp = Ui.dp(context, 1f)
        panelRect.set(16f * dp, 16f * dp, 250f * dp, 104f * dp)
        pauseRect.set(w - 58f * dp, 16f * dp, w - 16f * dp, 58f * dp)
        scoreRect.set(w - 268f * dp, 16f * dp, w - 70f * dp, 72f * dp)
        stickBaseX = 104f * dp
        stickBaseY = h - 104f * dp
        stickRadius = 52f * dp
        knobX = stickBaseX
        knobY = stickBaseY
        boostX = w - 92f * dp
        boostY = h - 96f * dp
        boostR = 46f * dp
        rollX = w - 190f * dp
        rollY = h - 62f * dp
        rollR = 28f * dp
        diveX = w - 92f * dp
        diveY = h - 196f * dp
        diveR = 28f * dp
    }

    // ------------------------------------------------------------------ input

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex
                handleDown(event.getPointerId(idx), event.getX(idx), event.getY(idx))
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.pointerCount) {
                    if (event.getPointerId(i) == stickPointer) {
                        updateStick(event.getX(i), event.getY(i))
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val idx = event.actionIndex
                handleUp(event.getPointerId(idx))
                if (event.actionMasked == MotionEvent.ACTION_CANCEL) resetPointers()
            }
        }
        pushInput()
        return true
    }

    private fun handleDown(id: Int, x: Float, y: Float) {
        if (pauseRect.contains(x, y)) {
            pauseListener.invoke()
            return
        }
        if (dist(x, y, boostX, boostY) < boostR * 1.15f) {
            boostPointer = id
            return
        }
        if (dist(x, y, rollX, rollY) < rollR * 1.3f) {
            rollPointer = id
            return
        }
        if (dist(x, y, diveX, diveY) < diveR * 1.3f) {
            divePointer = id
            return
        }
        if (x < w * 0.56f && stickPointer < 0) {
            stickPointer = id
            stickBaseX = x
            stickBaseY = y
            knobX = x
            knobY = y
            stickVecX = 0f
            stickVecY = 0f
        }
    }

    private fun handleUp(id: Int) {
        if (id == stickPointer) {
            stickPointer = -1
            stickVecX = 0f
            stickVecY = 0f
            stickBaseX = 104f * dp
            stickBaseY = h - 104f * dp
            knobX = stickBaseX
            knobY = stickBaseY
        }
        if (id == boostPointer) boostPointer = -1
        if (id == rollPointer) rollPointer = -1
        if (id == divePointer) divePointer = -1
    }

    private fun resetPointers() {
        stickPointer = -1
        boostPointer = -1
        rollPointer = -1
        divePointer = -1
        stickVecX = 0f
        stickVecY = 0f
        knobX = stickBaseX
        knobY = stickBaseY
    }

    private fun updateStick(x: Float, y: Float) {
        val dx = x - stickBaseX
        val dy = y - stickBaseY
        val len = sqrt(dx * dx + dy * dy)
        val max = stickRadius * 1.15f
        val clamped = if (len > max) max / len else 1f
        knobX = stickBaseX + dx * clamped
        knobY = stickBaseY + dy * clamped
        stickVecX = (dx * clamped / max).coerceIn(-1f, 1f)
        stickVecY = (dy * clamped / max).coerceIn(-1f, 1f)
    }

    private fun pushInput() {
        inputListener(
            InputState(
                stickX = stickVecX,
                stickY = -stickVecY,
                boosting = boostPointer >= 0,
                diving = divePointer >= 0,
                roll = rollPointer >= 0
            )
        )
    }

    // ------------------------------------------------------------------ drawing

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (w <= 0f) return
        val snap = snapshotProvider()

        drawVitals(canvas, snap)
        drawCompass(canvas, snap)
        drawScore(canvas, snap)
        drawPauseButton(canvas)
        drawControls(canvas, snap)
        drawReadout(canvas, snap)
        drawThreat(canvas, snap)
    }

    private fun drawThreat(canvas: Canvas, snap: Snapshot) {
        val t = snap.threat
        if (t < 0.08f) return
        strokeStyle(Ui.translucent(Ui.DANGER, t * 0.55f), 3f)
        canvas.drawRoundRect(RectF(2f * dp, 2f * dp, w - 2f * dp, h - 2f * dp), 20f * dp, 20f * dp, stroke)

        val message = if (t > 0.72f) "STRIKE INBOUND  ·  ROLL TO EVADE" else "DRAKE ON YOUR TAIL"
        // below the compass ribbon, never over the vitals panel or the score
        val y = 172f * dp
        val half = minOf(150f * dp, w * 0.5f - 20f * dp)
        val rect = RectF(w * 0.5f - half, y - 24f * dp, w * 0.5f + half, y + 8f * dp)
        fillStyle(Ui.translucent(0xFF3A0A12.toInt(), 0.55f + 0.35f * t))
        canvas.drawRoundRect(rect, 16f * dp, 16f * dp, fill)
        strokeStyle(Ui.translucent(Ui.DANGER, 0.5f + 0.4f * t), 1.4f)
        canvas.drawRoundRect(rect, 16f * dp, 16f * dp, stroke)
        labelCentred(canvas, message, w * 0.5f, y, 10f * dp, Ui.DANGER, 0.16f)
    }

    private fun drawVitals(canvas: Canvas, snap: Snapshot) {
        fillStyle(Ui.translucent(Ui.PANEL, 0.86f))
        canvas.drawRoundRect(panelRect, 16f * dp, 16f * dp, fill)
        strokeStyle(0x33FFFFFF, 1f)
        canvas.drawRoundRect(panelRect, 16f * dp, 16f * dp, stroke)

        val left = panelRect.left + 14f * dp
        val barW = panelRect.width() - 28f * dp
        label(canvas, "HEALTH", left, panelRect.top + 22f * dp, 8.5f * dp, Ui.TEXT_DIM, 0.18f)
        bar(canvas, left, panelRect.top + 28f * dp, barW, 9f * dp, snap.health, 0xFFFF6B7A.toInt(), 0xFFFF9B6B.toInt())
        label(canvas, "STAMINA", left, panelRect.top + 58f * dp, 8.5f * dp, Ui.TEXT_DIM, 0.18f)
        bar(canvas, left, panelRect.top + 64f * dp, barW, 9f * dp, snap.stamina, Ui.ACCENT, 0xFF7CFFC9.toInt())

        // biome pill, level with the compass ribbon
        val pillTop = panelRect.bottom + 8f * dp
        val pill = RectF(panelRect.left, pillTop, panelRect.left + 200f * dp, pillTop + 30f * dp)
        fillStyle(0x99101828.toInt())
        canvas.drawRoundRect(pill, 15f * dp, 15f * dp, fill)
        strokeStyle(0x3360D9FF, 1f)
        canvas.drawRoundRect(pill, 15f * dp, 15f * dp, stroke)
        label(canvas, snap.biome.uppercase(), pill.left + 12f * dp, pill.top + 19.5f * dp, 9.5f * dp, Ui.ACCENT, 0.14f)
    }

    private fun drawCompass(canvas: Canvas, snap: Snapshot) {
        val cx = w * 0.5f
        // The top row belongs to the vitals panel and the score, so the ribbon sits just below
        // them and takes only the room the biome pill leaves free.
        val top = 112f * dp
        val width = minOf(220f * dp, w - 400f * dp)
        if (width < 120f * dp) return
        val height = 34f * dp
        val rect = RectF(cx - width * 0.5f, top, cx + width * 0.5f, top + height)
        fillStyle(0x8C0A1220.toInt())
        canvas.drawRoundRect(rect, 12f * dp, 12f * dp, fill)
        strokeStyle(0x2EFFFFFF, 1f)
        canvas.drawRoundRect(rect, 12f * dp, 12f * dp, stroke)

        canvas.save()
        canvas.clipRect(rect.left + 8f * dp, rect.top, rect.right - 8f * dp, rect.bottom)
        val heading = snap.heading
        val pxPerDeg = width / 180f
        var deg = heading - 90f
        while (deg <= heading + 90f) {
            val x = cx + (deg - heading) * pxPerDeg
            val major = ((deg % 90f) + 90f) % 90f < 0.5f
            val mid = ((deg % 30f) + 30f) % 30f < 0.5f
            if (major || mid) {
                strokeStyle(if (major) 0xAAFFFFFF.toInt() else 0x44FFFFFF, 1f)
                canvas.drawLine(x, rect.top + 6f * dp, x, rect.top + (if (major) 18f else 11f) * dp, stroke)
                if (major) {
                    val norm = ((deg % 360f) + 360f) % 360f
                    val name = when {
                        abs(norm) < 1f || abs(norm - 360f) < 1f -> "N"
                        abs(norm - 90f) < 1f -> "E"
                        abs(norm - 180f) < 1f -> "S"
                        abs(norm - 270f) < 1f -> "W"
                        else -> ""
                    }
                    if (name.isNotEmpty()) {
                        label(canvas, name, x - 4f * dp, rect.bottom - 5f * dp, 10f * dp, Ui.TEXT, 0.02f)
                    }
                }
            }
            deg += 5f
        }
        canvas.restore()

        // heading pointer
        val path = Path()
        path.moveTo(cx, rect.top + 2f * dp)
        path.lineTo(cx - 5f * dp, rect.top - 4f * dp)
        path.lineTo(cx + 5f * dp, rect.top - 4f * dp)
        path.close()
        fillStyle(Ui.ACCENT)
        canvas.drawPath(path, fill)

        label(
            canvas,
            "${snap.heading.toInt()}°",
            cx - 16f * dp,
            rect.bottom - 5f * dp,
            10f * dp,
            Ui.ACCENT,
            0.06f
        )
    }

    private fun drawScore(canvas: Canvas, snap: Snapshot) {
        fillStyle(0x8C0A1220.toInt())
        canvas.drawRoundRect(scoreRect, 14f * dp, 14f * dp, fill)
        strokeStyle(0x2EFFFFFF, 1f)
        canvas.drawRoundRect(scoreRect, 14f * dp, 14f * dp, stroke)

        label(canvas, "SCORE", scoreRect.left + 14f * dp, scoreRect.top + 20f * dp, 8.5f * dp, Ui.TEXT_DIM, 0.18f)
        label(canvas, Ui.comma(snap.score), scoreRect.left + 14f * dp, scoreRect.top + 48f * dp, 21f * dp, Ui.TEXT, 0.02f)

        val shardCx = scoreRect.right - 74f * dp
        val shardCy = scoreRect.centerY() - 2f * dp
        drawShard(canvas, shardCx, shardCy, 8f * dp)
        label(canvas, "${snap.shards}", shardCx + 12f * dp, shardCy + 6f * dp, 15f * dp, Ui.GOLD, 0.02f)

        label(
            canvas,
            "LV ${snap.level}  ·  ${snap.xp} XP",
            scoreRect.left + 14f * dp,
            scoreRect.bottom - 8f * dp,
            7.5f * dp,
            Ui.TEXT_DIM,
            0.14f
        )
    }

    private fun drawPauseButton(canvas: Canvas) {
        val cx = pauseRect.centerX()
        val cy = pauseRect.centerY()
        fillStyle(0x8C0A1220.toInt())
        canvas.drawCircle(cx, cy, 21f * dp, fill)
        strokeStyle(0x2EFFFFFF, 1f)
        canvas.drawCircle(cx, cy, 21f * dp, stroke)
        fillStyle(Ui.TEXT)
        canvas.drawRoundRect(RectF(cx - 6f * dp, cy - 8f * dp, cx - 3f * dp, cy + 8f * dp), 1.5f * dp, 1.5f * dp, fill)
        canvas.drawRoundRect(RectF(cx + 3f * dp, cy - 8f * dp, cx + 6f * dp, cy + 8f * dp), 1.5f * dp, 1.5f * dp, fill)
    }

    private fun drawControls(canvas: Canvas, snap: Snapshot) {
        // stick
        fillStyle(0x330B1A2A)
        canvas.drawCircle(stickBaseX, stickBaseY, stickRadius, fill)
        strokeStyle(0x5560D9FF, 1.5f)
        canvas.drawCircle(stickBaseX, stickBaseY, stickRadius, stroke)
        fillStyle(0x66FFFFFF)
        canvas.drawCircle(knobX, knobY, stickRadius * 0.42f, fill)
        strokeStyle(0x99FFFFFF.toInt(), 1.5f)
        canvas.drawCircle(knobX, knobY, stickRadius * 0.42f, stroke)

        // boost
        val boostHot = boostPointer >= 0
        fillStyle(if (boostHot) 0xCC38C8FF.toInt() else 0x7A0E2233)
        canvas.drawCircle(boostX, boostY, boostR, fill)
        strokeStyle(if (boostHot) 0xFFBFF4FF.toInt() else 0x6660D9FF, 2f)
        canvas.drawCircle(boostX, boostY, boostR, stroke)
        if (snap.stamina < 0.999f) {
            arc.color = Ui.ACCENT
            arc.strokeWidth = 4f * dp
            val start = -90f
            val sweep = 360f * (1f - snap.stamina)
            canvas.drawArc(
                boostX - boostR - 6f * dp, boostY - boostR - 6f * dp,
                boostX + boostR + 6f * dp, boostY + boostR + 6f * dp,
                start, -sweep, false, arc
            )
        }
        labelCentred(canvas, "BOOST", boostX, boostY + 4f * dp, 10f * dp, if (boostHot) 0xFF04121F.toInt() else Ui.ACCENT, 0.12f)

        // dive
        val diveHot = divePointer >= 0
        fillStyle(if (diveHot) 0xCC9B7BFF.toInt() else 0x7A141028)
        canvas.drawCircle(diveX, diveY, diveR, fill)
        strokeStyle(if (diveHot) 0xFFE3DAFF.toInt() else 0x66866BFF, 2f)
        canvas.drawCircle(diveX, diveY, diveR, stroke)
        labelCentred(canvas, "DIVE", diveX, diveY + 3.5f * dp, 9f * dp, if (diveHot) 0xFF0B0418.toInt() else 0xFFB9A9FF.toInt(), 0.10f)

        // roll
        val rollHot = rollPointer >= 0
        val ready = snap.rollReady
        fillStyle(if (rollHot) 0xCCFFC46B.toInt() else if (ready) 0x7A2A2010 else 0x5A1A1A1A)
        canvas.drawCircle(rollX, rollY, rollR, fill)
        strokeStyle(if (rollHot) 0xFFFFF0D0.toInt() else if (ready) 0x99FFC46B.toInt() else 0x44FFFFFF, 1.6f)
        canvas.drawCircle(rollX, rollY, rollR, stroke)
        labelCentred(canvas, "ROLL", rollX, rollY + 3.5f * dp, 8.5f * dp, if (ready) Ui.GOLD else Ui.TEXT_DIM, 0.10f)
    }

    private fun drawReadout(canvas: Canvas, snap: Snapshot) {
        val y = h - 22f * dp
        val cx = w * 0.5f
        val alt = "${snap.altitude.toInt()} m"
        val spd = "${(snap.speed * 3.6f).toInt()} km/h"
        val mid = "ALT $alt   ·   $spd"
        paintText(canvas, mid, cx, y, 11f * dp, Ui.TEXT, 0.12f, bold, Paint.Align.CENTER)
    }

    private fun drawShard(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val path = Path()
        path.moveTo(cx, cy - r)
        path.lineTo(cx + r * 0.66f, cy)
        path.lineTo(cx, cy + r)
        path.lineTo(cx - r * 0.66f, cy)
        path.close()
        fillStyle(Ui.GOLD)
        canvas.drawPath(path, fill)
    }

    private fun bar(canvas: Canvas, x: Float, y: Float, width: Float, height: Float, value: Float, from: Int, to: Int) {
        val rect = RectF(x, y, x + width, y + height)
        fillStyle(0x66101622)
        canvas.drawRoundRect(rect, height * 0.5f, height * 0.5f, fill)
        val v = value.coerceIn(0f, 1f)
        if (v <= 0.001f) return
        val barRect = RectF(x, y, x + width * v, y + height)
        fill.shader = LinearGradient(x, y, x + width, y, from, to, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(barRect, height * 0.5f, height * 0.5f, fill)
        fill.shader = null
    }

    private fun label(canvas: Canvas, str: String, x: Float, y: Float, size: Float, color: Int, spacing: Float) {
        paintText(canvas, str, x, y, size, color, spacing, text, Paint.Align.LEFT)
    }

    private fun labelCentred(canvas: Canvas, str: String, x: Float, y: Float, size: Float, color: Int, spacing: Float) {
        paintText(canvas, str, x, y, size, color, spacing, bold, Paint.Align.CENTER)
    }

    private fun paintText(
        canvas: Canvas,
        str: String,
        x: Float,
        y: Float,
        size: Float,
        color: Int,
        spacing: Float,
        paint: Paint,
        align: Paint.Align,
    ) {
        paint.textSize = size
        paint.letterSpacing = spacing
        paint.color = color
        paint.textAlign = align
        canvas.drawText(str, x, y, paint)
        paint.textAlign = Paint.Align.LEFT
    }

    private fun fillStyle(color: Int) {
        fill.style = Paint.Style.FILL
        fill.color = color
        fill.shader = null
    }

    private fun strokeStyle(color: Int, widthDp: Float) {
        stroke.color = color
        stroke.strokeWidth = widthDp * dp
    }

    private fun dist(x0: Float, y0: Float, x1: Float, y1: Float): Float {
        val dx = x0 - x1
        val dy = y0 - y1
        return sqrt(dx * dx + dy * dy)
    }
}