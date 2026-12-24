package com.smartdrive.dashcam

import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

object V4Brand {
    private fun label(ctx: Context, text: String, size: Float, color: Int): TextView = TextView(ctx).apply {
        this.text = text; textSize = size; setTextColor(color); setPadding(20, 12, 20, 12)
    }
    fun motionCard(ctx: Context): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.rgb(35, 17, 22))
        addView(label(ctx, "FORTHING  /  DASH-CAM V4", 18f, Color.rgb(255, 75, 75)))
        val car = label(ctx, "▰  ◉━━━━━━━━◉  ▰", 23f, Color.WHITE).apply { gravity = Gravity.CENTER }
        addView(car)
        ObjectAnimator.ofFloat(car, "translationX", -8f, 8f).apply {
            duration = 2100; repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE; start()
        }
        addView(label(ctx, "FACTORY DVR  •  PHONE CAMERA  •  GPS", 12f, Color.LTGRAY))
    }
    fun aboutCard(ctx: Context): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.rgb(35, 17, 22))
        addView(label(ctx, "Forthing Dash-Cam V4", 20f, Color.rgb(255, 75, 75)))
        addView(label(ctx, "Developed by Omar monttaser omara", 15f, Color.WHITE))
        addView(label(ctx, "Independent application; not affiliated with the vehicle manufacturer.", 12f, Color.LTGRAY))
    }
}
