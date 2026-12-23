package com.forthing.dashcam

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.view.animation.OvershootInterpolator
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Minimal line icons drawn in code (24 x 24 grid) – crisp at any size, tintable and animated. */
class LineIcon(c: Context, private val kind: Int) : View(c) {
    companion object {
        const val DRIVE = 0
        const val CAMERA = 1
        const val DVR = 2
        const val PIN = 3
        const val FILM = 4
        const val GEAR = 5
        const val MIC = 6
        const val RADAR = 7
        const val BUMP = 8
        const val WALK = 9
        const val SHARE = 10
    }

    var tint: Int = Palette.TEXT
        set(value) {
            field = value
            invalidate()
        }
    private var active = false
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val f = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val r = RectF()

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        f.style = Paint.Style.FILL
    }

    fun setActive(a: Boolean) {
        if (a && !active) {
            scaleX = 0.6f
            scaleY = 0.6f
            animate().scaleX(1f).scaleY(1f).setDuration(380).setInterpolator(OvershootInterpolator(3f)).start()
        }
        active = a
        invalidate()
    }

    fun flash() {
        animate().cancel()
        rotation = -12f
        animate().rotation(0f).setDuration(420).setInterpolator(OvershootInterpolator(4f)).start()
    }

    private fun rr(l: Float, t: Float, rt: Float, b: Float, rad: Float, cv: Canvas) {
        r.set(l, t, rt, b)
        cv.drawRoundRect(r, rad, rad, p)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = min(width, height) / 24f
        if (s <= 0f) return
        p.color = tint
        f.color = tint
        p.strokeWidth = 1.8f
        if (active) p.setShadowLayer(3f, 0f, 0f, Palette.RED_LIGHT) else p.clearShadowLayer()
        canvas.save()
        canvas.translate((width - 24 * s) / 2f, (height - 24 * s) / 2f)
        canvas.scale(s, s)
        when (kind) {
            DRIVE -> {
                canvas.drawCircle(12f, 12f, 9f, p)
                canvas.drawCircle(12f, 12f, 2.4f, p)
                canvas.drawLine(3.3f, 10.8f, 9.7f, 11.6f, p)
                canvas.drawLine(14.3f, 11.6f, 20.7f, 10.8f, p)
                canvas.drawLine(12f, 14.4f, 12f, 21f, p)
            }
            CAMERA -> {
                rr(3f, 7f, 21f, 19f, 3f, canvas)
                canvas.drawCircle(12f, 13f, 3.6f, p)
                path.reset()
                path.moveTo(8f, 7f)
                path.lineTo(9.6f, 4.6f)
                path.lineTo(14.4f, 4.6f)
                path.lineTo(16f, 7f)
                canvas.drawPath(path, p)
                f.color = Palette.RED_LIGHT
                canvas.drawCircle(18f, 9.8f, 0.9f, f)
            }
            DVR -> {
                path.reset()
                path.moveTo(2.5f, 6f)
                path.lineTo(21.5f, 6f)
                path.lineTo(19f, 18.5f)
                path.lineTo(5f, 18.5f)
                path.close()
                canvas.drawPath(path, p)
                rr(9f, 6f, 15f, 10.8f, 1.2f, canvas)
                canvas.drawCircle(12f, 8.4f, 1.1f, p)
                f.color = Palette.RED_LIGHT
                canvas.drawCircle(17.6f, 9f, 1f, f)
            }
            PIN -> {
                path.reset()
                path.moveTo(12f, 21f)
                path.lineTo(7.03f, 13.35f)
                r.set(6f, 4f, 18f, 16f)
                path.arcTo(r, 146f, 248f, false)
                path.lineTo(12f, 21f)
                canvas.drawPath(path, p)
                canvas.drawCircle(12f, 10f, 2.2f, p)
            }
            FILM -> {
                rr(4f, 4.5f, 20f, 19.5f, 2.5f, canvas)
                path.reset()
                path.moveTo(10f, 8.8f)
                path.lineTo(15.6f, 12f)
                path.lineTo(10f, 15.2f)
                path.close()
                canvas.drawPath(path, f)
            }
            GEAR -> {
                canvas.drawCircle(12f, 12f, 3f, p)
                canvas.drawCircle(12f, 12f, 6.5f, p)
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    canvas.drawLine(
                        12f + 6.5f * cos(a).toFloat(), 12f + 6.5f * sin(a).toFloat(),
                        12f + 9.3f * cos(a).toFloat(), 12f + 9.3f * sin(a).toFloat(), p
                    )
                }
            }
            MIC -> {
                rr(9f, 3f, 15f, 14f, 3f, canvas)
                r.set(6f, 5.5f, 18f, 17f)
                canvas.drawArc(r, 0f, 180f, false, p)
                canvas.drawLine(12f, 17f, 12f, 21f, p)
                canvas.drawLine(9f, 21f, 15f, 21f, p)
            }
            RADAR -> {
                rr(3.5f, 6f, 14.5f, 12.5f, 1.5f, canvas)
                canvas.drawCircle(9f, 9.25f, 1.7f, p)
                canvas.drawLine(9f, 12.5f, 9f, 21f, p)
                canvas.drawLine(6f, 21f, 12f, 21f, p)
                r.set(13f, 5f, 19.5f, 13.5f)
                canvas.drawArc(r, -55f, 110f, false, p)
                r.set(14.5f, 2.5f, 23f, 16f)
                canvas.drawArc(r, -50f, 100f, false, p)
            }
            BUMP -> {
                path.reset()
                path.moveTo(2f, 18f)
                path.cubicTo(7f, 18f, 8f, 10f, 12f, 10f)
                path.cubicTo(16f, 10f, 17f, 18f, 22f, 18f)
                canvas.drawPath(path, p)
                canvas.drawLine(2f, 20.5f, 22f, 20.5f, p)
            }
            WALK -> {
                canvas.drawCircle(13f, 4.5f, 1.8f, p)
                path.reset()
                path.moveTo(9f, 21f)
                path.lineTo(11f, 15f)
                path.lineTo(12f, 9f)
                path.lineTo(15f, 21f)
                canvas.drawPath(path, p)
                canvas.drawLine(8f, 12f, 12f, 9f, p)
                canvas.drawLine(12f, 9f, 16f, 12.5f, p)
            }
            else -> {
                canvas.drawCircle(6f, 12f, 2.4f, p)
                canvas.drawCircle(18f, 6f, 2.4f, p)
                canvas.drawCircle(18f, 18f, 2.4f, p)
                canvas.drawLine(8.1f, 10.9f, 15.9f, 7.1f, p)
                canvas.drawLine(8.1f, 13.1f, 15.9f, 16.9f, p)
            }
        }
        canvas.restore()
    }
}
