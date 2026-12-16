package com.pawar.skyboundhorizon.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.pawar.skyboundhorizon.audio.Sfx

/**
 * A small, consistent design system for the game: deep navy glass panels, a cyan accent,
 * gold for shards and wide letter spacing on labels.
 */
object Ui {

    val ACCENT = 0xFF5BD8FF.toInt()
    val ACCENT_DEEP = 0xFF1E7FB8.toInt()
    val GOLD = 0xFFFFC46B.toInt()
    val DANGER = 0xFFFF5C6E.toInt()
    val TEXT = 0xFFF3F8FF.toInt()
    val TEXT_DIM = 0xFF9DB2CC.toInt()
    val PANEL = 0xF00A1220.toInt()
    val PANEL_LIGHT = 0xFF122238.toInt()

    fun dp(context: Context, value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics)

    fun dpI(context: Context, value: Float): Int = dp(context, value).toInt()

    fun panelDrawable(context: Context, radius: Float = 18f, fill: Int = PANEL, stroke: Int = 0x33FFFFFF): GradientDrawable {
        val bg = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(fill, 0xD9050A14.toInt()))
        bg.cornerRadius = dp(context, radius)
        bg.setStroke(dpI(context, 1f), stroke)
        return bg
    }

    fun label(context: Context, text: String, sizeSp: Float, color: Int = TEXT, bold: Boolean = false, spacing: Float = 0.10f): TextView {
        val tv = TextView(context)
        tv.text = text
        tv.setTextColor(color)
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        tv.letterSpacing = spacing
        tv.typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
        tv.includeFontPadding = false
        return tv
    }

    fun heading(context: Context, text: String, sizeSp: Float): TextView {
        val tv = label(context, text, sizeSp, TEXT, bold = true, spacing = 0.02f)
        tv.typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        return tv
    }

    fun button(context: Context, text: String, primary: Boolean = false): TextView {
        val tv = label(
            context, text.uppercase(), if (primary) 15f else 13f,
            if (primary) 0xFF04121F.toInt() else TEXT,
            bold = true, spacing = 0.14f
        )
        val fillTop = if (primary) ACCENT else 0x33FFFFFF
        val fillBottom = if (primary) ACCENT_DEEP else 0x14FFFFFF
        val bg = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(fillTop, fillBottom))
        bg.cornerRadius = dp(context, 14f)
        if (!primary) bg.setStroke(dpI(context, 1f), 0x40FFFFFF)
        val ripple = ColorStateList.valueOf(if (primary) 0x66000000 else 0x44FFFFFF)
        tv.background = RippleDrawable(ripple, bg, null)
        tv.gravity = Gravity.CENTER
        tv.isClickable = true
        tv.isFocusable = true
        // a gamepad d-pad or a keyboard tab moving the focus plays the cursor tick
        tv.setOnFocusChangeListener { _, hasFocus -> if (hasFocus) Sfx.cursor() }
        tv.minimumHeight = dpI(context, 48f)
        tv.setPadding(dpI(context, 22f), dpI(context, 13f), dpI(context, 22f), dpI(context, 13f))
        return tv
    }

    fun column(context: Context, spacingDp: Float = 14f): LinearLayout {
        val ll = LinearLayout(context)
        ll.orientation = LinearLayout.VERTICAL
        ll.gravity = Gravity.CENTER_HORIZONTAL
        return ll
    }

    fun spacer(context: Context, heightDp: Float): View {
        val v = View(context)
        v.layoutParams = LinearLayout.LayoutParams(1, dpI(context, heightDp))
        return v
    }

    fun statsRow(context: Context, label: String, value: String, accent: Int = TEXT): LinearLayout {
        val row = LinearLayout(context)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val l = label(context, label.uppercase(), 11f, TEXT_DIM, bold = false, spacing = 0.16f)
        val v = label(context, value, 16f, accent, bold = true, spacing = 0.04f)
        row.addView(l, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(v)
        row.setPadding(0, dpI(context, 5f), 0, dpI(context, 5f))
        return row
    }

    fun scrim(context: Context, alpha: Int = 0xB3000000.toInt()): View {
        val v = View(context)
        v.setBackgroundColor(alpha)
        v.isClickable = true
        return v
    }

    fun comma(value: Int): String {
        val sb = StringBuilder()
        val s = Math.abs(value).toString()
        for (i in s.indices) {
            if (i > 0 && (s.length - i) % 3 == 0) sb.append(',')
            sb.append(s[i])
        }
        return if (value < 0) "-$sb" else sb.toString()
    }

    fun time(seconds: Float): String {
        val total = seconds.toInt()
        val m = total / 60
        val s = total % 60
        return String.format("%d:%02d", m, s)
    }

    fun translucent(color: Int, alpha: Float): Int {
        val a = (Color.alpha(color) * alpha).toInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }
}