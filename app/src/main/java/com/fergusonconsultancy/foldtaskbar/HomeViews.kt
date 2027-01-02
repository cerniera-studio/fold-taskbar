package com.fergusonconsultancy.foldtaskbar

import android.annotation.SuppressLint
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.cerniera.kit.Kit
import com.cerniera.kit.withAlpha
import kotlin.math.abs
import kotlin.math.hypot

/** Atrio's own small parts (Job 52): an app's icon, the grid they stand in, a widget's place, the cover's dock, the undo plaque. */

/** An app: its icon from his pack, its name beneath, and a lamp while something waits in it. */
@SuppressLint("ViewConstructor", "AppCompatCustomView")
class AppIcon(context: Context, val app: AppEntry, icon: Drawable?, sizeDp: Int, ink: Int, named: Boolean = true) : TextView(context) {
    private val size = context.dp(sizeDp)
    private val lamp = Paint(Paint.ANTI_ALIAS_FLAG)
    var waiting = false; set(v) { if (field != v) { field = v; contentDescription = if (v) "${app.label}, something waiting" else app.label; invalidate() } }

    init {
        contentDescription = app.label
        gravity = Gravity.CENTER_HORIZONTAL
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        textSize = 13.5f; typeface = Kit.sans(context, 450); setTextColor(ink)
        // Read over whatever wallpaper he has: a soft edge in the tone opposite the letters
        setShadowLayer(context.dp(3).toFloat(), 0f, context.dp(0.5f).toFloat(), if (light(ink)) 0xCC0A0E0C.toInt() else 0x99FFFFFF.toInt())
        icon?.setBounds(0, 0, size, size)
        setCompoundDrawables(null, icon, null, null)
        if (named) { text = app.label; compoundDrawablePadding = context.dp(6) }
        isClickable = true; isFocusable = true
        includeFontPadding = false
    }

    /** Without a name, as tall as its picture: no empty line kept beneath, which set it above the middle of its dock. */
    override fun onMeasure(w: Int, h: Int) { super.onMeasure(w, h); if (text.isNullOrEmpty()) setMeasuredDimension(measuredWidth, size + paddingTop + paddingBottom) }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        animate().scaleX(if (isPressed) 0.92f else 1f).scaleY(if (isPressed) 0.92f else 1f).setDuration(if (isPressed) 90 else 220).start()
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        if (!waiting) return
        val d = resources.displayMetrics.density; val x = width / 2f + size / 2f - 4 * d; val y = paddingTop + 5 * d
        lamp.color = 0xFF10150F.toInt(); c.drawCircle(x, y, 7.5f * d, lamp); lamp.color = Kit.Fixed.ROSSO; c.drawCircle(x, y, 5.5f * d, lamp)
    }
    companion object { fun light(ink: Int) = (ink shr 16 and 255) * 0.3f + (ink shr 8 and 255) * 0.59f + (ink and 255) * 0.11f > 128 }
}

/** A plain grid. With [rows] set it spreads them over the height it is given; otherwise each is as tall as its tallest. */
class Cells(context: Context, var cols: Int, var rows: Int = 0) : ViewGroup(context) {
    private val gap = context.dp(12)
    /** The next layout slides each child from where it stood. */
    var slide = false
    val cellH get() = if (rows > 0) height / rows else (getChildAt(0)?.height ?: 1)
    init { clipChildren = false; clipToPadding = false }

    private fun seen() = (0 until childCount).map { getChildAt(it) }.filter { it.visibility != GONE }

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w); val cw = MeasureSpec.makeMeasureSpec(width / cols, MeasureSpec.EXACTLY)
        val kids = seen(); var tall = 0
        kids.chunked(cols).forEachIndexed { i, row ->
            row.forEach { it.measure(cw, if (rows > 0) MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(h) / rows, MeasureSpec.AT_MOST) else 0) }
            tall += (if (i > 0) gap else 0) + row.maxOf { it.measuredHeight }
        }
        setMeasuredDimension(width, if (rows > 0) MeasureSpec.getSize(h) else tall)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val cw = (r - l) / cols; var y = 0; val sliding = slide; slide = false
        seen().chunked(cols).forEach { row ->
            val rh = if (rows > 0) (b - t) / rows else row.maxOf { it.measuredHeight }
            row.forEachIndexed { i, v ->
                val x = i * cw; val top = y + if (rows > 0) (rh - v.measuredHeight) / 2 else 0
                val dx = v.left - x; val dy = v.top - top; val had = v.width > 0
                v.layout(x, top, x + cw, top + v.measuredHeight)
                if (sliding && had && (dx != 0 || dy != 0)) {
                    v.translationX += dx; v.translationY += dy
                    v.animate().translationX(0f).translationY(0f).setDuration(Kit.SETTLE).setInterpolator(Kit.ease).start()
                }
            }
            y += rh + if (rows > 0) 0 else gap
        }
    }
}

/** A widget that can be held: a long press anywhere on it, its own buttons included, lifts it. */
@SuppressLint("ViewConstructor")
class HomeWidget(context: Context) : AppWidgetHostView(context) {
    var onHold: ((HomeWidget) -> Unit)? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var x0 = 0f; private var y0 = 0f; private var fired = false
    private val long = Runnable { fired = true; onHold?.invoke(this) }

    override fun setAppWidget(id: Int, info: AppWidgetProviderInfo?) { super.setAppWidget(id, info); setPadding(0, 0, 0, 0) }

    private fun follow(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { fired = false; x0 = e.x; y0 = e.y; removeCallbacks(long); postDelayed(long, HOLD_MS) }
            MotionEvent.ACTION_MOVE -> if (hypot(e.x - x0, e.y - y0) > slop) removeCallbacks(long)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> removeCallbacks(long)
        }
    }
    override fun onInterceptTouchEvent(e: MotionEvent): Boolean { follow(e); return fired }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked != MotionEvent.ACTION_DOWN) follow(e); return true }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(long) }

    companion object { const val HOLD_MS = 420L }
}

class HomeHost(context: Context) : AppWidgetHost(context, ID) {
    override fun onCreateView(context: Context, id: Int, info: AppWidgetProviderInfo?): AppWidgetHostView = HomeWidget(context)
    companion object { const val ID = 1052 }
}

/** Where a widget stands. Empty, it says what it is for. */
@SuppressLint("ViewConstructor")
class Place(context: Context, val slot: HomeRules.Slot, private val add: () -> Unit) : FrameLayout(context) {
    private val empty = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        background = glass(context, 26f)
        setPadding(context.dp(10), context.dp(6), context.dp(10), context.dp(6))
        isClickable = true; isFocusable = true
        setOnClickListener { it.tick(); add() }
    }
    private val title = TextView(context).apply { typeface = Kit.display(context); textSize = 27f; setTextColor(Kit.Fixed.IVORY); gravity = Gravity.CENTER }
    private val words = TextView(context).apply { typeface = Kit.sans(context, 450); textSize = 15f; setTextColor(Kit.Fixed.CHAMPAGNE); gravity = Gravity.CENTER }
    var widget: HomeWidget? = null; private set

    init { empty.addView(title); empty.addView(words); addView(empty, LayoutParams(-1, -1)) }

    fun say(big: String?, small: String) { title.text = big; title.visibility = if (big == null) GONE else VISIBLE; words.text = small; empty.contentDescription = listOfNotNull(big, small).joinToString(". ") }

    fun hold(v: HomeWidget?) {
        if (widget === v && (v == null || v.parent === this)) { empty.visibility = if (v == null) VISIBLE else GONE; return }
        widget?.let { if (it.parent === this) removeView(it) }
        (v?.parent as? ViewGroup)?.removeView(v)
        widget = v
        if (v != null) addView(v, LayoutParams(-1, -1))
        empty.visibility = if (v == null) VISIBLE else GONE
    }

    /** Lit while something carried could be put down here. */
    fun light(on: Boolean) {
        foreground = if (on) GradientDrawable().apply { cornerRadius = context.dp(26).toFloat(); setStroke(context.dp(2), Kit.Fixed.CHAMPAGNE); setColor(withAlpha(Kit.Fixed.CHAMPAGNE, 0.12f)) } else null
    }
}

/** Smoked glass, as the family's panels wear it over the wallpaper. */
fun glass(c: Context, radius: Float, lit: Boolean = false) = GradientDrawable(GradientDrawable.Orientation.TL_BR,
    if (lit) intArrayOf(0xF2332E1F.toInt(), 0xF2221F16.toInt()) else intArrayOf(0xE0212927.toInt(), 0xEA101614.toInt())).apply {
    cornerRadius = c.dp(radius).toFloat(); setStroke(c.dp(if (lit) 2 else 1), if (lit) Kit.Fixed.CHAMPAGNE else 0x1FFFFFFF)
}

/** What a menu is made of: nothing shows through the words. */
fun solid(c: Context) = GradientDrawable().apply { cornerRadius = c.dp(22).toFloat(); setColor(0xFF1A211E.toInt()); setStroke(c.dp(1), 0x2BFFFFFF) }

/**
 * The home's own dock, where there is no bar over it: the cover screen, or the bar switched off. The page's foot
 * swells to hold the pinned apps, under a champagne line.
 */
@SuppressLint("ViewConstructor")
class Dock(context: Context, private val onAll: () -> Unit) : FrameLayout(context) {
    private val row = LinearLayout(context).apply { gravity = Gravity.CENTER; isBaselineAligned = false }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = withAlpha(Kit.Fixed.CHAMPAGNE, 0.85f); strokeWidth = context.dp(1.3f).toFloat() }
    private val path = Path(); private val edge = Path()
    /** Android's own strip beneath, which the glass runs on under. */
    var under = 0; set(v) { if (field != v) { field = v; setPadding(0, 0, 0, v); requestLayout() } }

    init {
        setWillNotDraw(false)
        addView(row, LayoutParams(-2, -1, Gravity.CENTER_HORIZONTAL))
    }

    fun show(icons: List<View>) {
        row.removeAllViews()
        row.addView(Squares(context).apply { contentDescription = "All apps"; setOnClickListener { it.tick(); onAll() } }, LinearLayout.LayoutParams(context.dp(58), -1))
        icons.forEach { row.addView(it, LinearLayout.LayoutParams(context.dp(62), -2)) }
    }
    fun room(widthPx: Int) = ((widthPx - context.dp(58 + 20)) / context.dp(62)).coerceIn(0, 8)

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val half = row.measuredWidth / 2f + context.dp(18); val sh = context.dp(70).toFloat(); val c = w / 2f; val top = context.dp(1).toFloat(); val b = h.toFloat()
        edge.reset()
        if (c - half - sh < 0) { edge.moveTo(0f, top); edge.lineTo(w.toFloat(), top) }
        else {
            edge.moveTo(0f, b - context.dp(1)); edge.lineTo(c - half - sh, b - context.dp(1))
            edge.cubicTo(c - half - sh * 0.5f, b, c - half - sh * 0.5f, top, c - half, top); edge.lineTo(c + half, top)
            edge.cubicTo(c + half + sh * 0.5f, top, c + half + sh * 0.5f, b, c + half + sh, b - context.dp(1)); edge.lineTo(w.toFloat(), b - context.dp(1))
        }
        path.set(edge); path.lineTo(w.toFloat(), b + 4); path.lineTo(0f, b + 4); path.close()
        fill.shader = LinearGradient(0f, 0f, 0f, b, 0xE8232C29.toInt(), 0xF50C100F.toInt(), Shader.TileMode.CLAMP)
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { super.onLayout(changed, l, t, r, b); onSizeChanged(r - l, b - t, 0, 0) }
    override fun onDraw(c: Canvas) { c.drawPath(path, fill); c.drawPath(edge, line) }

    /** The four squares, one of them lit, as on the bar. */
    private class Squares(context: Context) : View(context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        init { isClickable = true; isFocusable = true }
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density; val s = 8.5f * d; val g = 5f * d; val x = width / 2f - s - g / 2; val y = height / 2f - s - g / 2
            for (i in 0..3) { p.color = if (i == 1) Kit.Fixed.CHAMPAGNE else Kit.Fixed.IVORY; val a = x + i % 2 * (s + g); val b = y + i / 2 * (s + g); c.drawRoundRect(a, b, a + s, b + s, 2.4f * d, 2.4f * d, p) }
        }
    }
}

/** What was just done, and the way back from it. */
@SuppressLint("ViewConstructor")
class Plaque(context: Context) : LinearLayout(context) {
    private val said = TextView(context).apply { typeface = Kit.sans(context, 450); textSize = 15f; setTextColor(Kit.Fixed.IVORY); maxLines = 2 }
    private val undo = TextView(context).apply { text = "Undo"; typeface = Kit.sans(context, 600); textSize = 15f; setTextColor(Kit.Fixed.CHAMPAGNE); gravity = Gravity.CENTER; minWidth = context.dp(64); minHeight = context.dp(48) }
    /** The way back, while it is offered. */
    val offered: View? get() = undo.takeIf { visibility == VISIBLE && it.visibility == VISIBLE }
    private val go = Runnable { animate().alpha(0f).setDuration(Kit.QUICK).withEndAction { visibility = GONE }.start() }
    init { gravity = Gravity.CENTER_VERTICAL; background = glass(context, 26f); setPadding(context.dp(18), 0, context.dp(6), 0); minimumHeight = context.dp(52); visibility = GONE
        addView(said, LayoutParams(-2, -2)); addView(undo) }
    fun say(words: String, back: (() -> Unit)? = null) {
        said.text = words; undo.visibility = if (back == null) GONE else VISIBLE; setPadding(context.dp(18), 0, context.dp(if (back == null) 18 else 6), 0)
        undo.setOnClickListener { it.tick(); removeCallbacks(go); go.run(); back?.invoke() }
        animate().cancel(); alpha = 1f; visibility = VISIBLE; removeCallbacks(go); postDelayed(go,
            // As long as he has asked Android to give him for reading and for acting
            context.getSystemService(android.view.accessibility.AccessibilityManager::class.java).getRecommendedTimeoutMillis(if (back == null) 3200 else 7000,
                android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT or if (back == null) 0 else android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS).toLong())
        announceForAccessibility(words)
    }
}

/** The letters down the side of A to Z: slide along them to run through the list. */
@SuppressLint("ViewConstructor")
class Rail(context: Context, private val onLetter: (Char) -> Unit) : View(context) {
    var letters: List<Char> = emptyList(); set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Kit.sans(context, 500); textSize = 13f * resources.displayMetrics.scaledDensity; textAlign = Paint.Align.CENTER }
    private var at = -1
    override fun onDraw(c: Canvas) { if (letters.isEmpty()) return; val s = height.toFloat() / letters.size
        letters.forEachIndexed { i, l -> p.color = if (i == at) Kit.Fixed.CHAMPAGNE else 0xFFB9B7AC.toInt(); c.drawText(l.toString(), width / 2f, s * i + s / 2 + p.textSize * 0.35f, p) } }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (letters.isEmpty()) return false
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) { at = -1; invalidate(); return true }
        parent.requestDisallowInterceptTouchEvent(true)
        val i = (e.y / height * letters.size).toInt().coerceIn(0, letters.size - 1)
        if (i != at) { at = i; tick(); invalidate(); onLetter(letters[i]) }
        return true
    }
}

internal fun far(ax: Float, ay: Float, bx: Float, by: Float) = abs(ax - bx) + abs(ay - by)
