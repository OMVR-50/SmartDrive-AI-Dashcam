package com.forthing.dashcam

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

object Anim {
    fun press(v: View) {
        v.animate().cancel()
        v.scaleX = 0.93f
        v.scaleY = 0.93f
        v.animate().scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(240)
            .setInterpolator(OvershootInterpolator(3f)).start()
    }

    fun pop(v: View) {
        v.animate().cancel()
        v.scaleX = 0.8f
        v.scaleY = 0.8f
        v.animate().scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(320)
            .setInterpolator(OvershootInterpolator(2.5f)).start()
    }

    fun enter(v: View) {
        v.alpha = 0f
        v.translationX = v.context.dpf(36f)
        v.animate().alpha(1f).translationX(0f).setStartDelay(0).setDuration(360)
            .setInterpolator(DecelerateInterpolator()).start()
    }

    fun stagger(group: ViewGroup) {
        for (i in 0 until group.childCount) {
            val ch = group.getChildAt(i)
            ch.alpha = 0f
            ch.translationY = ch.context.dpf(28f)
            ch.animate().alpha(1f).translationY(0f).setStartDelay(60L * i).setDuration(420)
                .setInterpolator(DecelerateInterpolator()).withEndAction { ch.animate().setStartDelay(0) }.start()
        }
    }

    fun pulse(v: View): ObjectAnimator {
        val a = ObjectAnimator.ofPropertyValuesHolder(
            v,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.05f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.05f)
        )
        a.duration = 650
        a.repeatCount = ValueAnimator.INFINITE
        a.repeatMode = ValueAnimator.REVERSE
        a.start()
        return a
    }

    fun blink(v: View): ObjectAnimator {
        val a = ObjectAnimator.ofFloat(v, View.ALPHA, 1f, 0.25f)
        a.duration = 600
        a.repeatCount = ValueAnimator.INFINITE
        a.repeatMode = ValueAnimator.REVERSE
        a.start()
        return a
    }

    fun scan(v: View, travel: Float): ObjectAnimator {
        val a = ObjectAnimator.ofFloat(v, View.TRANSLATION_Y, 0f, travel)
        a.duration = 2400
        a.repeatCount = ValueAnimator.INFINITE
        a.repeatMode = ValueAnimator.REVERSE
        a.interpolator = AccelerateDecelerateInterpolator()
        a.start()
        return a
    }

    /** Logo turns like a badge every few seconds. */
    fun badgeSpin(v: View): ValueAnimator {
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = 7000
        a.repeatCount = ValueAnimator.INFINITE
        a.interpolator = LinearInterpolator()
        a.addUpdateListener { an ->
            val f = an.animatedValue as Float
            v.rotationY = if (f < 0.12f) (f / 0.12f) * 360f else 0f
        }
        a.start()
        return a
    }

    fun flash(root: FrameLayout, color: Int) {
        val ov = View(root.context)
        ov.setBackgroundColor(color)
        ov.alpha = 0.55f
        root.addView(ov, FrameLayout.LayoutParams(MATCH, MATCH))
        ov.animate().alpha(0f).setDuration(900).withEndAction { root.removeView(ov) }.start()
    }

    /** Startup animation: logo flips in, red ring shock-wave, title, loading bar. */
    fun splash(root: FrameLayout, onDone: () -> Unit) {
        val c = root.context
        val ov = FrameLayout(c)
        ov.setBackgroundColor(Palette.BG)
        ov.isClickable = true

        val ring = View(c)
        val ringBg = GradientDrawable()
        ringBg.shape = GradientDrawable.OVAL
        ringBg.setStroke(c.dp(3), Palette.RED)
        ring.background = ringBg
        ring.alpha = 0f
        ring.scaleX = 0.4f
        ring.scaleY = 0.4f
        ov.addView(ring, FrameLayout.LayoutParams(c.dp(170), c.dp(170), Gravity.CENTER).apply { bottomMargin = c.dp(60) })

        val logo = ImageView(c)
        logo.setImageResource(R.drawable.forthing_logo)
        logo.alpha = 0f
        logo.scaleX = 0.3f
        logo.scaleY = 0.3f
        logo.rotationY = 90f
        ov.addView(logo, FrameLayout.LayoutParams(c.dp(130), c.dp(130), Gravity.CENTER).apply { bottomMargin = c.dp(60) })

        val title = TextView(c)
        title.text = "FORTHING DASH-CAM"
        title.setTextColor(Palette.TEXT)
        title.textSize = 22f
        title.typeface = Typeface.DEFAULT_BOLD
        title.letterSpacing = 0.18f
        title.alpha = 0f
        title.translationY = c.dpf(20f)
        ov.addView(title, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER).apply { topMargin = c.dp(110) })

        val sub = TextView(c)
        sub.text = "Developed by Omar Montaser Omara"
        sub.setTextColor(Palette.MUTED)
        sub.textSize = 12f
        sub.alpha = 0f
        ov.addView(sub, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER).apply { topMargin = c.dp(160) })

        val bar = View(c)
        bar.setBackgroundColor(Palette.RED)
        bar.pivotX = 0f
        bar.scaleX = 0f
        ov.addView(bar, FrameLayout.LayoutParams(c.dp(170), c.dp(3), Gravity.CENTER).apply { topMargin = c.dp(200) })

        root.addView(ov, FrameLayout.LayoutParams(MATCH, MATCH))

        logo.animate().alpha(1f).scaleX(1f).scaleY(1f).rotationY(0f).setDuration(950)
            .setInterpolator(OvershootInterpolator(1.3f)).start()
        ring.animate().alpha(1f).scaleX(1.7f).scaleY(1.7f).setStartDelay(350).setDuration(900)
            .withEndAction { ring.animate().alpha(0f).setStartDelay(0).setDuration(300).start() }.start()
        title.animate().alpha(1f).translationY(0f).setStartDelay(650).setDuration(500).start()
        sub.animate().alpha(1f).setStartDelay(900).setDuration(500).start()
        bar.animate().scaleX(1f).setStartDelay(700).setDuration(1200)
            .setInterpolator(AccelerateDecelerateInterpolator()).start()

        ov.postDelayed({
            ov.animate().alpha(0f).scaleX(1.08f).scaleY(1.08f).setStartDelay(0).setDuration(450)
                .withEndAction {
                    root.removeView(ov)
                    onDone()
                }.start()
        }, 2400)
    }
}

/** Animated car speedometer (km/h) with startup needle sweep. */
class SpeedometerView(c: Context) : View(c) {
    private var shown = 0f
    private var animator: ValueAnimator? = null
    private val maxSpeed = 220f
    private val arcBg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arcFg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG)
    private val needle = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hub = Paint(Paint.ANTI_ALIAS_FLAG)
    private val big = Paint(Paint.ANTI_ALIAS_FLAG)
    private val small = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG)
    private val oval = RectF()

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        arcBg.style = Paint.Style.STROKE
        arcBg.strokeCap = Paint.Cap.ROUND
        arcBg.color = Color.parseColor("#26262C")
        arcFg.style = Paint.Style.STROKE
        arcFg.strokeCap = Paint.Cap.ROUND
        arcFg.color = Palette.RED
        arcFg.setShadowLayer(c.dpf(10f), 0f, 0f, Palette.RED)
        tick.strokeWidth = c.dpf(2f)
        needle.color = Palette.RED_LIGHT
        needle.strokeWidth = c.dpf(4f)
        needle.strokeCap = Paint.Cap.ROUND
        needle.setShadowLayer(c.dpf(8f), 0f, 0f, Palette.RED)
        hub.color = Palette.TEXT
        big.color = Palette.TEXT
        big.textAlign = Paint.Align.CENTER
        big.typeface = Typeface.DEFAULT_BOLD
        small.color = Palette.MUTED
        small.textAlign = Paint.Align.CENTER
        label.color = Palette.MUTED
        label.textAlign = Paint.Align.CENTER
    }

    fun setSpeed(v: Float, animate: Boolean = true) {
        val target = v.coerceIn(0f, maxSpeed)
        animator?.cancel()
        if (!animate) {
            shown = target
            invalidate()
            return
        }
        val a = ValueAnimator.ofFloat(shown, target)
        a.duration = 600
        a.interpolator = DecelerateInterpolator()
        a.addUpdateListener { an ->
            shown = an.animatedValue as Float
            invalidate()
        }
        a.start()
        animator = a
    }

    fun startupSweep() {
        animator?.cancel()
        val end = shown
        val a = ValueAnimator.ofFloat(0f, maxSpeed, end)
        a.duration = 1900
        a.startDelay = 250
        a.interpolator = AccelerateDecelerateInterpolator()
        a.addUpdateListener { an ->
            shown = an.animatedValue as Float
            invalidate()
        }
        a.start()
        animator = a
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h * 0.54f
        val r = min(w * 0.40f, h * 0.44f)
        val stroke = r * 0.10f
        arcBg.strokeWidth = stroke
        arcFg.strokeWidth = stroke
        oval.set(cx - r, cy - r, cx + r, cy + r)
        val start = 150f
        val sweep = 240f
        canvas.drawArc(oval, start, sweep, false, arcBg)
        val frac = shown / maxSpeed
        if (frac > 0.002f) canvas.drawArc(oval, start, sweep * frac, false, arcFg)

        label.textSize = r * 0.11f
        for (i in 0..22) {
            val a = Math.toRadians((start + sweep * i / 22f).toDouble())
            val major = i % 2 == 0
            val r1 = r - stroke * 1.2f
            val r2 = r1 - if (major) stroke * 0.9f else stroke * 0.45f
            tick.color = if (i / 22f <= frac) Palette.RED_LIGHT else Palette.MUTED
            canvas.drawLine(
                cx + r1 * cos(a).toFloat(), cy + r1 * sin(a).toFloat(),
                cx + r2 * cos(a).toFloat(), cy + r2 * sin(a).toFloat(), tick
            )
            if (i % 4 == 0) {
                val r3 = r2 - stroke * 1.3f
                canvas.drawText(
                    "${(maxSpeed * i / 22f).toInt()}",
                    cx + r3 * cos(a).toFloat(), cy + r3 * sin(a).toFloat() + label.textSize / 3f, label
                )
            }
        }
        val na = Math.toRadians((start + sweep * frac).toDouble())
        val nl = r - stroke * 1.7f
        canvas.drawLine(cx, cy, cx + nl * cos(na).toFloat(), cy + nl * sin(na).toFloat(), needle)
        canvas.drawCircle(cx, cy, stroke * 0.6f, hub)
        big.textSize = r * 0.42f
        small.textSize = r * 0.12f
        canvas.drawText("${shown.toInt()}", cx, cy + r * 0.62f, big)
        canvas.drawText("km/h", cx, cy + r * 0.62f + small.textSize * 1.5f, small)
    }
}

/** Endless animated road with moving lane lines and the rear of a car with glowing tail-lights. */
class RoadView(c: Context) : View(c) {
    private var offset = 0f
    private var glow = 0f
    private val road = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG)
    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glass = Paint(Paint.ANTI_ALIAS_FLAG)
    private val light = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()
    private val anim = ValueAnimator.ofFloat(0f, 1f)

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        edge.color = Palette.RED
        edge.strokeWidth = c.dpf(2f)
        edge.setShadowLayer(c.dpf(6f), 0f, 0f, Palette.RED)
        dash.color = Color.argb(220, 245, 242, 242)
        body.color = Color.parseColor("#2A2A31")
        glass.color = Color.parseColor("#0E0E12")
        light.color = Palette.RED_LIGHT
        anim.duration = 800
        anim.repeatCount = ValueAnimator.INFINITE
        anim.interpolator = LinearInterpolator()
        anim.addUpdateListener { an ->
            offset = an.animatedValue as Float
            glow = (sin(offset * Math.PI * 2).toFloat() + 1f) / 2f
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        anim.start()
    }

    override fun onDetachedFromWindow() {
        anim.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        road.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), Color.parseColor("#0B0B0E"), Color.parseColor("#232329"), Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val topW = w * 0.10f
        val botW = w * 0.95f
        path.reset()
        path.moveTo(w / 2 - topW / 2, 0f)
        path.lineTo(w / 2 + topW / 2, 0f)
        path.lineTo(w / 2 + botW / 2, h)
        path.lineTo(w / 2 - botW / 2, h)
        path.close()
        canvas.drawPath(path, road)
        canvas.drawLine(w / 2 - topW / 2, 0f, w / 2 - botW / 2, h, edge)
        canvas.drawLine(w / 2 + topW / 2, 0f, w / 2 + botW / 2, h, edge)
        for (k in 0 until 6) {
            val t0 = (k + offset) / 6f
            val t1 = min(1f, t0 + 0.07f)
            val y0 = h * t0 * t0
            val y1 = h * t1 * t1
            val half = (topW + (botW - topW) * t0) * 0.012f + 1.5f
            canvas.drawRect(w / 2 - half, y0, w / 2 + half, y1, dash)
        }
        // car (rear view)
        val cw = min(w * 0.30f, h * 1.1f)
        val ch = cw * 0.42f
        val left = w / 2 - cw / 2
        val top = h - ch - h * 0.06f
        rect.set(left + cw * 0.15f, top - ch * 0.45f, left + cw * 0.85f, top + ch * 0.2f)
        canvas.drawRoundRect(rect, ch * 0.25f, ch * 0.25f, body)
        rect.set(left + cw * 0.22f, top - ch * 0.35f, left + cw * 0.78f, top + ch * 0.05f)
        canvas.drawRoundRect(rect, ch * 0.15f, ch * 0.15f, glass)
        rect.set(left, top, left + cw, top + ch)
        canvas.drawRoundRect(rect, ch * 0.3f, ch * 0.3f, body)
        light.alpha = (140 + 115 * glow).toInt()
        light.setShadowLayer(context.dpf(6f + 8f * glow), 0f, 0f, Palette.RED)
        rect.set(left + cw * 0.04f, top + ch * 0.25f, left + cw * 0.30f, top + ch * 0.45f)
        canvas.drawRoundRect(rect, 6f, 6f, light)
        rect.set(left + cw * 0.70f, top + ch * 0.25f, left + cw * 0.96f, top + ch * 0.45f)
        canvas.drawRoundRect(rect, 6f, 6f, light)
        rect.set(left + cw * 0.30f, top + ch * 0.30f, left + cw * 0.70f, top + ch * 0.38f)
        canvas.drawRoundRect(rect, 4f, 4f, light)
    }
}
