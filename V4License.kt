package com.smartdrive.dashcam

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

object V4License {
    private const val KEY = "v4_preview_start"
    private const val PERIOD = 7L * 24L * 60L * 60L * 1000L
    fun isUnlocked(ctx: Context): Boolean {
        val p = ctx.getSharedPreferences("forthing_v4", Context.MODE_PRIVATE)
        var start = p.getLong(KEY, 0L)
        if (start == 0L) {
            start = System.currentTimeMillis()
            p.edit().putLong(KEY, start).apply()
        }
        return System.currentTimeMillis() - start < PERIOD
    }
    fun showLocked(ctx: Context) {
        AlertDialog.Builder(ctx).setTitle("Premium preview ended")
            .setMessage("Trips is a premium preview feature. No paid license activation is available in this build. Recording and saved clips remain accessible.")
            .setPositiveButton("OK", null).show()
    }
    fun settingsCard(ctx: Context): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.rgb(35, 17, 22))
        addView(TextView(ctx).apply {
            text = if (isUnlocked(ctx)) "PRO  •  7-day local preview active" else "PRO  •  Preview expired"
            textSize = 17f; setTextColor(Color.rgb(255, 85, 85)); setPadding(20, 20, 20, 20)
        })
        addView(TextView(ctx).apply {
            text = "Trips preview only. No purchase or activation is implemented."
            setTextColor(Color.WHITE); setPadding(20, 5, 20, 20)
        })
    }
}
