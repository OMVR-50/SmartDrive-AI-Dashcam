package com.forthing.dashcam

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

object Palette {
    var BG = Color.parseColor("#07070A")
    var SURFACE = Color.parseColor("#141418")
    var SURFACE2 = Color.parseColor("#1E1E24")
    var STROKE = Color.parseColor("#3A1418")
    var RED = Color.parseColor("#E10600")
    var RED_LIGHT = Color.parseColor("#FF3B30")
    var TEXT = Color.parseColor("#F5F2F2")
    var MUTED = Color.parseColor("#9C969A")
    val GREEN = Color.parseColor("#2ECC71")
    val AMBER = Color.parseColor("#FFB020")

    fun applyTheme(c: Context) {
        val mode = c.getSharedPreferences("forthing_appearance", Context.MODE_PRIVATE)
            .getString("theme", "system") ?: "system"
        val night = (c.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val light = mode == "light" || (mode == "system" && !night)
        BG = Color.parseColor(if (light) "#F6F6F8" else "#07070A")
        SURFACE = Color.parseColor(if (light) "#FFFFFF" else "#141418")
        SURFACE2 = Color.parseColor(if (light) "#EAEAF0" else "#1E1E24")
        TEXT = Color.parseColor(if (light) "#17171B" else "#F5F2F2")
        MUTED = Color.parseColor(if (light) "#555560" else "#9C969A")
    }

    val ACCENTS = listOf("red", "orange", "blue", "gold", "green")

    /** Changes the accent colour used by buttons, gauges and highlights. */
    fun applyAccent(name: String) {
        when (name) {
            "orange" -> set("#FF6A00", "#FF8C3A", "#3A2414")
            "blue" -> set("#1E6BFF", "#4C8DFF", "#14213A")
            "gold" -> set("#C9A227", "#E3C14B", "#3A3114")
            "green" -> set("#00B85C", "#2EE07F", "#143A24")
            else -> set("#E10600", "#FF3B30", "#3A1418")
        }
    }

    private fun set(main: String, light: String, stroke: String) {
        RED = Color.parseColor(main)
        RED_LIGHT = Color.parseColor(light)
        STROKE = Color.parseColor(stroke)
    }
}

const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
fun Context.dpf(v: Float): Float = v * resources.displayMetrics.density

fun fmtSize(b: Long): String = when {
    b >= 1073741824L -> String.format(Locale.US, "%.2f GB", b / 1073741824.0)
    b >= 1048576L -> String.format(Locale.US, "%.1f MB", b / 1048576.0)
    else -> "${b / 1024} KB"
}

object Ui {
    fun text(c: Context, s: String, size: Float, color: Int, bold: Boolean = false): TextView {
        val t = TextView(c)
        t.text = s
        t.textSize = size
        t.setTextColor(color)
        if (bold) t.typeface = Typeface.DEFAULT_BOLD
        return t
    }

    fun bg(c: Context, fill: Int, radius: Int = 16, stroke: Int = 0): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(fill)
        d.cornerRadius = c.dpf(radius.toFloat())
        if (stroke != 0) d.setStroke(c.dp(1), stroke)
        return d
    }

    fun card(c: Context, pad: Int = 14): LinearLayout {
        val l = LinearLayout(c)
        l.orientation = LinearLayout.VERTICAL
        l.background = bg(c, Palette.SURFACE, 18, Palette.STROKE)
        l.setPadding(c.dp(pad), c.dp(pad), c.dp(pad), c.dp(pad))
        return l
    }

    fun button(c: Context, label: String, fill: Int = Palette.RED, fg: Int = Color.WHITE, onClick: () -> Unit): TextView {
        val b = TextView(c)
        b.text = label
        b.textSize = 14f
        b.setTextColor(fg)
        b.typeface = Typeface.DEFAULT_BOLD
        b.gravity = Gravity.CENTER
        b.background = bg(c, fill, 14, if (fill == Palette.RED) 0 else Palette.STROKE)
        b.setPadding(c.dp(12), c.dp(12), c.dp(12), c.dp(12))
        b.isClickable = true
        b.isFocusable = true
        b.setOnClickListener { v ->
            Anim.press(v)
            onClick()
        }
        return b
    }

    fun column(c: Context): LinearLayout {
        val l = LinearLayout(c)
        l.orientation = LinearLayout.VERTICAL
        return l
    }

    fun row(c: Context): LinearLayout {
        val l = LinearLayout(c)
        l.orientation = LinearLayout.HORIZONTAL
        l.gravity = Gravity.CENTER_VERTICAL
        return l
    }

    fun lp(c: Context, top: Int = 0, bottom: Int = 10): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(MATCH, WRAP)
        p.topMargin = c.dp(top)
        p.bottomMargin = c.dp(bottom)
        return p
    }

    fun weight(c: Context, margin: Int = 4): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(0, WRAP, 1f)
        p.marginStart = c.dp(margin)
        p.marginEnd = c.dp(margin)
        return p
    }

    fun scroll(c: Context, child: LinearLayout): ScrollView {
        val s = ScrollView(c)
        s.isFillViewport = true
        s.isVerticalScrollBarEnabled = false
        s.addView(child)
        return s
    }
}
