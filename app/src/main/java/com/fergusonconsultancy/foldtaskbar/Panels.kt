package com.fergusonconsultancy.foldtaskbar

import com.cerniera.kit.*
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewAnimationUtils
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.hypot

/** The small menu that opens when you hold an app in the bar or the drawer. */
@SuppressLint("ViewConstructor")
/**
 * A choice the menu shares with settings (1 Nov 2026): the same heading and the same words, in
 * the same order, with the current one marked, so the menu and settings never disagree.
 */
class MenuChoice(val heading: String, val options: List<String>, val selected: Int, val pick: (Int) -> Unit)

class ActionMenu(
    context: Context,
    finish: Finish,
    title: String,
    rows: List<Pair<CharSequence, () -> Unit>>,
    choice: MenuChoice? = null,
    after: List<Pair<CharSequence, () -> Unit>> = emptyList(),
) : LinearLayout(context) {
    init {
        orientation = VERTICAL
        background = surface(context, finish, 18f)
        elevation = context.dp(8).toFloat()
        val pad = context.dp(6)
        setPadding(pad, pad, pad, pad)
        addView(TextView(context).apply {
            text = title
            textSize = 13f
            setTextColor(finish.ink)
            alpha = 0.6f
            setPadding(context.dp(14), context.dp(8), context.dp(14), context.dp(4))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        fun row(label: CharSequence, marked: Boolean = false, action: () -> Unit) = addView(TextView(context).apply {
            text = label
            // Spia's lines can be long: two lines at most, so the menu stays a menu
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = context.dp(340)
            textSize = 16f
            setTextColor(if (marked) finish.indicator else finish.ink)
            minHeight = context.dp(48)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(14), 0, context.dp(20), 0)
            if (marked) {
                // The current choice: in the finish's light, with a small disc after it
                val d = context.dp(6)
                val dot = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(finish.indicator); setSize(d, d)
                }
                setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, dot, null)
                compoundDrawablePadding = context.dp(12)
            }
            setOnClickListener { it.tick(); action() }
        })
        // A plain view told to fill takes all the width there is, and the menu with it: across the whole screen
        // (seen 1 Jan 2027). This one asks for none, and is then drawn as wide as the longest line
        fun rule() = addView(object : View(context) {
            override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(
                if (MeasureSpec.getMode(w) == MeasureSpec.EXACTLY) MeasureSpec.getSize(w) else 0, getDefaultSize(0, h))
        }.apply { setBackgroundColor((finish.ink and 0x00FFFFFF) or 0x24000000) },
            LayoutParams(-1, maxOf(1, context.dp(1) / 2)).apply { setMargins(context.dp(14), context.dp(4), context.dp(14), context.dp(4)) })
        rows.forEach { (label, action) -> row(label, action = action) }
        if (choice != null) {
            if (rows.isNotEmpty()) rule()
            addView(TextView(context).apply {
                text = choice.heading.uppercase()
                textSize = 11f
                letterSpacing = 0.14f
                setTextColor(finish.ink)
                alpha = 0.6f
                setPadding(context.dp(14), context.dp(6), context.dp(14), context.dp(2))
            })
            choice.options.forEachIndexed { i, label -> row(label, marked = i == choice.selected) { choice.pick(i) } }
        }
        if (after.isNotEmpty()) {
            if (choice != null || rows.isNotEmpty()) rule()
            after.forEach { (label, action) -> row(label, action = action) }
        }
    }
}

/** The grid's side of dragging an app out; the bar's side is [BarHost]. */
interface GridDrag {
    fun onGridDragStart(pkg: String, x: Float, y: Float)
    fun onGridDrag(x: Float, y: Float)
    fun onGridDragEnd(x: Float, y: Float, cancelled: Boolean)
}

/** Motion curves from the charter: open lands gently, close leaves quickly. */
/**
 * The bar's lattice: its capsule on screen, the centre of its first icon along its length,
 * the distance from one icon to the next, the icon size, and whether it stands upright.
 */
data class Lattice(val bar: android.graphics.Rect, val anchor: Float, val pitch: Float, val iconPx: Int, val vertical: Boolean, val last: Float = Float.NaN,
                   /** The bar's own corner radius (3 Dec 2026), so the grid's glass is cut the same way. */
                   val corner: Float = Float.NaN) {
    /**
     * The grid's columns under a lying bar (30 Oct 2026): spaced evenly from the bar's first
     * icon (the grid button) to its last, each at least [minCell] wide. The grid's outer columns
     * stand exactly under the bar's ends, and there is no empty margin beside the first column.
     * Returns the count, the first centre and the spacing, or null if the bar is too short.
     */
    fun columns(minCell: Float): Triple<Int, Float, Float>? {
        if (vertical || last.isNaN() || last - anchor < minCell * 2) return null
        val span = last - anchor
        val n = (kotlin.math.floor(span / minCell).toInt() + 1).coerceIn(3, 6)
        return Triple(n, anchor, span / (n - 1))
    }
}

object Curves {
    val OPEN = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
    val CLOSE = PathInterpolator(0.3f, 0f, 0.8f, 0.15f)
    const val OPEN_MS = 320L
    const val CLOSE_MS = 180L
}

private const val POUR_MS = 380L
private const val DRAIN_MS = 220L
/** How long the keyboard must be gone before the grid believes it. */
private const val GONE_MS = 350L
/** When the keyboard is called again, counted from the touch, if it has not been seen by then. */
private val CALLS = setOf(550L, 1500L, 4000L, 7000L, 11000L)

/**
 * The all-apps grid. Built and attached once, invisible until called, so opening it is
 * only an animation. The grid draws only the icons on screen.
 */
class AppDrawer(
    private val context: Context,
    private val wm: WindowManager,
    private val apps: Apps,
    private val onOpenApp: (String, View) -> Unit,
    private val onHoldApp: (String, View) -> Unit,
    private val drag: GridDrag,
    /** Asks the bar to look again at the windows on screen, the keyboard's among them. */
    private val look: () -> Unit,
) {
    // Dragging an app out of the grid: hold it, then slide. A plain slide scrolls the grid.
    private var armedPkg: String? = null
    private var draggingApp = false
    private var downX = 0f
    private var downY = 0f
    private val dragSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private val dragOut = object : RecyclerView.SimpleOnItemTouchListener() {
        override fun onInterceptTouchEvent(rv: RecyclerView, e: android.view.MotionEvent): Boolean {
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; armedPkg = null; draggingApp = false }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val pkg = armedPkg
                    if (pkg != null && hypot((e.rawX - downX).toDouble(), (e.rawY - downY).toDouble()) > dragSlop) {
                        draggingApp = true
                        // The grid steps out of the way, leaving the app under your finger
                        panelHost?.animate()?.alpha(0f)?.setDuration(140)?.start()
                        scrim?.animate()?.alpha(0f)?.setDuration(140)?.start()
                        drag.onGridDragStart(pkg, e.rawX, e.rawY)
                        return true
                    }
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> armedPkg = null
            }
            return false
        }

        override fun onTouchEvent(rv: RecyclerView, e: android.view.MotionEvent) {
            if (!draggingApp) return
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_MOVE -> drag.onGridDrag(e.rawX, e.rawY)
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    draggingApp = false
                    armedPkg = null
                    drag.onGridDragEnd(e.rawX, e.rawY, e.actionMasked == android.view.MotionEvent.ACTION_CANCEL)
                    close(animated = false)
                }
            }
        }
    }


    private var scrim: View? = null
    private var panelHost: FrameLayout? = null
    private var panel: LinearLayout? = null
    private var grid: RecyclerView? = null
    /** Concentrato: how much of the grid's labels show, falling with fling speed. */
    private var labelDetail = 1f
    private var adapter: Adapter? = null
    private var button: GlyphView? = null
    private var title: TextView? = null
    private var key = ""
    private var running: Animator? = null
    private var liquid: LiquidPanel? = null
    /** The panel's edge that faces the bar: the edge the liquid pours in through. */
    enum class Side { BOTTOM, TOP, LEFT, RIGHT }
    private var side = Side.BOTTOM
    private val fromTop get() = side == Side.TOP
    private val sideways get() = side == Side.LEFT || side == Side.RIGHT
    /** Set when an app is opened from the grid: the panel drains into its icon. */
    private var drainTo: View? = null
    /** The panel's corner radius: the bar's own (see [Lattice.corner]). */
    private var cornerPx = 0f

    var isOpen = false
        private set

    /** The view a system drag can start from while a grid drag is underway. */
    val dragSource: View? get() = grid

    /** Builds the windows for this size and finish. Cheap to call: does nothing if unchanged. */
    /** [rect] is where the panel sits on screen; [side] is its edge facing the bar. */
    /** [roof] is the highest the panel may reach when the keyboard pushes it up. */
    fun attach(finish: Finish, rect: android.graphics.Rect, side: Side, lat: Lattice? = null, roof: Int = rect.top): Boolean {
        val widthPx = rect.width(); val heightPx = rect.height()
        val k = "$finish|$rect|$side|$lat|$roof"
        finishNow = finish
        if (k == key && panelHost != null) return false
        // Never rebuilt under your finger: an open grid keeps its windows until it closes
        if (isOpen && panelHost != null) return false
        detach()
        key = k
        this.side = side
        this.roof = roof
        home = android.graphics.Rect(rect)
        this.rowH = 0; keyboardTop = null; found = null
        // The grid is cut like the bar (3 Dec 2026): the same corner as the capsule it rises
        // from, round ends or the slim slab's tighter ones, so the two read as one shape
        cornerPx = lat?.corner?.takeIf { !it.isNaN() } ?: context.dp(30).toFloat()

        scrim = View(context).apply {
            // With the screen behind blurred, the shade only needs to settle it, not hide it
            setBackgroundColor(if (blurSupported) 0x38000000 else 0x73000000)
            alpha = 0f
            visibility = View.INVISIBLE
            setOnClickListener { close() }
        }
        wm.addView(scrim, params(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, Gravity.TOP, 0))

        val pad = context.dp(22)
        // Aligned to the bar (25 Oct 2026): the grid uses the bar's own icon size, and its
        // columns (or, beside an upright bar, its rows) sit on the bar's lattice, so every icon
        // in the grid lines up with icons on the bar. A cell spans as many of the bar's steps as
        // its label needs; the eyebrow lines up with the first column's icon.
        val iconPx = lat?.iconPx ?: context.dp(52)
        val titleH = context.dp(40)
        var columns: Int
        var padStart = pad; var padEnd = pad; var padTop = 0
        var rowH = iconPx + context.dp(40)
        var cellW: Float
        val even = lat?.columns(context.dp(84).toFloat())
        if (lat != null && even != null) {
            columns = even.first; cellW = even.third
            padStart = (even.second - cellW / 2f - rect.left).toInt().coerceAtLeast(0)
            padEnd = (widthPx - padStart - columns * cellW).toInt().coerceAtLeast(0)
        } else if (lat != null && !lat.vertical) {
            val stride = kotlin.math.ceil(context.dp(72) / lat.pitch).toInt().coerceAtLeast(1)
            cellW = stride * lat.pitch
            val k0 = kotlin.math.ceil((rect.left + cellW / 2f - lat.anchor) / lat.pitch)
            val c0 = lat.anchor + k0 * lat.pitch
            padStart = (c0 - cellW / 2f - rect.left).toInt().coerceAtLeast(0)
            columns = ((widthPx - padStart) / cellW).toInt().coerceAtLeast(3)
            padEnd = (widthPx - padStart - columns * cellW).toInt().coerceAtLeast(0)
        } else {
            cellW = context.dp(92).toFloat()
            columns = ((widthPx - pad * 2) / cellW).toInt().coerceIn(4, 8)
            if (lat != null) {
                val stride = kotlin.math.ceil((iconPx + context.dp(38)) / lat.pitch).toInt().coerceAtLeast(1)
                rowH = (stride * lat.pitch).toInt()
                // Each row's icon centre sits on one of the bar's icon centres
                val gridTop = rect.top + titleH
                val iconMid = context.dp(8) + iconPx / 2f
                val k0 = kotlin.math.ceil((gridTop + iconMid - lat.anchor) / lat.pitch)
                padTop = (lat.anchor + k0 * lat.pitch - iconMid - gridTop).toInt().coerceAtLeast(0)
            }
        }
        this.rowH = rowH; this.columns = columns
        adapter = Adapter(finish, iconPx, rowH)
        grid = RecyclerView(context).apply {
            layoutManager = GridLayoutManager(context, columns)
            // Concentrato: the faster the grid is flung, the more its labels fall away, leaving
            // only the icons streaming past; they return as it slows
            if (Prefs.concentrato(context)) addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                    val v = kotlin.math.abs(dy) / rv.resources.displayMetrics.density
                    val want = 1f - ((v - 6f) / 22f).coerceIn(0f, 1f)
                    labelDetail += (want - labelDetail) * 0.35f
                    fade(rv)
                }
                override fun onScrollStateChanged(rv: RecyclerView, state: Int) {
                    if (state == RecyclerView.SCROLL_STATE_IDLE) {
                        android.animation.ValueAnimator.ofFloat(labelDetail, 1f).apply {
                            duration = 260
                            addUpdateListener { labelDetail = it.animatedValue as Float; fade(rv) }
                            start()
                        }
                    }
                }
                private fun fade(rv: RecyclerView) {
                    for (i in 0 until rv.childCount) (rv.getChildViewHolder(rv.getChildAt(i)) as? Holder)?.label?.alpha = labelDetail
                }
            })
            adapter = this@AppDrawer.adapter
            itemAnimator = null
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            setHasFixedSize(true)
            setItemViewCacheSize(columns * 2)
            addOnItemTouchListener(dragOut)
            setPadding(padStart, padTop, padEnd, pad)
            clipToPadding = false
        }
        // Search (Job 9): on the edge nearest the bar, lined up with the outer icons
        val inset = ((cellW - iconPx) / 2f).toInt()
        val face = if (finish.adaptive) faceFor(finish, 0xFF1A1F1C.toInt(), false) else null
        field = SearchField(context, ::beginSearch, ::search, ::openFirst).apply { tint(face?.ink ?: finish.ink, face?.glow ?: finish.indicator) }
        val fieldAt = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(SearchField.HEIGHT_DP)).apply {
            marginStart = (padStart + inset).coerceAtLeast(context.dp(16)); marginEnd = (padEnd + inset).coerceIn(context.dp(16), marginStart.coerceAtLeast(context.dp(22)))
            if (side == Side.TOP) bottomMargin = context.dp(14) else { topMargin = context.dp(6); bottomMargin = context.dp(16) }
        }
        nothing = TextView(context).apply {
            textSize = 14.5f
            typeface = Kit.sans(context, 500)
            inked(this, face?.ink ?: finish.ink)
            setPadding(fieldAt.marginStart, context.dp(10), fieldAt.marginEnd, 0)
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        grid?.setPadding(padStart, padTop, padEnd, context.dp(8))
        panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            if (side == Side.TOP) addView(field, fieldAt)
            // The glass is drawn by the liquid around it; the grid carries its own side padding
            setPadding(0, context.dp(18), 0, if (side == Side.TOP) context.dp(10) else 0)
            // The doctrine's eyebrow: small champagne capitals, widely spaced
            addView(TextView(context).apply {
                text = "ALL APPS"
                textSize = 11.5f
                typeface = Kit.sans(context, 500)
                letterSpacing = 0.18f
                setTextColor(if (finish.adaptive) faceFor(finish, 0xFF1A1F1C.toInt(), false).glow else finish.indicator)
                // Lined up with the first column's icon
                setPadding(padStart + ((cellW - iconPx) / 2f).toInt(), 0, 0, context.dp(4))
                minHeight = titleH - context.dp(18)
            }.also { title = it })
            addView(FrameLayout(context).apply {
                addView(grid, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                addView(nothing)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            if (side != Side.TOP) addView(field, fieldAt)
        }
        panel?.isClickable = true
        // The panel at home shows whole rows too: its edge by the bar, or its rows beside one, stay where they are
        panel?.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY))
        chrome = heightPx - (grid?.measuredHeight ?: 0) + padTop + context.dp(8)
        wholeRows(heightPx).let { h -> if (side == Side.BOTTOM) home.top = home.bottom - h else home.bottom = home.top + h }
        // The liquid spans the whole screen, so it can rise out of the grid button itself
        // and drain back into it, wherever the bar sits.
        liquid = LiquidPanel(finish).apply {
            addView(panel, FrameLayout.LayoutParams(widthPx, home.height(), Gravity.TOP or Gravity.START).apply {
                leftMargin = home.left; topMargin = home.top
            })
            setOnClickListener { close() }
        }
        panelHost = object : FrameLayout(context) {
            // Only while searching does this window take keys (see [takesKeys])
            override fun onWindowFocusChanged(on: Boolean) { super.onWindowFocusChanged(on); if (on && searching) callKeyboard() }
            override fun dispatchKeyEvent(e: android.view.KeyEvent): Boolean {
                if (searching && (e.keyCode == android.view.KeyEvent.KEYCODE_BACK || e.keyCode == android.view.KeyEvent.KEYCODE_ESCAPE)) {
                    // Back leaves the search first, then the grid
                    if (e.action == android.view.KeyEvent.ACTION_UP) { if (query.isBlank()) close() else endSearch() }
                    return true
                }
                return super.dispatchKeyEvent(e)
            }
        }.apply {
            addView(liquid, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            visibility = View.INVISIBLE
        }
        wm.addView(panelHost, params(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, Gravity.TOP, 0).apply {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) { flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND; blurBehindRadius = 0 }
            // The panel is moved clear of the keyboard here (see [dock]), never by Android
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        })
        // The keyboard coming or going is known to the window typed into before anyone else
        panelHost?.setOnApplyWindowInsetsListener { v, i -> if (searching) v.post { edgeByInsets()?.let { keyboard(it) }; look() }; i }
        adapter?.submit(shown())
        return true
    }

    fun detach() {
        running?.cancel(); docking?.cancel(); watch.removeCallbacksAndMessages(null)
        searching = false; query = ""
        listOf(scrim, panelHost).forEach { v -> if (v != null) runCatching { wm.removeView(v) } }
        scrim = null; panelHost = null; panel = null; grid = null; adapter = null; liquid = null; field = null; nothing = null
        isOpen = false
        key = ""
    }

    /** Every app but those he has hidden on Atrio (Job 52). */
    private fun shown(): List<AppEntry> { val hidden = HomeStore.hidden(context); return if (hidden.isEmpty()) apps.all() else apps.all().filter { it.pkg !in hidden } }
    fun refreshApps() = adapter?.submit(shown())

    // ---- Search (Job 9, 27 Dec 2026) ----------------------------------------------------
    //
    // The grid opens as it always has, with no keyboard. Touch the field and the panel rises clear of
    // the keys; type, and the apps that don't answer fall away while the rest draw together, the panel
    // closing round them (the membrane). Enter opens the first, which wears a faint well of its own.

    private var field: SearchField? = null
    private var nothing: TextView? = null
    private var home = android.graphics.Rect()
    private var roof = 0
    private var rowH = 0
    /** The panel's height that is not rows: its eyebrow, its field and the clear glass around them. */
    private var chrome = 0
    private var columns = 1
    private var query = ""
    private var heading = "All apps"
    /** Rows the answers need, or null while nothing is typed and the panel keeps its full height. */
    private var found: Int? = null
    private var keyboardTop: Int? = null
    private var docking: ValueAnimator? = null

    /** Whether the grid is taking what is typed. The bar's own keyboard manners wait meanwhile. */
    var searching = false
        private set

    /** What was being looked for, to be taken up again when the screen turns under it. */
    data class Held(val heading: String, val query: String, val typing: Boolean)
    fun held(): Held? = if (isOpen && (searching || query.isNotEmpty())) Held(heading, query, searching) else null
    fun resume(h: Held) {
        if (!isOpen) return
        field?.edit?.run { setText(h.query); setSelection(text.length) }
        // Once this new window has its size, by which the keyboard is measured
        if (h.typing) panelHost?.post { beginSearch() }
    }

    private fun beginSearch() {
        if (!isOpen) return
        if (searching) { callKeyboard(); return }
        searching = true
        wholeH = panelHost?.height ?: 0
        grid?.itemAnimator = androidx.recyclerview.widget.DefaultItemAnimator().apply { moveDuration = 200; removeDuration = 90; addDuration = 140; supportsChangeAnimations = false }
        takesKeys(true)
        field?.edit?.requestFocus()
        // The keyboard is called when the window has the keys; if it had them already, now
        if (panelHost?.hasWindowFocus() == true) callKeyboard()
    }

    private fun callKeyboard() {
        val e = field?.edit ?: return
        e.requestFocus()
        e.post { if (searching) keys()?.showSoftInput(e, 0) }
        watch.removeCallbacksAndMessages(null)
        heard = keyboardTop != null; doubts = 0
        // A keyboard rises over some frames, and Android may tell of its window only as it sets out. So it is
        // looked for as it comes, and called again while it has never been seen: one that Android had put to sleep
        // can take seconds to wake, and misses the calls made meanwhile
        longArrayOf(120, 300, 550, 900, 1500, 2500, 4000, 7000, 11000).forEach { at -> watch.postDelayed({
            if (searching) { look(); if (!heard && at in CALLS && !keysAreUp()) callAgain(e, afresh = at >= 4000L) }
        }, at) }
    }

    /**
     * Android can count the keyboard as shown while none is drawn, after a turn of the screen above all, and
     * then lets every further call pass by. So a late one takes the call back first and makes it anew.
     */
    private fun callAgain(e: android.widget.EditText, afresh: Boolean) {
        val k = keys() ?: return
        if (!afresh) { k.showSoftInput(e, 0); return }
        k.hideSoftInputFromWindow(e.windowToken, 0)
        watch.postDelayed({ if (searching && !heard) k.showSoftInput(e, 0) }, 150)
    }

    private val watch = android.os.Handler(android.os.Looper.getMainLooper())
    /** Whether the keyboard has been seen since it was called, so one put away at once is never called back. */
    private var heard = false
    /** Put away by hand with nothing typed: the search is over. Never on a first glance, for a keyboard still arriving can blink. */
    private val overIfGone = Runnable { if (searching && keyboardTop == null && query.isBlank() && !keysAreUp()) endSearch() }

    private fun keys() = context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)

    /** Lets the grid's window be typed into, or gives the keys back to the app beneath. */
    private fun takesKeys(on: Boolean) {
        val host = panelHost ?: return
        val lp = host.layoutParams as? WindowManager.LayoutParams ?: return
        lp.flags = if (on) lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv() else lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        // Said outright: a window that doesn't say it wants the keyboard has it put away as it takes the focus
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or
            (if (on) WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE else WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED)
        runCatching { wm.updateViewLayout(host, lp) }
    }

    /** The keyboard goes and the app beneath has its keys back; the answers stay as they are. */
    private fun dropKeys() {
        if (!searching) return
        searching = false
        watch.removeCallbacksAndMessages(null)
        panelHost?.windowToken?.let { keys()?.hideSoftInputFromWindow(it, 0) }
        field?.edit?.clearFocus()
        takesKeys(false)
        keyboardTop = null
        clearOfKeys()
    }

    /** Back to the whole grid, still open. */
    private fun endSearch() {
        dropKeys()
        field?.edit?.setText("")
        dock()
    }

    /** Told by the bar's own watch of the windows: where the keyboard's top edge is, or null with none up. */
    fun keyboard(seen: Int?) {
        if (!searching) return
        val top = seen ?: edgeByInsets() ?: keyboardTop.takeIf { keysAreUp() }
        if (top == null && keysAreUp()) {
            // Android says it is up, only the list of windows has lost it, as it does while a keyboard starts: ask again
            watch.removeCallbacks(again)
            if (doubts++ < 12) watch.postDelayed(again, 300)
            return
        }
        doubts = 0
        if (top == keyboardTop) return
        keyboardTop = top
        watch.removeCallbacks(overIfGone)
        if (top == null) { watch.postDelayed(settleDown, GONE_MS); watch.postDelayed(overIfGone, GONE_MS + 1L) }
        else { heard = true; watch.removeCallbacks(settleDown); clearOfKeys(); dock() }
    }

    private var wholeH = 0
    private var doubts = 0
    private val again = Runnable { if (searching) look() }
    /** Android's own word on it, given to the window being typed into. */
    private fun keysAreUp() = panelHost?.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime()) == true

    /**
     * The keyboard's top edge as Android measures it for this window: known from its first frame, while the
     * list of windows can be seconds behind a keyboard that is only starting. Nothing once the window stops at
     * the keyboard's edge, for then the two no longer overlap.
     */
    private fun edgeByInsets(): Int? {
        val h = panelHost ?: return null
        val under = h.rootWindowInsets?.getInsets(android.view.WindowInsets.Type.ime())?.bottom ?: 0
        // Only while the window is whole: as it shrinks or grows back, its size and the measure don't belong together.
        // The whole is the most it has been, for after a turn the search can begin before the new window has its size
        val asked = h.layoutParams.height == WindowManager.LayoutParams.MATCH_PARENT
        if (asked) wholeH = maxOf(wholeH, h.height)
        if (under <= context.dp(48) || !asked || h.height == 0 || h.height != wholeH) return null
        return IntArray(2).also { h.getLocationOnScreen(it) }[1] + h.height - under
    }

    /** The keyboard's edge while the grid is typed into, for the bar to step aside by. */
    val keysTop: Int? get() = if (searching) keyboardTop else null

    private val settleDown = Runnable { if (keyboardTop == null) { clearOfKeys(); dock() } }

    /** The windows stop at the keyboard's edge, so no key ever lies under them, whichever Android puts on top. */
    private fun clearOfKeys() {
        listOf(scrim, panelHost).forEach { v ->
            val lp = v?.layoutParams as? WindowManager.LayoutParams ?: return@forEach
            val h = keyboardTop ?: WindowManager.LayoutParams.MATCH_PARENT
            if (lp.height != h) { lp.height = h; runCatching { wm.updateViewLayout(v, lp) } }
        }
    }

    /** Where the panel belongs now: home, or clear of the keyboard, and no taller than the answers need. */
    private fun berth(): android.graphics.Rect {
        if (keyboardTop == null && found == null) return home
        val floor = keyboardTop?.let { minOf(home.bottom, it - context.dp(8)) } ?: home.bottom
        val least = chrome + rowH
        val top = if (side == Side.TOP) minOf(home.top, floor - least).coerceAtLeast(roof) else roof
        val room = wholeRows(minOf(home.height(), floor - top))
        val want = found?.let { minOf(room, chrome + it.coerceAtLeast(1) * rowH) } ?: room
        return if (side == Side.TOP) android.graphics.Rect(home.left, top, home.right, top + want)
        else android.graphics.Rect(home.left, floor - want, home.right, floor)
    }

    /** The most of [h] that shows whole rows, so no name is ever cut through at the panel's edge. */
    private fun wholeRows(h: Int) = chrome + ((h - chrome) / rowH.coerceAtLeast(1)).coerceAtLeast(1) * rowH

    /** Glides the panel to its berth, from wherever it is. */
    private fun dock(now: Boolean = false) {
        val p = panel ?: return
        val lp = p.layoutParams as? FrameLayout.LayoutParams ?: return
        val to = berth()
        docking?.cancel()
        val t0 = lp.topMargin; val h0 = lp.height
        if (t0 == to.top && h0 == to.height()) return
        fun at(k: Float) { lp.topMargin = (t0 + (to.top - t0) * k).toInt(); lp.height = (h0 + (to.height() - h0) * k).toInt(); p.layoutParams = lp; liquid?.invalidate() }
        if (now) { at(1f); return }
        docking = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Kit.SETTLE; interpolator = Curves.OPEN
            addUpdateListener { at(it.animatedValue as Float) }
            start()
        }
    }

    private fun search(q: String) {
        query = q
        val n = adapter?.look(q) ?: return
        found = if (q.isBlank()) null else (n + columns - 1) / columns
        nothing?.run { visibility = if (n == 0) View.VISIBLE else View.GONE; if (n == 0) text = "No app called “${q.trim()}”" }
        grid?.scrollToPosition(0)
        if (isOpen) dock()
    }

    private fun openFirst() {
        val app = if (query.isBlank()) null else adapter?.first()
        if (app == null) { field?.performHapticFeedback(android.view.HapticFeedbackConstants.REJECT); return }
        // Enter can come before its icon has been drawn: then it opens out of the field itself
        val cell = (grid?.findViewHolderForAdapterPosition(0) as? Holder)?.itemView?.takeIf { it.isAttachedToWindow && it.contentDescription == app.label }
        if (cell != null) cell.performClick() else field?.let { dropKeys(); onOpenApp(app.pkg, it) }
    }

    /** For the emulator's test alone: how the grid stands, written to the log when asked. */
    fun stand(): String {
        fun box(v: View?) = v?.let { val l = IntArray(2); it.getLocationOnScreen(l); "[${l[0]},${l[1]},${l[0] + it.width},${l[1] + it.height}]" } ?: "null"
        return "{\"open\":$isOpen,\"searching\":$searching,\"query\":\"$query\",\"up\":${keysAreUp()},\"keyboard\":$keyboardTop,\"panel\":${box(panel)},\"field\":${box(field)}," +
            "\"shown\":[${adapter?.names().orEmpty().joinToString(",") { "\"$it\"" }}]}"
    }

    /** Where the open grid is on the screen, or null while it is shut. */
    fun area(): android.graphics.Rect? = panel?.takeIf { isOpen && it.width > 0 }?.let { v ->
        val l = IntArray(2); v.getLocationOnScreen(l); android.graphics.Rect(l[0], l[1], l[0] + v.width, l[1] + v.height)
    }

    /** [from] is the grid button: the grid pours up out of it and drains back into it. */
    fun open(from: GlyphView?, heading: String = "All apps") {
        title?.text = heading.uppercase()
        this.heading = heading
        val host = panelHost ?: return
        val l = liquid ?: return
        val s = scrim ?: return
        if (isOpen) return
        running?.cancel()
        // Opened again before it had finished closing: whole, whatever was being looked for
        afresh()
        isOpen = true
        button = from
        drainTo = null
        setTouchable(true)
        // Once drawn, make sure the change held
        host.post { if (isOpen) ensureTouchable() }

        // Rule 5: the button answers first, in the same frame.
        from?.animateOpen(1f, Curves.OPEN_MS, Curves.OPEN)

        host.alpha = 1f
        s.visibility = View.VISIBLE
        s.animate().alpha(1f).setDuration(300).setInterpolator(Curves.OPEN).start()
        host.visibility = View.VISIBLE

        l.origin = originRect(l, from)
        running = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = POUR_MS
            interpolator = null
            addUpdateListener { l.progress = it.animatedFraction; l.invalidate(); blurTo(l.progress) }
            start()
        }
        bubble(l.origin)
    }

    fun close(animated: Boolean = true) {
        if (!isOpen) return
        dropKeys()
        docking?.cancel()
        isOpen = false
        setTouchable(false)
        running?.cancel()
        button?.animateOpen(0f, Curves.CLOSE_MS, Curves.CLOSE)
        val host = panelHost ?: return
        val l = liquid ?: return
        val s = scrim
        s?.animate()?.alpha(0f)?.setDuration(DRAIN_MS)?.setInterpolator(Curves.CLOSE)
            ?.withEndAction { if (!isOpen) s.visibility = View.INVISIBLE }?.start()

        if (!animated || !l.isAttachedToWindow) { hideNow(host); return }
        // Drain into the app you chose, or back into the grid button
        l.origin = drainTo?.let { rectOf(l, it) } ?: originRect(l, button)
        grid?.let { g -> (0 until g.childCount).map { g.getChildAt(it) }.forEach { c ->
            if (drainTo == null || c !== drainTo?.parent) c.animate().alpha(0f).scaleX(0.9f).scaleY(0.9f).setStartDelay(0).setDuration(110).start()
        } }
        val from = l.progress
        running = ValueAnimator.ofFloat(from, 0f).apply {
            duration = DRAIN_MS
            interpolator = Curves.CLOSE
            addUpdateListener { l.progress = it.animatedValue as Float; l.invalidate(); blurTo(l.progress) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) { if (!isOpen) hideNow(host) }
            })
            start()
        }
    }

    private val blurSupported get() = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
        runCatching { wm.isCrossWindowBlurEnabled }.getOrDefault(false)

    /**
     * Depth (Concentrato): the screen behind falls out of focus as the grid opens, so nothing
     * behind the glass is ever legible through it. Before, text showed through the panel in
     * ghosted lines; now the glass is clean and what is behind is only colour and light.
     */
    private fun blurTo(f: Float) {
        val host = panelHost ?: return
        if (!blurSupported) return
        val lp = host.layoutParams as? WindowManager.LayoutParams ?: return
        val want = (context.dp(36) * f.coerceIn(0f, 1f)).toInt()
        if (kotlin.math.abs(lp.blurBehindRadius - want) < 2 && !(want == 0 && lp.blurBehindRadius != 0)) return
        lp.blurBehindRadius = want
        runCatching { wm.updateViewLayout(host, lp) }
    }

    /**
     * Adaptive glass: the panel takes the colour of what it opens over. Over a light screen it
     * is deep smoke with a trace of that colour; over a dark one it lifts a step, so it always
     * stands clear of what is behind it. [colour] and [lum] are read from the screen under it.
     */
    private var finishNow: Finish? = null
    private var lightNow: Boolean? = null

    /**
     * The grid wears what the bar is wearing (25 Oct 2026): the same finish, adapted the same
     * way to the screen it opens over (see faceFor). Over a dark screen smoked glass turns to
     * light glass with dark ink, exactly as the bar does; fixed finishes keep their own face.
     */
    fun setBackdrop(colour: Int, lum: Float) {
        val l = liquid ?: return
        val finish = finishNow ?: return
        if (!finish.adaptive) return
        val light = lightOver(lum, lightNow)
        lightNow = light
        val face = faceFor(finish, colour or 0xFF000000.toInt(), light)
        // Never thinner than the bar's own glass; with the screen behind blurred it can be a touch clearer
        val alpha = maxOf((face.fill ushr 24), if (blurSupported) 0xE0 else 0xF5)
        val from = l.tone; val fromEdge = l.edgeColour; val fromInk = adapter?.ink ?: face.ink
        val fromTitle = title?.currentTextColor ?: face.glow
        nothing?.let { inked(it, face.ink) }
        android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220
            interpolator = Curves.OPEN
            addUpdateListener {
                val k = it.animatedFraction
                l.tone = (blend(from, face.fill, k) and 0x00FFFFFF) or (alpha shl 24)
                l.edgeColour = blend(fromEdge, face.edge, k)
                l.invalidate()
                adapter?.ink = blend(fromInk, face.ink, k)
                title?.setTextColor(blend(fromTitle, face.glow, k))
                field?.tint(blend(fromInk, face.ink, k), blend(fromTitle, face.glow, k))
            }
            start()
        }
    }

    private fun hideNow(host: View) {
        blurTo(0f)
        host.visibility = View.INVISIBLE
        host.alpha = 1f
        drainTo = null
        grid?.let { g -> (0 until g.childCount).map { g.getChildAt(it) }.forEach { c ->
            c.animate().cancel(); c.alpha = 1f; c.scaleX = 1f; c.scaleY = 1f; c.translationX = 0f; c.translationY = 0f
        } }
        afresh()
    }

    /** The whole grid at its own place, nothing looked for. */
    private fun afresh() {
        grid?.itemAnimator = null
        if (query.isNotEmpty()) field?.edit?.setText("")
        grid?.scrollToPosition(0)
        dock(now = true)
    }

    /**
     * The icons bubble up out of the liquid as it arrives: nearest the grid button first,
     * each on a soft spring that swells a touch past its size and settles, like a drop
     * finding its shape.
     */
    private fun bubble(origin: android.graphics.RectF) {
        val g = grid ?: return
        val l = liquid ?: return
        val children = (0 until g.childCount).map { g.getChildAt(it) }
        if (children.isEmpty()) return
        val gl = IntArray(2).also { g.getLocationOnScreen(it) }
        val ll = IntArray(2).also { l.getLocationOnScreen(it) }
        val ox = origin.centerX() + ll[0] - gl[0]
        val oy = origin.centerY() + ll[1] - gl[1]
        val far = children.maxOf { c -> hypot((c.left + c.width / 2f - ox).toDouble(), (c.top + c.height / 2f - oy).toDouble()) }.toFloat().coerceAtLeast(1f)
        children.forEach { c ->
            val dx = c.left + c.width / 2f - ox
            val dy = c.top + c.height / 2f - oy
            val d = hypot(dx.toDouble(), dy.toDouble()).toFloat()
            c.animate().cancel()
            c.alpha = 0f
            c.scaleX = 0.82f; c.scaleY = 0.82f
            // Each icon starts a little closer to where the liquid came from
            c.translationX = -dx * 0.06f; c.translationY = -dy * 0.06f
            c.animate()
                .alpha(1f).scaleX(1f).scaleY(1f).translationX(0f).translationY(0f)
                .setStartDelay((40 + d / far * 160).toLong())
                .setDuration(300)
                .setInterpolator(Curves.OPEN)
                .start()
        }
    }

    /**
     * Where the pour begins: the grid button itself, as a round drop sitting exactly over it.
     * Without a button on screen, a drop at the middle of the panel's near edge.
     */
    private fun originRect(l: View, from: View?): android.graphics.RectF {
        from?.takeIf { it.isAttachedToWindow && it.width > 0 }?.let { b ->
            val r = rectOf(l, b)
            val d = minOf(r.width(), r.height())
            return android.graphics.RectF(r.centerX() - d / 2, r.centerY() - d / 2, r.centerX() + d / 2, r.centerY() + d / 2)
        }
        val p = panel ?: return android.graphics.RectF()
        val size = context.dp(44).toFloat()
        val cx = (p.left + p.right) / 2f; val cy = (p.top + p.bottom) / 2f
        return when (side) {
            Side.TOP -> android.graphics.RectF(cx - size / 2, p.top.toFloat(), cx + size / 2, p.top + size)
            Side.BOTTOM -> android.graphics.RectF(cx - size / 2, p.bottom - size, cx + size / 2, p.bottom.toFloat())
            Side.LEFT -> android.graphics.RectF(p.left.toFloat(), cy - size / 2, p.left + size, cy + size / 2)
            Side.RIGHT -> android.graphics.RectF(p.right - size, cy - size / 2, p.right.toFloat(), cy + size / 2)
        }
    }

    private fun rectOf(l: View, v: View): android.graphics.RectF {
        val a = IntArray(2).also { v.getLocationOnScreen(it) }
        val b = IntArray(2).also { l.getLocationOnScreen(it) }
        return android.graphics.RectF((a[0] - b[0]).toFloat(), (a[1] - b[1]).toFloat(), (a[0] - b[0] + v.width).toFloat(), (a[1] - b[1] + v.height).toFloat())
    }

    /**
     * The panel's glass. At progress 0 it is the grid button's own outline at [origin]; it
     * fades in as it lifts away and opens into the panel, corners relaxing from round to the
     * panel's radius. Content is clipped to the same shape.
     */
    private inner class LiquidPanel(private val finish: Finish) : FrameLayout(context) {
        var origin = android.graphics.RectF()
        var progress = 1f
        val inset = context.dp(10).toFloat()
        private val path = android.graphics.Path()
        // Adaptive finishes take their tone from the screen beneath (setBackdrop); fixed finishes keep theirs
        var tone = if (finish.adaptive) (faceFor(finish, 0xFF1A1F1C.toInt(), false).fill and 0x00FFFFFF) or ((if (blurSupported) 0xE0 else 0xF5) shl 24) else finish.fill
        var edgeColour = if (finish.adaptive) faceFor(finish, 0xFF1A1F1C.toInt(), false).edge else 0x33D9BB86
        private val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        // One hairline of champagne: the edge of the glass, never a border
        private val edge = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE; strokeWidth = context.dp(1).toFloat()
        }
        private val r = android.graphics.RectF()

        private val lacca = Laccatura(context)

        init { setWillNotDraw(false); clipChildren = true }

        // The grid wears the bar's material too, lit the same way (Laccatura)
        override fun onAttachedToWindow() { super.onAttachedToWindow(); if (Laccatura.paints(finish)) Luce.watch(this) }
        override fun onDetachedFromWindow() { Luce.unwatch(this); super.onDetachedFromWindow() }

        override fun dispatchDraw(canvas: Canvas) {
            val p = getChildAt(0) ?: return
            val full = android.graphics.RectF(p.left.toFloat(), p.top.toFloat(), p.right.toFloat(), p.bottom.toFloat())
            val t = progress.coerceIn(0f, 1f)
            // One clean shape lifts off the grid button and opens into the panel. Every edge
            // rides the same curve; the far edge runs a step ahead and the near edge a step
            // behind, which is all the "pour" there is. No drop, no neck, no overshoot.
            val far = Curves.OPEN.getInterpolation((t * 1.12f).coerceAtMost(1f))
            val near = Curves.OPEN.getInterpolation(((t - 0.08f) / 0.92f).coerceIn(0f, 1f))
            val cross = Curves.OPEN.getInterpolation(((t - 0.03f) / 0.97f).coerceIn(0f, 1f))
            fun mix(a: Float, b: Float, f: Float) = a + (b - a) * f
            r.left = mix(origin.left, full.left, when (side) { Side.RIGHT -> far; Side.LEFT -> near; else -> cross })
            r.right = mix(origin.right, full.right, when (side) { Side.LEFT -> far; Side.RIGHT -> near; else -> cross })
            r.top = mix(origin.top, full.top, when (side) { Side.BOTTOM -> far; Side.TOP -> near; else -> cross })
            r.bottom = mix(origin.bottom, full.bottom, when (side) { Side.TOP -> far; Side.BOTTOM -> near; else -> cross })
            val radius = mix(origin.width() / 2f, cornerPx, cross)

            path.reset()
            path.addRoundRect(r, radius, radius, android.graphics.Path.Direction.CW)
            // The glass fades in as it leaves the button, so nothing dark ever sits on it
            val a = (t / 0.22f).coerceAtMost(1f)
            val layer = if (a < 1f) canvas.saveLayerAlpha(null, (a * 255).toInt()) else -1
            fill.color = tone
            edge.color = edgeColour
            canvas.drawPath(path, fill)
            lacca.paint(canvas, r, radius, false, finish, lightNow ?: false, shape = path)
            if (!(finish == Finish.SMOKE)) canvas.drawPath(path, edge)
            canvas.save()
            canvas.clipPath(path)
            super.dispatchDraw(canvas)
            canvas.restore()
            if (layer >= 0) canvas.restoreToCount(layer)
        }
    }

    /**
     * 31 Oct 2026: opening the grid moments after its windows were rebuilt could leave it
     * untouchable, so a scroll went to the app behind. A new window is not yet attached for a
     * frame or two, and this used to skip it then. The window manager takes the change as soon
     * as the window has been added, so it is applied at once, and checked again once drawn.
     */
    private fun setTouchable(on: Boolean) {
        listOf(scrim, panelHost).forEach { v ->
            if (v == null) return@forEach
            val lp = v.layoutParams as? WindowManager.LayoutParams ?: return@forEach
            lp.flags = if (on) lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            else lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            runCatching { wm.updateViewLayout(v, lp) }
        }
    }

    private fun ensureTouchable() {
        val stuck = listOf(scrim, panelHost).any { v ->
            val lp = v?.layoutParams as? WindowManager.LayoutParams
            lp != null && lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0
        }
        if (stuck) setTouchable(true)
    }

    private fun params(w: Int, h: Int, gravity: Int, y: Int) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
        PixelFormat.TRANSLUCENT,
    ).apply {
        this.gravity = gravity
        this.y = y
        setFitInsetsTypes(0)
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }

    private inner class Adapter(private val finish: Finish, private val iconPx: Int, private val rowH: Int) : RecyclerView.Adapter<Holder>() {
        /** The labels' ink: follows the panel's face as it adapts. */
        var ink: Int = if (finish.adaptive) faceFor(finish, 0xFF1A1F1C.toInt(), false).ink else finish.ink
            set(v) {
                field = v
                grid?.let { g -> for (i in 0 until g.childCount) (g.getChildViewHolder(g.getChildAt(i)) as? Holder)?.label?.let { inked(it, v) } }
            }
        private var all: List<AppEntry> = emptyList()
        private var items: List<AppEntry> = emptyList()
        private val well = { android.graphics.drawable.GradientDrawable().apply { cornerRadius = context.dp(18).toFloat(); setColor((ink and 0x00FFFFFF) or 0x1C000000) } }

        @SuppressLint("NotifyDataSetChanged")
        fun submit(list: List<AppEntry>) { all = list; items = Find.among(all, query) { it.label }; notifyDataSetChanged() }

        /** Keeps the apps that answer [q], best first, and says how many there are. */
        fun look(q: String): Int {
            val was = items; val now = Find.among(all, q) { it.label }
            items = now
            androidx.recyclerview.widget.DiffUtil.calculateDiff(object : androidx.recyclerview.widget.DiffUtil.Callback() {
                override fun getOldListSize() = was.size
                override fun getNewListSize() = now.size
                override fun areItemsTheSame(a: Int, b: Int) = was[a].pkg == now[b].pkg
                // The first answer is drawn differently, so an app that takes or leaves that place is drawn again
                override fun areContentsTheSame(a: Int, b: Int) = a != 0 && b != 0
            }).dispatchUpdatesTo(this)
            return now.size
        }

        fun names() = items.map { it.label }
        fun first() = items.firstOrNull()

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val icon = ImageView(context).apply { layoutParams = LinearLayout.LayoutParams(iconPx, iconPx) }
            // Clearer labels (3 Dec 2026): a size up, a weight heavier and a touch more air
            // between letters, so a name reads at a glance over the glass
            val label = TextView(context).apply {
                textSize = 12.5f
                typeface = Kit.sans(context, 500)
                letterSpacing = 0.02f
                inked(this, ink)
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(context.dp(2), context.dp(8), context.dp(2), 0)
            }
            val cell = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, context.dp(8), 0, 0)
                // Every row the same height, so rows keep the bar's rhythm
                layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, rowH)
                addView(icon); addView(label)
            }
            return Holder(cell, icon, label)
        }

        override fun onBindViewHolder(h: Holder, position: Int) {
            val app = items[position]
            h.icon.setImageDrawable(apps.icon(app.pkg))
            h.label.text = app.label
            inked(h.label, ink)
            h.label.alpha = labelDetail
            // The one Enter opens
            h.itemView.background = if (position == 0 && query.isNotBlank()) well() else null
            h.itemView.contentDescription = app.label
            h.itemView.setOnClickListener {
                it.tick()
                drainTo = h.icon
                // The keyboard is out of the way before the app arrives
                dropKeys()
                h.icon.animate().scaleX(1.14f).scaleY(1.14f).setDuration(140).setInterpolator(Curves.OPEN).start()
                onOpenApp(app.pkg, h.icon)
            }
            h.itemView.setOnLongClickListener { it.thud(); armedPkg = app.pkg; onHoldApp(app.pkg, it); true }
        }
    }

    /**
     * A label in [ink]. Light ink over dark glass also gets a faint, tight shadow, so the
     * letters keep their edges against whatever colour the blurred screen lends the glass.
     */
    private fun inked(t: TextView, ink: Int) {
        t.setTextColor(ink)
        if (android.graphics.Color.luminance(ink) > 0.5f) t.setShadowLayer(context.dp(2).toFloat(), 0f, context.dp(0.5f).toFloat(), 0x8C000000.toInt())
        else t.setShadowLayer(0f, 0f, 0f, 0)
    }

    private class Holder(v: View, val icon: ImageView, val label: TextView) : RecyclerView.ViewHolder(v)
}
