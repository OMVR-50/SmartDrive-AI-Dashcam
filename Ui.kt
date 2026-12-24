package com.smartdrive.dashcam

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

object Palette {
    val BG = Color.parseColor("#070D18")
    val SURFACE = Color.parseColor("#111B2B")
    val SURFACE2 = Color.parseColor("#1A2840")
    val STROKE = Color.parseColor("#24385A")
    val ACCENT = Color.parseColor("#2FD3F0")
    val RED = Color.parseColor("#FF4D5E")
    val GREEN = Color.parseColor("#35E08A")
    val AMBER = Color.parseColor("#FFB547")
    val TEXT = Color.parseColor("#EAF2FF")
    val MUTED = Color.parseColor("#8DA2BF")
    val DARK_TEXT = Color.parseColor("#041019")
}

const val MATCH = -1
const val WRAP = -2

class Ui(private val c: Context) {
    fun dp(v: Int): Int = (v * c.resources.displayMetrics.density + 0.5f).toInt()

    fun bg(color: Int, radius: Int = 18, stroke: Int? = Palette.STROKE): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
            if (stroke != null) setStroke(dp(1), stroke)
        }

    fun pressable(color: Int, radius: Int = 14): Drawable =
        RippleDrawable(ColorStateList.valueOf(Color.argb(60, 255, 255, 255)), bg(color, radius, null), null)

    fun text(s: String, size: Float = 14f, color: Int = Palette.TEXT, bold: Boolean = false): TextView =
        TextView(c).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    fun label(s: String): TextView = text(s, 11f, Palette.MUTED, true).apply { letterSpacing = 0.12f }

    fun column(): LinearLayout = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }

    fun row(): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    fun card(padding: Int = 14): LinearLayout = column().apply {
        background = bg(Palette.SURFACE)
        setPadding(dp(padding), dp(padding), dp(padding), dp(padding))
    }

    fun button(label: String, color: Int = Palette.SURFACE2, textColor: Int = Palette.TEXT, onClick: () -> Unit): TextView =
        TextView(c).apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(textColor)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            background = pressable(color, 14)
            setPadding(dp(12), dp(13), dp(12), dp(13))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    fun smallButton(label: String, textColor: Int, onClick: () -> Unit): TextView =
        button(label, Palette.SURFACE2, textColor, onClick).apply {
            textSize = 12f
            setPadding(dp(4), dp(9), dp(4), dp(9))
            maxLines = 1
        }

    fun chip(s: String, bgColor: Int, textColor: Int): TextView = text(s, 11f, textColor, true).apply {
        background = bg(bgColor, 12, null)
        setPadding(dp(9), dp(5), dp(9), dp(5))
    }

    fun lpMW(bottom: Int = 10): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(bottom) }

    fun lpWeight(start: Int = 0, end: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, WRAP, 1f).apply {
            marginStart = dp(start)
            marginEnd = dp(end)
        }
}
