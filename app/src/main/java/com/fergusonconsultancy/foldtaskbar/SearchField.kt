package com.fergusonconsultancy.foldtaskbar

import com.cerniera.kit.*
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout

/**
 * The search field of the all-apps grid (Job 9, 27 Dec 2026): a channel pressed into the grid's own glass,
 * on the edge nearest the bar, where the hand already is. [onBegin] is asked for the keyboard on the first
 * touch; the grid's window takes no typing until then.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class SearchField(context: Context, private val onBegin: () -> Unit, private val onQuery: (String) -> Unit, private val onGo: () -> Unit) : LinearLayout(context) {

    private val channel = GradientDrawable().apply { cornerRadius = context.dp(24).toFloat() }
    private val lens = Mark(context, cross = false)
    private val clear: Mark = Mark(context, cross = true).apply {
        contentDescription = "Clear search"
        visibility = GONE
        setOnClickListener { it.tick(); edit.setText("") }
    }
    val edit: EditText = EditText(context).apply {
        background = null
        hint = "Search apps"
        textSize = 16f
        typeface = Kit.sans(context, 500)
        setSingleLine()
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, context.dp(8), 0)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        // Never the keyboard's own full screen page, which would cover the grid it searches
        imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                clear.visibility = if (s.isNullOrEmpty()) GONE else VISIBLE
                onQuery(s?.toString().orEmpty())
            }
        })
        setOnEditorActionListener { _, action, e ->
            val go = action == EditorInfo.IME_ACTION_GO || (e?.keyCode == KeyEvent.KEYCODE_ENTER && e.action == KeyEvent.ACTION_DOWN)
            if (go) onGo()
            go || e?.keyCode == KeyEvent.KEYCODE_ENTER
        }
        setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) onBegin(); false }
        // A screen reader's double tap arrives as a click, with no touch before it
        setOnClickListener { onBegin() }
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = channel
        val h = context.dp(HEIGHT_DP)
        addView(lens, LayoutParams(h, h))
        addView(edit, LayoutParams(0, h, 1f))
        addView(clear, LayoutParams(h, h))
        lens.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        lens.setOnClickListener { onBegin() }
    }

    /** The field wears the grid's ink and light, as they stand over the screen behind. */
    fun tint(ink: Int, glow: Int) {
        fun ink(a: Int) = (ink and 0x00FFFFFF) or (a shl 24)
        channel.setColor(ink(0x17)); channel.setStroke(context.dp(1), ink(0x38))
        edit.setTextColor(ink or 0xFF000000.toInt()); edit.setHintTextColor(ink(0xC4))
        edit.highlightColor = (glow and 0x00FFFFFF) or 0x55000000
        edit.textCursorDrawable = GradientDrawable().apply { setColor(glow or 0xFF000000.toInt()); setSize(context.dp(2), 0); cornerRadius = context.dp(1).toFloat() }
        lens.ink = ink(0xD0); clear.ink = ink(0xD0)
    }

    /** The lens, or the cross that clears: two marks in one hand's line, 48 dp to the finger. */
    private class Mark(context: Context, private val cross: Boolean) : View(context) {
        var ink = 0; set(v) { field = v; invalidate() }
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = context.dp(1.8f).toFloat() }
        override fun onDraw(c: Canvas) {
            pen.color = ink
            val d = resources.displayMetrics.density; val x = width / 2f; val y = height / 2f
            if (cross) { val a = 5f * d; c.drawLine(x - a, y - a, x + a, y + a, pen); c.drawLine(x - a, y + a, x + a, y - a, pen) }
            else { val r = 5.6f * d; c.drawCircle(x - 1.6f * d, y - 1.6f * d, r, pen); val k = r * 0.7071f - 1.6f * d; c.drawLine(x + k, y + k, x + k + 4.4f * d, y + k + 4.4f * d, pen) }
        }
    }

    companion object { const val HEIGHT_DP = 48 }
}
