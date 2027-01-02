package com.fergusonconsultancy.foldtaskbar

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.cerniera.kit.Kit

/**
 * All apps (Job 52): every app in a category, in two columns on the main screen and one on the cover, or A to Z with
 * the letters down the side. One search, by the thumb. Hidden apps wait behind a closed row at the end.
 */
@SuppressLint("ViewConstructor")
class HomeTray(private val home: HomeActivity) : LinearLayout(home) {
    private class Panel(val category: String, val view: View)

    private val body = LinearLayout(home).apply { orientation = HORIZONTAL }
    val scroll = ScrollView(home).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; clipToPadding = false
        // A short list rests at the foot, by the thumb
        addView(LinearLayout(home).apply { gravity = Gravity.BOTTOM; addView(body, LayoutParams(-1, -2)) }, FrameLayout.LayoutParams(-1, -2)) }
    private val rail = Rail(home) { l -> firstOf(l)?.let { v -> var y = 0; var p: View = v; while (p !== scroll) { y += p.top; p = p.parent as View }; scroll.smoothScrollTo(0, (y - home.dp(20)).coerceAtLeast(0)) } }
    private val middle = LinearLayout(home).apply { addView(scroll, LayoutParams(0, -1, 1f)); addView(rail, LayoutParams(home.dp(40), -1)) }
    private val byCategory = tab("Categories") { letters(false) }
    private val byLetter = tab("A to Z") { letters(true) }
    private val tabs = LinearLayout(home).apply {
        background = GradientDrawable().apply { cornerRadius = home.dp(29).toFloat(); setColor(0xFF0B0F0E.toInt()); setStroke(home.dp(1), 0x1FFFFFFF) }
        setPadding(home.dp(4), home.dp(4), home.dp(4), home.dp(4)); addView(byCategory, LayoutParams(0, -1, 1f)); addView(byLetter, LayoutParams(0, -1, 1f)) }
    private val field = SearchField(home, onBegin = {}, onQuery = { query = it; fill(); scroll.scrollTo(0, 0) }, onGo = { first?.performClick() })
    private val tools = LinearLayout(home)
    private val panels = ArrayList<Panel>()
    private var query = ""
    private var first: AppIcon? = null
    private var showHidden = false
    private var wide = false

    init {
        orientation = VERTICAL
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xF70B0F0E.toInt(), 0xF20E1311.toInt()))
        isClickable = true
        field.tint(Kit.Fixed.IVORY, Kit.Fixed.CHAMPAGNE)
        addView(middle, LayoutParams(-1, 0, 1f)); addView(tools, LayoutParams(-1, -2).apply { topMargin = home.dp(10) })
    }

    private fun tab(words: String, tap: () -> Unit) = TextView(home).apply { text = words; textSize = 15f; typeface = Kit.sans(home, 500); gravity = Gravity.CENTER; isClickable = true; isFocusable = true; setOnClickListener { it.tick(); tap() } }

    private fun letters(on: Boolean) { HomeStore.setByLetter(home, on); field.edit.setText(""); fill(); scroll.scrollTo(0, 0) }

    /** Laid out for the width it has: the two columns and the tools in one line, or all in one column. */
    fun shape(wide: Boolean) {
        if (this.wide != wide || tools.childCount == 0) {
            this.wide = wide; tools.removeAllViews(); tools.orientation = if (wide) HORIZONTAL else VERTICAL
            tools.addView(tabs, if (wide) LayoutParams(home.dp(230), home.dp(58)) else LayoutParams(-1, home.dp(56)))
            tools.addView(field, if (wide) LayoutParams(0, home.dp(58), 1f).apply { leftMargin = home.dp(12) } else LayoutParams(-1, home.dp(54)).apply { topMargin = home.dp(8) })
        }
        fill()
    }

    /** Made ready beforehand (Root's slide must never wait for it), so opening only clears what was left from last time. */
    fun opened() { val left = showHidden || query.isNotEmpty(); showHidden = false; query = ""; if (field.edit.text.isNotEmpty()) field.edit.setText("") else if (left || body.childCount == 0) fill(); scroll.scrollTo(0, 0) }
    fun closed() { field.edit.clearFocus(); home.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0) }

    fun fill() {
        body.removeAllViews(); panels.clear(); first = null
        val hidden = HomeStore.hidden(home); val all = home.apps.all(); val on = all.filter { it.pkg !in hidden }
        val alpha = HomeStore.byLetter(home)
        mark(byCategory, !alpha); mark(byLetter, alpha)
        rail.visibility = if (alpha && query.isBlank()) View.VISIBLE else View.GONE
        when {
            query.isNotBlank() -> {
                // Within each kind of match, what he opens most comes first
                val hits = Find.among(on.sortedByDescending { HomeStore.uses(home, it.pkg) }, query) { it.label }.take(20)
                if (hits.isEmpty()) body.addView(TextView(home).apply { text = "No app by that name"; textSize = 17f; typeface = Kit.sans(home, 400); setTextColor(0xFFB9B7AC.toInt()); setPadding(home.dp(10), home.dp(20), 0, 0) })
                else { val g = grid(hits, if (wide) 8 else 4); first = g.getChildAt(0) as? AppIcon; body.addView(g, LayoutParams(0, -2, 1f)) }
            }
            alpha -> {
                body.addView(grid(on, if (wide) 8 else 4), LayoutParams(0, -2, 1f))
                rail.letters = on.map { letter(it) }.distinct()
            }
            else -> {
                val filed = HomeStore.filed(home); val by = on.groupBy { HomeStore.categoryOf(home, it.pkg, filed) }
                val order = HomeRules.CATEGORIES + HomeStore.ownCategories(home); val named = order + (by.keys - order.toSet())
                val cols = List(if (wide) 2 else 1) { i -> LinearLayout(home).apply { orientation = VERTICAL; body.addView(this, LayoutParams(0, -2, 1f).apply { if (i > 0) leftMargin = home.dp(14) }) } }
                val tall = IntArray(cols.size); val per = if (wide) 5 else 4
                fun put(name: String, v: View, rows: Int) { val i = tall.indices.minBy { tall[it] }; tall[i] += rows * 10 + 7; panels += Panel(name, v); cols[i].addView(v, LayoutParams(-1, -2).apply { bottomMargin = home.dp(14) }) }
                for (name in named) { val apps = by[name].orEmpty(); if (apps.isEmpty() && name !in HomeStore.ownCategories(home)) continue
                    put(name, panel(name, null, apps, per), (apps.size + per - 1) / per) }
                val gone = all.filter { it.pkg in hidden }
                if (gone.isNotEmpty() || home.carrying != null) put(HomeRules.HIDDEN,
                    if (showHidden && gone.isNotEmpty()) panel(HomeRules.HIDDEN, "Hold one to bring it back", gone, per)
                    else TextView(home).apply {
                        text = if (gone.isEmpty()) "Hidden  ·  carry an app here" else "Hidden  ·  ${gone.size} ${if (gone.size == 1) "app" else "apps"}"
                        textSize = 15f; typeface = Kit.sans(home, 450); setTextColor(0xFFB9B7AC.toInt()); gravity = Gravity.CENTER_VERTICAL; minHeight = home.dp(54); setPadding(home.dp(20), 0, home.dp(20), 0)
                        background = glass(home, 26f); isClickable = true; isFocusable = true; setOnClickListener { it.tick(); showHidden = true; fill() } }, 1)
            }
        }
    }

    private fun mark(t: TextView, on: Boolean) { t.isSelected = on; t.setTextColor(if (on) Kit.Fixed.IVORY else 0xFFB9B7AC.toInt())
        t.background = if (on) GradientDrawable().apply { cornerRadius = home.dp(25).toFloat(); setColor(0xFF2A332F.toInt()); setStroke(home.dp(1), 0x66D9BB86) } else null }

    private fun letter(a: AppEntry): Char = a.label.trim().firstOrNull()?.uppercaseChar()?.let { if (it.isLetter()) it else '#' } ?: '#'
    private fun firstOf(l: Char): View? { val g = body.getChildAt(0) as? ViewGroup ?: return null; return (0 until g.childCount).map { g.getChildAt(it) }.firstOrNull { it is AppIcon && letter(it.app) == l } }

    private fun grid(apps: List<AppEntry>, cols: Int) = Cells(home, cols).apply { apps.forEach { addView(home.icon(it, 54, Kit.Fixed.IVORY, tray = true)) }; setPadding(0, home.dp(8), 0, home.dp(8)) }

    private fun panel(name: String, note: String?, apps: List<AppEntry>, cols: Int) = LinearLayout(home).apply {
        orientation = VERTICAL; background = glass(home, 26f); setPadding(home.dp(8), home.dp(13), home.dp(8), home.dp(15)); clipChildren = false; clipToPadding = false
        addView(LinearLayout(home).apply { gravity = Gravity.BOTTOM; setPadding(home.dp(10), 0, home.dp(10), home.dp(11))
            addView(TextView(home).apply { text = name; textSize = 24f; typeface = Kit.display(home); setTextColor(Kit.Fixed.CHAMPAGNE); isAccessibilityHeading = true }, LayoutParams(0, -2, 1f))
            if (note != null) addView(TextView(home).apply { text = note; textSize = 14f; typeface = Kit.sans(home, 400); setTextColor(0xFFB9B7AC.toInt()) }) })
        addView(if (apps.isEmpty()) TextView(home).apply { text = "Carry an app here"; textSize = 15f; typeface = Kit.sans(home, 400); setTextColor(0xFFB9B7AC.toInt()); setPadding(home.dp(10), 0, 0, 0) }
            else Cells(home, cols).apply { apps.forEach { addView(home.icon(it, 52, Kit.Fixed.IVORY, tray = true)) } })
    }

    /** The category whose panel is at [x],[y] on the screen, lit; null for none. */
    fun under(x: Float, y: Float): String? {
        val at = IntArray(2); var hit: String? = null
        for (p in panels) { p.view.getLocationOnScreen(at); val on = x >= at[0] && x < at[0] + p.view.width && y >= at[1] && y < at[1] + p.view.height
            if (on) hit = p.category; p.view.background = glass(home, 26f, lit = on) }
        return hit
    }
    fun unlight() = panels.forEach { it.view.background = glass(home, 26f) }

    /** Only in the category view can an app be carried to another. */
    val sorting get() = query.isBlank() && !HomeStore.byLetter(home)
    fun atTop() = scroll.scrollY == 0
    val typing get() = field.edit.isFocused
    /** Tests: where the panels stand. */
    val search: View get() = this.field.edit
    val asking get() = query
    fun names() = panels.map { it.category }
}

/** Every widget on the phone, by app, to choose one for a place. */
@SuppressLint("ViewConstructor")
class WidgetPicker(context: Context, title: String, rows: List<Triple<String, String, android.graphics.drawable.Drawable?>>, pick: (Int) -> Unit, close: () -> Unit) : LinearLayout(context) {
    init {
        orientation = VERTICAL; isClickable = true; setBackgroundColor(0xF70B0F0E.toInt())
        addView(LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(context.dp(10), 0, 0, context.dp(8))
            addView(TextView(context).apply { text = title; textSize = 30f; typeface = Kit.display(context); setTextColor(Kit.Fixed.IVORY); isAccessibilityHeading = true }, LayoutParams(0, -2, 1f))
            addView(TextView(context).apply { text = "Close"; textSize = 16f; typeface = Kit.sans(context, 500); setTextColor(Kit.Fixed.CHAMPAGNE); gravity = Gravity.CENTER; minWidth = context.dp(72); minHeight = context.dp(48); setOnClickListener { close() } }) })
        addView(ScrollView(context).apply { addView(LinearLayout(context).apply { orientation = VERTICAL
            rows.forEachIndexed { i, (name, app, icon) -> addView(LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = context.dp(64); setPadding(context.dp(10), 0, context.dp(10), 0); isClickable = true; isFocusable = true
                contentDescription = "$name, $app"; setOnClickListener { it.tick(); pick(i) }
                addView(android.widget.ImageView(context).apply { setImageDrawable(icon) }, LayoutParams(context.dp(42), context.dp(42)).apply { rightMargin = context.dp(16) })
                addView(LinearLayout(context).apply { orientation = VERTICAL
                    addView(TextView(context).apply { text = name; textSize = 17f; typeface = Kit.sans(context, 450); setTextColor(Kit.Fixed.IVORY) })
                    addView(TextView(context).apply { text = app; textSize = 14f; typeface = Kit.sans(context, 400); setTextColor(0xFFB9B7AC.toInt()) }) }) }) }
        }) }, LayoutParams(-1, 0, 1f))
    }
}
