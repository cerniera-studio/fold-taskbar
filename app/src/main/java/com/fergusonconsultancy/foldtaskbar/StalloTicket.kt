package com.fergusonconsultancy.foldtaskbar

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import com.cerniera.kit.Kit

/**
 * Stallo's ticket (21 Dec 2026). The bar has just been moved, collapsed or set to show another
 * way while an app is in front: beside it, a small plaque in the bar's own finish (its material
 * too, for Rosso, Carbonio and Smoked glass) offers to keep that for the app alone.
 *
 * Every part does a job: the app's own icon says which app the seat is kept for, the words say
 * what a tap does, and a champagne hairline along the foot drains away while the offer lasts,
 * so it is plain the plaque will go by itself and nothing need be done. Tapped, the icon gains a
 * seal, the words say it is kept, and the plaque leaves towards the bar.
 */
@SuppressLint("ViewConstructor")
class StalloTicket(context: Context, private val finish: Finish, private val icon: Drawable?, label: String,
                   private val onKeep: () -> Unit) : View(context) {

    private val d = context.resources.displayMetrics.density
    private val face = faceFor(finish, 0xFF101010.toInt(), light = false)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = face.fill or 0xFF000000.toInt() }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = maxOf(1f, d); color = face.edge }
    private val ink = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = face.ink; textSize = 14.5f * d; typeface = Kit.sans(context, 500); letterSpacing = 0.01f }
    private val drain = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Kit.Fixed.CHAMPAGNE; strokeWidth = maxOf(1f, 1.25f * d); strokeCap = Paint.Cap.ROUND }
    private val seal = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Kit.Fixed.CHAMPAGNE }
    private val tickPen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f * d; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = 0xFF1A1612.toInt() }
    private val under = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = face.fill or 0xFF000000.toInt() }
    private val material = Laccatura(context)
    private val clip = Path()
    private val box = RectF()

    private val offerText = "Only in $label"
    private val keptText = "Kept for $label"
    private var text = offerText
    private var left = 1f
    private var kept = 0f
    private var timer: ValueAnimator? = null

    private val padX = 14f * d
    private val iconSize = 22f * d
    private val gap = 10f * d
    private val h = 44f * d
    /** The longest a name may run before it is shortened, so the plaque stays a plaque. */
    private val maxText = 220f * d

    init {
        contentDescription = offerText
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        elevation = 6f * d
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val t = minOf(maxText, maxOf(ink.measureText(offerText), ink.measureText(keptText)))
        setMeasuredDimension((padX * 2 + iconSize + gap + t + 2 * d).toInt(), h.toInt())
    }

    /** Starts (or restarts, after a further change) the offer's [ms] of life; [lapse] when it runs out. */
    fun run(ms: Long, lapse: () -> Unit) {
        timer?.removeAllListeners(); timer?.cancel()
        left = 1f; invalidate()
        timer = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = ms
            interpolator = null
            addUpdateListener { left = it.animatedValue as Float; invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                var cancelled = false
                override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
                override fun onAnimationEnd(animation: android.animation.Animator) { if (!cancelled) lapse() }
            })
            start()
        }
    }

    fun stop() { timer?.removeAllListeners(); timer?.cancel(); timer = null }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { if (kept > 0f) return false; animate().scaleX(0.97f).scaleY(0.97f).setDuration(80).start() }
            MotionEvent.ACTION_UP -> { animate().scaleX(1f).scaleY(1f).setDuration(120).start(); performClick() }
            MotionEvent.ACTION_CANCEL -> animate().scaleX(1f).scaleY(1f).setDuration(120).start()
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        if (kept > 0f) return true
        stop(); tick(); onKeep()
        text = keptText; contentDescription = keptText
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260; interpolator = Curves.OPEN
            addUpdateListener { kept = it.animatedValue as Float; invalidate() }
            start()
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        val inset = 0.5f * d
        box.set(inset, inset, width - inset, height - inset)
        val r = box.height() / 2f
        c.drawRoundRect(box, r, r, fill)
        if (Laccatura.paints(finish)) material.paint(c, box, r, false, finish, light = false)
        c.drawRoundRect(box, r, r, edge)

        // The app's own icon, the seat's owner; once kept, a champagne seal over its corner
        val ix = padX; val iy = (height - iconSize) / 2f
        icon?.let { it.setBounds(ix.toInt(), iy.toInt(), (ix + iconSize).toInt(), (iy + iconSize).toInt()); it.draw(c) }
        if (kept > 0f) {
            val sr = 6.5f * d * kept
            val sx = ix + iconSize - 1f * d; val sy = iy + iconSize - 1f * d
            c.drawCircle(sx, sy, sr + 1.2f * d * kept, under)
            c.drawCircle(sx, sy, sr, seal)
            if (kept > 0.5f) {
                val k = (kept - 0.5f) * 2f
                val t = Path().apply {
                    moveTo(sx - 2.8f * d, sy + 0.1f * d)
                    lineTo(sx - 0.8f * d, sy + 2.1f * d)
                    lineTo(sx - 0.8f * d + 3.8f * d * k, sy + 2.1f * d - 4.2f * d * k)
                }
                c.drawPath(t, tickPen)
            }
        }

        val tx = ix + iconSize + gap
        val shown = TextUtils.ellipsize(text, ink, maxText, TextUtils.TruncateAt.END).toString()
        val fm = ink.fontMetrics
        c.drawText(shown, tx, height / 2f - (fm.ascent + fm.descent) / 2f, ink)

        // The offer's life, draining from the right along the foot, inside the plaque's curve
        if (kept == 0f && left > 0f) {
            val y = box.bottom - 3.5f * d
            val x0 = box.left + r * 0.9f; val x1 = box.right - r * 0.9f
            val x = x0 + (x1 - x0) * left
            drain.shader = LinearGradient(x0, 0f, x1, 0f, (Kit.Fixed.CHAMPAGNE and 0x00FFFFFF) or 0x33000000, Kit.Fixed.CHAMPAGNE or 0xFF000000.toInt(), Shader.TileMode.CLAMP)
            c.drawLine(x0, y, x, y, drain)
        }
    }

    companion object {
        /** How long the offer stands: long enough to read and reach, short enough to leave no clutter. */
        const val OFFER_MS = 6000L
        const val KEPT_MS = 1100L
    }
}
