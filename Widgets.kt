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
import kotlin.math.max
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

    fun slideDown(v: View) {
        v.alpha = 0f
        v.translationY = -v.context.dpf(24f)
        v.animate().alpha(1f).translationY(0f).setStartDelay(0).setDuration(380)
            .setInterpolator(OvershootInterpolator(1.6f)).start()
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

    /** Expanding ring that fades out – used behind the mic and the live badge. */
    fun ripple(v: View): ObjectAnimator {
        val a = ObjectAnimator.ofPropertyValuesHolder(
            v,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.9f, 1.55f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.9f, 1.55f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 0.8f, 0f)
        )
        a.duration = 1700
        a.repeatCount = ValueAnimator.INFINITE
        a.repeatMode = ValueAnimator.RESTART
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
        ov.alpha = 0.5f
        root.addView(ov, FrameLayout.LayoutParams(MATCH, MATCH))
        ov.animate().alpha(0f).setDuration(900).withEndAction { root.removeView(ov) }.start()
    }

    /** Startup: Forthing shield flips in, red shock-wave, headlight sweep, title and loading bar. */
    fun splash(root: FrameLayout, onDone: () -> Unit) {
        val c = root.context
        val ov = FrameLayout(c)
        ov.setBackgroundColor(Palette.BG)
        ov.isClickable = true

        val beam = View(c)
        beam.background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Color.TRANSPARENT, Color.argb(90, 225, 6, 0), Color.TRANSPARENT)
        )
        beam.rotation = 20f
        beam.translationX = -c.dpf(420f)
        ov.addView(beam, FrameLayout.LayoutParams(c.dp(160), MATCH, Gravity.CENTER))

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

        beam.animate().translationX(c.dpf(420f)).setDuration(1300).setStartDelay(150)
            .setInterpolator(AccelerateDecelerateInterpolator()).start()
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

/** Animated car speedometer (km/h) with startup needle sweep and over-speed warning glow. */
class SpeedometerView(c: Context) : View(c) {
    private var shown = 0f
    private var animator: ValueAnimator? = null
    private val maxSpeed = 220f
    private var warn = false
    private var limit: Int? = null
    private val arcBg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arcFg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG)
    private val needle = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hub = Paint(Paint.ANTI_ALIAS_FLAG)
    private val big = Paint(Paint.ANTI_ALIAS_FLAG)
    private val small = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG)
    private val limitPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val oval = RectF()

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        arcBg.style = Paint.Style.STROKE
        arcBg.strokeCap = Paint.Cap.ROUND
        arcBg.color = Color.parseColor("#26262C")
        arcFg.style = Paint.Style.STROKE
        arcFg.strokeCap = Paint.Cap.ROUND
        tick.strokeWidth = c.dpf(2f)
        needle.strokeWidth = c.dpf(4f)
        needle.strokeCap = Paint.Cap.ROUND
        hub.color = Palette.TEXT
        big.color = Palette.TEXT
        big.textAlign = Paint.Align.CENTER
        big.typeface = Typeface.DEFAULT_BOLD
        small.color = Palette.MUTED
        small.textAlign = Paint.Align.CENTER
        label.color = Palette.MUTED
        label.textAlign = Paint.Align.CENTER
        limitPaint.textAlign = Paint.Align.CENTER
        limitPaint.typeface = Typeface.DEFAULT_BOLD
    }

    fun setWarning(over: Boolean, speedLimit: Int?) {
        if (warn != over || limit != speedLimit) {
            warn = over
            limit = speedLimit
            invalidate()
        }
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
        val main = if (warn) Palette.AMBER else Palette.RED
        arcFg.color = main
        arcFg.setShadowLayer(context.dpf(if (warn) 16f else 10f), 0f, 0f, main)
        needle.color = if (warn) Palette.AMBER else Palette.RED_LIGHT
        needle.setShadowLayer(context.dpf(8f), 0f, 0f, main)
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
            tick.color = if (i / 22f <= frac) main else Palette.MUTED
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
        val lim = limit
        if (lim != null) {
            // speed-limit mark on the dial
            val la = Math.toRadians((start + sweep * (lim / maxSpeed).coerceIn(0f, 1f)).toDouble())
            tick.color = Palette.AMBER
            canvas.drawLine(
                cx + (r + stroke) * cos(la).toFloat(), cy + (r + stroke) * sin(la).toFloat(),
                cx + (r - stroke) * cos(la).toFloat(), cy + (r - stroke) * sin(la).toFloat(), tick
            )
            limitPaint.textSize = r * 0.13f
            limitPaint.color = Palette.AMBER
            canvas.drawText("LIMIT $lim", cx, cy - r * 0.28f, limitPaint)
        }
        val na = Math.toRadians((start + sweep * frac).toDouble())
        val nl = r - stroke * 1.7f
        canvas.drawLine(cx, cy, cx + nl * cos(na).toFloat(), cy + nl * sin(na).toFloat(), needle)
        canvas.drawCircle(cx, cy, stroke * 0.6f, hub)
        big.textSize = r * 0.42f
        big.color = if (warn) Palette.AMBER else Palette.TEXT
        small.textSize = r * 0.12f
        canvas.drawText("${shown.toInt()}", cx, cy + r * 0.62f, big)
        canvas.drawText("km/h", cx, cy + r * 0.62f + small.textSize * 1.5f, small)
    }
}

/**
 * Forthing road scene: lane lines move with real GPS speed, the car's brake lights glow when slowing,
 * and radars / speed bumps appear on the road and come closer as you approach them.
 */
class RoadView(c: Context) : View(c) {
    private var offset = 0f
    private var glow = 0f
    private var lastNs = 0L
    private var speedKmh = 0f
    private var brake = 0f
    private var sway = 0f
    private var hazardType: String? = null
    private var hazardDist = 0f
    private var hazardRange = 700f
    private var hazardShown = 0f
    private var hazardPulse = 0f
    private val road = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG)
    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glass = Paint(Paint.ANTI_ALIAS_FLAG)
    private val light = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sign = Paint(Paint.ANTI_ALIAS_FLAG)
    private val signStroke = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG)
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
        signStroke.style = Paint.Style.STROKE
        signStroke.strokeWidth = c.dpf(2f)
        signStroke.color = Color.WHITE
        txt.color = Color.WHITE
        txt.textAlign = Paint.Align.CENTER
        txt.typeface = Typeface.DEFAULT_BOLD
        anim.duration = 1000
        anim.repeatCount = ValueAnimator.INFINITE
        anim.interpolator = LinearInterpolator()
        anim.addUpdateListener { tickFrame() }
    }

    fun setSpeed(kmh: Float) {
        if (kmh < speedKmh - 2.5f) brake = 1f
        speedKmh = kmh.coerceAtLeast(0f)
    }

    /** type: "camera", "mobile", "bump" or null to clear. */
    fun setHazard(type: String?, distance: Float, range: Float) {
        if (type == null) {
            hazardType = null
            return
        }
        if (hazardType == null) hazardShown = 0f
        hazardType = type
        hazardDist = distance
        hazardRange = max(range, 100f)
    }

    private fun tickFrame() {
        val now = System.nanoTime()
        val dt = if (lastNs == 0L) 0f else ((now - lastNs) / 1_000_000_000f).coerceAtMost(0.1f)
        lastNs = now
        offset = (offset + dt * (0.18f + speedKmh / 55f)) % 1f
        glow = (glow + dt * 1.2f) % 1f
        brake = max(0f, brake - dt * 0.7f)
        sway += dt * 0.6f
        hazardPulse = (hazardPulse + dt * 1.8f) % 1f
        if (hazardType != null) hazardShown = min(1f, hazardShown + dt * 2.5f) else hazardShown = 0f
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastNs = 0L
        anim.start()
    }

    override fun onDetachedFromWindow() {
        anim.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        road.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), Color.parseColor("#0B0B0E"), Color.parseColor("#26262C"), Shader.TileMode.CLAMP)
    }

    private fun halfWidthAt(y: Float, h: Float, topW: Float, botW: Float): Float = (topW + (botW - topW) * (y / h)) / 2f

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

        // hazard on the road – moves from the horizon towards the car as the distance shrinks
        val type = hazardType
        if (type != null) {
            val t = (1f - hazardDist / hazardRange).coerceIn(0f, 1f)
            val y = h * (0.06f + 0.50f * t * t)
            val scale = 0.45f + 0.9f * t
            val pulse = 0.5f + 0.5f * sin(hazardPulse * Math.PI * 2).toFloat()
            val alpha = (255 * hazardShown).toInt()
            if (type == "bump") {
                val hw = halfWidthAt(y, h, topW, botW)
                sign.color = Palette.AMBER
                sign.alpha = alpha
                sign.setShadowLayer(context.dpf(6f + 6f * pulse), 0f, 0f, Palette.AMBER)
                val th = context.dpf(5f) * scale
                rect.set(w / 2 - hw * 0.92f, y - th, w / 2 + hw * 0.92f, y + th)
                canvas.drawRoundRect(rect, th, th, sign)
                sign.color = Color.BLACK
                sign.alpha = alpha
                sign.clearShadowLayer()
                var x = w / 2 - hw * 0.85f
                while (x < w / 2 + hw * 0.85f) {
                    canvas.drawRect(x, y - th * 0.6f, x + th * 1.2f, y + th * 0.6f, sign)
                    x += th * 3f
                }
            } else {
                val hw = halfWidthAt(y, h, topW, botW)
                val px = w / 2 + hw + context.dpf(10f) * scale
                val pole = context.dpf(26f) * scale
                signStroke.alpha = alpha
                canvas.drawLine(px, y, px, y - pole, signStroke)
                val bw = context.dpf(20f) * scale
                val bh = context.dpf(13f) * scale
                val col = if (type == "mobile") Palette.AMBER else Palette.RED
                sign.color = col
                sign.alpha = alpha
                sign.setShadowLayer(context.dpf(6f + 10f * pulse), 0f, 0f, col)
                rect.set(px - bw / 2, y - pole - bh, px + bw / 2, y - pole)
                canvas.drawRoundRect(rect, bh * 0.25f, bh * 0.25f, sign)
                sign.clearShadowLayer()
                sign.color = Color.WHITE
                sign.alpha = (alpha * (0.5f + 0.5f * pulse)).toInt()
                canvas.drawCircle(px, y - pole - bh / 2, bh * 0.28f, sign)
            }
            txt.textSize = context.dpf(10f) + context.dpf(4f) * t
            txt.alpha = alpha
            val label = if (hazardDist >= 1000f) String.format(java.util.Locale.US, "%.1f km", hazardDist / 1000f) else "${hazardDist.toInt()} m"
            canvas.drawText(label, w / 2, y - context.dpf(10f) * scale - context.dpf(4f), txt)
        }

        // Forthing (rear view) with lane sway and brake lights
        val cw = min(w * 0.30f, h * 0.9f)
        val ch = cw * 0.42f
        val swayX = sin(sway.toDouble()).toFloat() * context.dpf(4f) * min(1f, speedKmh / 40f)
        val left = w / 2 - cw / 2 + swayX
        val top = h - ch - h * 0.06f
        rect.set(left + cw * 0.15f, top - ch * 0.45f, left + cw * 0.85f, top + ch * 0.2f)
        canvas.drawRoundRect(rect, ch * 0.25f, ch * 0.25f, body)
        rect.set(left + cw * 0.22f, top - ch * 0.35f, left + cw * 0.78f, top + ch * 0.05f)
        canvas.drawRoundRect(rect, ch * 0.15f, ch * 0.15f, glass)
        rect.set(left, top, left + cw, top + ch)
        canvas.drawRoundRect(rect, ch * 0.3f, ch * 0.3f, body)
        val idle = (sin(glow * Math.PI * 2).toFloat() + 1f) / 2f
        val bright = max(idle * 0.35f, brake)
        light.alpha = (140 + 115 * bright).toInt()
        light.setShadowLayer(context.dpf(5f + 14f * bright), 0f, 0f, Palette.RED)
        rect.set(left + cw * 0.04f, top + ch * 0.25f, left + cw * 0.30f, top + ch * 0.45f)
        canvas.drawRoundRect(rect, 6f, 6f, light)
        rect.set(left + cw * 0.70f, top + ch * 0.25f, left + cw * 0.96f, top + ch * 0.45f)
        canvas.drawRoundRect(rect, 6f, 6f, light)
        rect.set(left + cw * 0.30f, top + ch * 0.30f, left + cw * 0.70f, top + ch * 0.38f)
        canvas.drawRoundRect(rect, 4f, 4f, light)
    }
}
