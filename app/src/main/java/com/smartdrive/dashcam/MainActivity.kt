package com.smartdrive.dashcam

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.widget.*

class MainActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.rgb(9, 16, 29)
        window.navigationBarColor = Color.rgb(9, 16, 29)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 36, 28, 20)
            setBackgroundColor(Color.rgb(9, 16, 29))
        }

        fun label(
            text: String,
            size: Float,
            color: Int = Color.WHITE
        ): TextView = TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            setPadding(0, 16, 0, 16)
        }

        root.addView(
            label("◉ SmartDrive AI", 28f, Color.rgb(68, 205, 244))
        )

        root.addView(
            label("DASHCAM CONTROL CENTER • PROTOTYPE", 12f, Color.LTGRAY)
        )

        val preview = label(
            "CAMERA PREVIEW\n\nCamera integration coming soon",
            21f
        ).apply {
            gravity = Gravity.CENTER
            setBackgroundColor(Color.rgb(24, 43, 65))
        }

        root.addView(
            preview,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                2f
            )
        )

        root.addView(
            label("SPEED — km/h     GPS Offline", 17f)
        )

        root.addView(
            label("RECORDING Inactive     STORAGE —", 16f)
        )

        val status = label(
            "Dashboard prototype. No video is being recorded.",
            13f,
            Color.LTGRAY
        )

        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        listOf(
            "Dashboard",
            "Recordings",
            "Trips",
            "Settings"
        ).forEach { name ->

            val button = Button(this).apply {
                text = name
                textSize = 10f

                setOnClickListener {
                    status.text = "$name: Feature coming soon."
                }
            }

            tabs.addView(
                button,
                LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                )
            )
        }

        root.addView(tabs)
        root.addView(status)

        setContentView(root)
    }
}
