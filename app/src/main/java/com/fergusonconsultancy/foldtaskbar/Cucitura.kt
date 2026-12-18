package com.fergusonconsultancy.foldtaskbar

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.media.AudioManager
import android.media.session.MediaController
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.text.TextPaint
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.cerniera.kit.Kit
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Cucitura, "seam" (18 Dec 2026): the crease is a control the hand can already feel. While
 * something plays on the open main screen, a fingertip run along the crease turns the volume or
 * moves through the video or track, with a detent at every step.
 *
 * - Upright, the lower third of the crease is volume and the upper third scrubs; turned, the left
 *   third and the right. The middle third, and everything off the crease, belong to the app.
 * - Up, or right, is always more: louder, or later. One rule for a hand working blind.
 * - In a full-screen film a slide takes the crease at once. Over anything else a finger rests on it
 *   first (one tick says it has hold), so a scroll that begins on the crease is still a scroll.
 * - A tap, or a flick, that was not meant for the crease is handed on to the app beneath.
 * - Nothing playing: the strips do not exist.
 *
 * It is drawn as what it is named for: a saddle stitch in champagne thread along the fold, each
 * stitch lying down as the hand passes its detent.
 */
class Cucitura(private val service: AccessibilityService, private val wm: WindowManager) {

    /** Where the seam lies, and what it would act on. */
    data class Place(
        val upright: Boolean, val crease: Int,
        val volume: IntRange?, val scrub: IntRange?,
        val film: Boolean, val screen: Rect,
    )

    private val main = Handler(Looper.getMainLooper())
    private val audio = service.getSystemService(AudioManager::class.java)
    private val d = service.resources.displayMetrics.density
    private fun dp(v: Float) = v * service.resources.displayMetrics.density

    private var place: Place? = null
    private val strips = mutableListOf<Strip>()
    private var seam: SeamView? = null
    private var held = false
    private var hintedAt = -HINT_AGAIN_MS

    /** Who is playing, asked afresh each time a finger lands. */
    var playing: () -> MediaController? = { null }

    // ---- Being there, and not --------------------------------------------------------------

    /** Main thread, cheap when nothing has changed. A finger on the seam is never interrupted. */
    fun lay(p: Place?) {
        if (held) return          // looked at again as it lifts (recheck)
        if (p == place) return
        val arriving = place == null && p != null
        strips.forEach(::remove); strips.clear()
        place = p
        if (p == null) { seam?.let { it.leave { drop(it) } }; return }
        if (p.volume == null && p.scrub == null) return
        p.volume?.let { strips += strip(p, it, true) }
        p.scrub?.let { strips += strip(p, it, false) }
        EventLog.add(service, "Cucitura: the crease answers (${if (p.film) "full-screen film, slide at once" else "rest, then slide"}; ${listOfNotNull(p.volume?.let { "volume" }, p.scrub?.let { "scrub" }).joinToString(" and ")})")
        if (arriving) introduce(p)
    }

    /** Gone this frame: the phone is folding, or locked. */
    fun drop() {
        strips.forEach { it.abandon(); remove(it) }; strips.clear()
        held = false; place = null
        seam?.let(::drop)
    }

    private fun drop(v: SeamView) { remove(v); if (seam === v) seam = null }
    private fun remove(v: View) { runCatching { wm.removeViewImmediate(v) } }

    private fun params(x: Int, y: Int, w: Int, h: Int, touch: Boolean) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (touch) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        this.x = x; this.y = y
        setFitInsetsTypes(0)
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        title = if (touch) "Cucitura strip" else "Cucitura seam"
    }

    private fun strip(p: Place, zone: IntRange, volume: Boolean): Strip {
        val v = Strip(p, zone, volume)
        // A little wider in the dark of a film, where the hand has only the fold to go by
        val half = dp(if (p.film) 17f else 12f).roundToInt()
        val len = zone.last - zone.first
        val lp = if (p.upright) params(p.crease - half, zone.first, half * 2, len, true)
        else params(zone.first, p.crease - half, len, half * 2, true)
        runCatching { wm.addView(v, lp) }.onFailure { EventLog.add(service, "Cucitura: no strip, ${it.javaClass.simpleName}") }
        return v
    }

    private fun showSeam(p: Place): SeamView {
        seam?.let { if (it.place == p && it.isAttachedToWindow) return it; drop(it) }
        val v = SeamView(service, p)
        val b = v.bounds
        runCatching { wm.addView(v, params(b.left, b.top, b.width(), b.height(), false)) }
        seam = v
        return v
    }

    /** The first few times, the seam sews itself in as the media starts, so the hand knows where it is. */
    private fun introduce(p: Place) {
        val now = SystemClock.uptimeMillis()
        if (now - hintedAt < HINT_AGAIN_MS || Prefs.cucituraShown(service) >= HINTS) return
        hintedAt = now
        Prefs.countCucituraShown(service)
        val v = showSeam(p)
        v.sew { if (!held) drop(v) }
    }

    // ---- The hand ---------------------------------------------------------------------------

    @SuppressLint("ViewConstructor")
    private inner class Strip(val p: Place, val zone: IntRange, val volume: Boolean) : View(service) {
        private var downX = 0f; private var downY = 0f; private var downAt = 0L
        private var lastT = 0L; private var lastAlong = 0f
        private var state = 0            // 0 idle, 1 deciding, 2 taken, 3 passing on
        private val trail = Path()
        private var grip: Grip? = null
        private val slop = dp(8f)
        private val rest = Runnable { if (state == 1) take(0f) }
        private var takenAt = 0f

        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }

        /** Along the crease, up or right being more. */
        private fun along(e: MotionEvent) = if (p.upright) downY - e.rawY else e.rawX - downX
        private fun across(e: MotionEvent) = if (p.upright) e.rawX - downX else e.rawY - downY

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; downAt = SystemClock.uptimeMillis()
                    trail.reset(); trail.moveTo(max(0f, downX), max(0f, downY))
                    state = 1
                    if (!p.film) main.postDelayed(rest, CucituraRules.REST_MS)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (state == 1 || state == 3) trail.lineTo(max(0f, e.rawX), max(0f, e.rawY))
                    if (state == 1) when (CucituraRules.intent(p.film, along(e), across(e), slop, 0)) {
                        CucituraRules.Intent.TAKE -> take(along(e))
                        CucituraRules.Intent.PASS -> { main.removeCallbacks(rest); state = 3 }
                        CucituraRules.Intent.WAIT -> Unit
                    }
                    if (state == 2) {
                        val now = SystemClock.uptimeMillis()
                        val a = along(e)
                        if (now > lastT) seam?.speed(abs(a - lastAlong) / d / (now - lastT))
                        lastT = now; lastAlong = a
                        grip?.move(a - takenAt, this)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    main.removeCallbacks(rest)
                    val ms = SystemClock.uptimeMillis() - downAt
                    val g = grip
                    when {
                        state == 3 -> passOn(trail, ms)
                        // Never slid: a tap, meant for whatever is beneath
                        ms < CucituraRules.TAP_MS && (g == null || !g.moved) -> passOn(Path().apply { moveTo(max(0f, downX), max(0f, downY)) }, ms.coerceAtLeast(40))
                    }
                    release(finished = true)
                }
                MotionEvent.ACTION_CANCEL -> { main.removeCallbacks(rest); release(finished = false) }
            }
            return true
        }

        private fun take(at: Float) {
            main.removeCallbacks(rest)
            val g = if (volume) volumeGrip(p) else scrubGrip(p)
            if (g == null) { state = 3; return }
            state = 2; held = true; grip = g; takenAt = at; lastAlong = at; lastT = SystemClock.uptimeMillis()
            feel(Feel.HOLD, this)
            g.show()
        }

        private fun release(finished: Boolean) {
            val g = grip
            grip = null; state = 0
            if (g != null) {
                g.end(finished)
                seam?.let { v -> v.leave { if (!held) drop(v) } }
            }
            if (held) { held = false; recheck() }
        }

        fun abandon() { main.removeCallbacks(rest); grip?.end(false); grip = null; state = 0 }
    }

    /** Whatever changed while the finger was down is applied now, through the bar's own check. */
    var recheck: () -> Unit = {}

    // ---- What is turned ---------------------------------------------------------------------

    private abstract inner class Grip(val detents: CucituraRules.Detents) {
        var moved = false; private set
        abstract fun show()
        abstract fun at(index: Int)
        open fun end(finished: Boolean) = Unit

        fun move(travel: Float, v: View) {
            val click = detents.move(travel)
            if (click == CucituraRules.Detents.Click.NONE) return
            moved = true
            at(detents.index)
            feel(when {
                click == CucituraRules.Detents.Click.END -> Feel.END
                detents.index % 5 == 0 -> Feel.FIFTH
                else -> Feel.STEP
            }, v)
            show()
        }
    }

    private fun volumeGrip(p: Place): Grip? {
        // Cast to a speaker or a television, the session carries its own volume
        val remote = playing()?.takeIf { it.playbackInfo?.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE }
        val most = remote?.playbackInfo?.maxVolume ?: audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val least = if (remote != null) 0 else audio.getStreamMinVolume(AudioManager.STREAM_MUSIC)
        val start = remote?.playbackInfo?.currentVolume ?: audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (most <= least || (remote == null && audio.isVolumeFixed)) return null
        val unit = CucituraRules.volumeUnit(most)
        val down = (start - least + unit - 1) / unit
        val up = (most - start + unit - 1) / unit
        return object : Grip(CucituraRules.Detents(dp(14f), -down, up)) {
            var level = start
            override fun at(index: Int) {
                val want = (start + index * unit).coerceIn(least, most)
                runCatching {
                    if (remote != null) { remote.setVolumeTo(want, 0); level = want }
                    else {
                        audio.setStreamVolume(AudioManager.STREAM_MUSIC, want, 0)
                        // Android may hold it lower (its hearing safety limit): show what is true
                        level = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                    }
                }
            }
            override fun show() {
                val part = (level - least) / (most - least).toFloat()
                val pct = (part * 100).roundToInt()
                showSeam(p).turn(true, part, if (pct == 0) "Off" else "$pct%", "VOLUME", "100%",
                    ((most - least) / unit.toFloat()).roundToInt())
            }
            override fun end(finished: Boolean) { if (moved) log("volume $start to $level of $most") }
        }
    }

    private fun scrubGrip(p: Place): Grip? {
        val m = playing() ?: return null
        val length = NowPlaying.length(m)
        if (length <= 0 || !NowPlaying.seekable(m)) return null
        val start = NowPlaying.position(m).coerceIn(0, length)
        val step = CucituraRules.scrubStepMs(length)
        val range = CucituraRules.clampSteps(start, length, step)
        return object : Grip(CucituraRules.Detents(dp(11f), range.first, range.last)) {
            var to = start
            var sent = start
            // The picture follows when the hand pauses, rather than being asked for at every detent
            val follow = Runnable { send() }
            fun send() { if (to != sent) { sent = to; runCatching { m.transportControls.seekTo(to) } } }
            override fun at(index: Int) {
                to = (start + index * step).coerceIn(0, max(0, length - 1000))
                main.removeCallbacks(follow); main.postDelayed(follow, FOLLOW_MS)
            }
            override fun show() {
                showSeam(p).turn(false, to / length.toFloat(), CucituraRules.clock(to),
                    if (to == start) "OF ${CucituraRules.clock(length)}" else CucituraRules.moved(to - start),
                    CucituraRules.clock(length).replace(Regex("\\d"), "0"), 0)
            }
            override fun end(finished: Boolean) {
                main.removeCallbacks(follow)
                if (finished) send()
                if (moved) log("scrub ${CucituraRules.clock(start)} to ${CucituraRules.clock(sent)} in ${m.packageName}")
            }
        }
    }

    private fun log(s: String) { EventLog.add(service, "Cucitura: $s"); android.util.Log.i("Cucitura", s) }

    // ---- What the hand feels ----------------------------------------------------------------

    private enum class Feel(val primitive: Int, val scale: Float, val plain: Int) {
        HOLD(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.4f, HapticFeedbackConstants.CONTEXT_CLICK),
        STEP(VibrationEffect.Composition.PRIMITIVE_TICK, 0.75f, HapticFeedbackConstants.CLOCK_TICK),
        FIFTH(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.7f, HapticFeedbackConstants.KEYBOARD_TAP),
        END(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f, HapticFeedbackConstants.LONG_PRESS),
    }

    private val vibrator by lazy { service.getSystemService(VibratorManager::class.java).defaultVibrator }
    private val fine by lazy {
        runCatching { vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK, VibrationEffect.Composition.PRIMITIVE_TICK) }.getOrDefault(false)
    }

    private fun feel(f: Feel, v: View) {
        if (Build.VERSION.SDK_INT >= 33 && fine) runCatching {
            vibrator.vibrate(VibrationEffect.startComposition().addPrimitive(f.primitive, f.scale).compose(),
                VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
        }.onSuccess { return }
        v.performHapticFeedback(f.plain)
    }

    // ---- Not for the crease -----------------------------------------------------------------

    /** Hands a touch on to the app beneath: the strips let go for as long as it takes to repeat it. */
    private fun passOn(path: Path, ms: Long) {
        val mine = strips.toList()
        fun touchable(on: Boolean) = mine.forEach { v ->
            if (v in strips) runCatching {
                val lp = v.layoutParams as WindowManager.LayoutParams
                lp.flags = if (on) lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                else lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                wm.updateViewLayout(v, lp)
            }
        }
        touchable(false)
        val back = Runnable { touchable(true) }
        val length = ms.coerceIn(40, 1500)
        main.postDelayed({
            val g = runCatching { GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(Path(path), 0, length)).build() }.getOrNull()
            val sent = g != null && runCatching {
                service.dispatchGesture(g, object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(x: GestureDescription?) { main.removeCallbacks(back); back.run(); android.util.Log.i("Cucitura", "passed on to the app") }
                    override fun onCancelled(x: GestureDescription?) { main.removeCallbacks(back); back.run(); android.util.Log.i("Cucitura", "pass on cancelled") }
                }, main)
            }.getOrDefault(false)
            if (!sent) { back.run(); android.util.Log.i("Cucitura", "pass on refused") }
        }, 34)
        main.postDelayed(back, 34 + length + 600)
    }

    companion object {
        /** The seam shows itself this many times, then keeps covert: the crease is enough. */
        const val HINTS = 5
        const val HINT_AGAIN_MS = 60_000L
        /** How long the hand pauses before the picture catches up with it. */
        const val FOLLOW_MS = 160L
    }
}

/**
 * The seam as it is seen: a champagne saddle stitch along the fold, in a shallow groove pressed
 * into whatever is on screen, and a small plate saying where you are. Never takes a touch.
 */
@SuppressLint("ViewConstructor")
class SeamView(context: Context, val place: Cucitura.Place) : View(context) {
    private fun dp(v: Float) = v * resources.displayMetrics.density
    private val upright = place.upright

    private val number = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Kit.display(context); textSize = dp(30f); color = 0xFFF6F1E6.toInt() }
    private val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Kit.sans(context, 500); textSize = dp(10.5f); letterSpacing = 0.2f; color = Kit.Fixed.CHAMPAGNE }

    // Room across the fold for the plate on one side of it and the groove on the other
    private val reach = dp(if (upright) 216f else 124f)
    private val over = dp(24f)

    /** On the screen. */
    val bounds: Rect = run {
        val a = listOfNotNull(place.volume?.first, place.scrub?.first).min() - dp(12f).toInt()
        val b = listOfNotNull(place.volume?.last, place.scrub?.last).max() + dp(12f).toInt()
        if (upright) Rect((place.crease - reach).toInt(), a, (place.crease + over).toInt(), b)
        else Rect(a, (place.crease - reach).toInt(), b, (place.crease + over).toInt())
    }

    // ---- state ----
    private var show = 0f
    private var sewn = -1f              // the introduction's needle, 0..1, or -1
    private var volume = true
    private var part = 0f               // where the thread has got to, eased
    private var target = 0f
    private var fixed = 0               // stitches, one a detent, or 0 to fill the length
    private var big = ""; private var line = ""; private var widest = ""
    private var tug = 0f                // the last stitch being drawn tight
    private var hush = 0f               // Concentrato: how much the small line has fallen away
    private var pace = 0f
    private var anim: ValueAnimator? = null
    private var lastFrame = 0L
    private var leaving = false
    private var fresh = true

    private val thread = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; style = Paint.Style.STROKE }
    private val groove = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hole = Paint(Paint.ANTI_ALIAS_FLAG)
    private val plate = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1f) }
    private val box = RectF()

    private fun run(to: Float, ms: Long, end: () -> Unit = {}) {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(show, to).apply {
            duration = ms; interpolator = if (to > show) Curves.OPEN else Curves.CLOSE
            addUpdateListener { show = it.animatedValue as Float; invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                var stopped = false
                override fun onAnimationCancel(a: android.animation.Animator) { stopped = true }
                override fun onAnimationEnd(a: android.animation.Animator) { if (!stopped) end() }
            })
            start()
        }
    }

    /** A step has been taken (or the seam has just been taken hold of). */
    fun turn(volume: Boolean, part: Float, big: String, line: String, widest: String, stitches: Int) {
        val first = sewn >= 0f || leaving || fresh || this.volume != volume
        fresh = false
        this.volume = volume; this.big = big; this.line = line; this.widest = widest; fixed = stitches
        target = part.coerceIn(0f, 1f)
        if (first) { this.part = target; sewn = -1f; leaving = false; run(1f, 160) } else tug = 1f
        invalidate()
    }

    /** dp a millisecond, for Concentrato: a fast hand keeps only the figure. */
    fun speed(v: Float) { pace += (v - pace) * 0.3f; invalidate() }

    fun leave(end: () -> Unit) { leaving = true; sewn = -1f; run(0f, 320, end) }

    /** The introduction: a needle runs each third once, the names beside them, then it all sinks back. */
    fun sew(end: () -> Unit) {
        sewn = 0f; show = 1f
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2600; interpolator = null
            addUpdateListener {
                val t = it.animatedValue as Float
                sewn = Curves.OPEN.getInterpolation(min(1f, t / 0.45f))
                show = if (t < 0.82f) 1f else 1f - (t - 0.82f) / 0.18f
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                var stopped = false
                override fun onAnimationCancel(a: android.animation.Animator) { stopped = true }
                override fun onAnimationEnd(a: android.animation.Animator) { if (!stopped) end() }
            })
            start()
        }
    }

    override fun onDetachedFromWindow() { anim?.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrame == 0L) 16f else min(40f, (now - lastFrame).toFloat())
        lastFrame = now
        part += (target - part) * (1f - exp(-dt / 45f))
        tug *= exp(-dt / 70f)
        pace *= exp(-dt / 160f)
        hush += ((if (pace > 0.6f) 1f else 0f) - hush) * (1f - exp(-dt / 60f))

        if (sewn >= 0f) {
            place.volume?.let { seam(c, it, sewn, 0); label(c, it, "Volume", "SLIDE THE CREASE", "Volume") }
            place.scrub?.let { seam(c, it, sewn, 0); label(c, it, "Scrub", "SLIDE THE CREASE", "Scrub") }
        } else {
            (if (volume) place.volume else place.scrub)?.let { seam(c, it, part, fixed); label(c, it, big, line, widest) }
        }
        if (abs(target - part) > 0.0005f || tug > 0.01f || pace > 0.02f || hush > 0.01f) postInvalidateOnAnimation()
    }

    /** The stitches of one third, laid up to [upTo] of its length, bottom to top or left to right. */
    private fun seam(c: Canvas, zone: IntRange, upTo: Float, stitches: Int) {
        val from = (if (upright) zone.last - bounds.top else zone.first - bounds.left).toFloat()
        val len = (zone.last - zone.first).toFloat()
        val way = if (upright) -1f else 1f
        val n = if (stitches in 4..40) stitches else max(4, (len / dp(13f)).roundToInt())
        val pitch = len / n
        val x0 = reach                          // the fold, across

        fun px(a: Float, b: Float) = if (upright) x0 + b else from + way * a
        fun py(a: Float, b: Float) = if (upright) from + way * a else x0 + b

        // A leather welt let into the fold, as on a seat's piping: rolled edges that catch the light,
        // and a channel pressed down its middle for the thread. Solid, so the champagne reads on a
        // white page as well as in a dark film
        val g = dp(8f)
        val a0 = min(from, from + way * len) - dp(4f); val a1 = max(from, from + way * len) + dp(4f)
        if (upright) box.set(x0 - g, a0, x0 + g, a1) else box.set(a0, x0 - g, a1, x0 + g)
        groove.shader = null; groove.color = 0xFF000000.toInt(); groove.alpha = (70 * show).toInt()
        c.drawRoundRect(box.left - dp(1f), box.top, box.right + dp(1f), box.bottom + dp(1.6f), g, g, groove)
        groove.shader = if (upright) LinearGradient(x0 - g, 0f, x0 + g, 0f, LEATHER, LEATHER_AT, Shader.TileMode.CLAMP)
        else LinearGradient(0f, x0 - g, 0f, x0 + g, LEATHER, LEATHER_AT, Shader.TileMode.CLAMP)
        groove.alpha = (255 * show).toInt()
        c.drawRoundRect(box, g, g, groove)
        // The grain: creases too fine to count, only on the rolled shoulders, never in the channel
        hole.color = 0xFFFFF4E2.toInt(); hole.alpha = (20 * show).toInt()
        var q = a0 + g; var k0 = 0
        while (q < a1 - g) {
            val side = if (k0 % 2 == 0) -1f else 1f
            val b0 = side * dp(4.6f + (k0 * 7 % 5) * 0.42f)
            if (upright) c.drawOval(x0 + b0 - dp(0.35f), q, x0 + b0 + dp(0.35f), q + dp(1.1f), hole)
            else c.drawOval(q, x0 + b0 - dp(0.35f), q + dp(1.1f), x0 + b0 + dp(0.35f), hole)
            q += dp(0.8f + (k0 * 5 % 4) * 0.25f); k0++
        }
        rim.shader = null; rim.color = Kit.Fixed.CHAMPAGNE; rim.alpha = (64 * show).toInt()
        box.inset(dp(0.5f), dp(0.5f)); c.drawRoundRect(box, g, g, rim); rim.color = 0xFF000000.toInt()

        val at = upTo * n
        for (i in 0 until n) {
            val lit = (at - i).coerceIn(0f, 1f)
            // The stitch being drawn tight pulls its neighbours a hair towards it
            val off = (i + 0.5f) - at
            val pull = -tug * dp(2.4f) * (off / (1f + off * off))
            val s = (i + 0.16f) * pitch + pull; val e = (i + 0.84f) * pitch + pull
            val lean = dp(1.3f)
            // Needle holes: there before the thread is
            hole.color = 0xFF000000.toInt(); hole.alpha = (190 * show).toInt()
            c.drawCircle(px(s, -lean), py(s, -lean), dp(1.25f), hole)
            c.drawCircle(px(e, lean), py(e, lean), dp(1.25f), hole)
            hole.color = 0xFFF6F1E6.toInt(); hole.alpha = (52 * show).toInt()
            c.drawCircle(px(s, -lean) + dp(0.5f), py(s, -lean) + dp(0.7f), dp(0.6f), hole)
            c.drawCircle(px(e, lean) + dp(0.5f), py(e, lean) + dp(0.7f), dp(0.6f), hole)
            if (lit <= 0.02f) continue
            val m = s + (e - s) * lit
            val ml = -lean + 2 * lean * lit
            // Its shadow in the groove, the waxed thread, the twist of its plies, the light along its back
            thread.strokeWidth = dp(3.4f); thread.color = 0xFF000000.toInt(); thread.alpha = (120 * show).toInt()
            c.drawLine(px(s, -lean) + dp(0.4f), py(s, -lean) + dp(1.1f), px(m, ml) + dp(0.4f), py(m, ml) + dp(1.1f), thread)
            thread.strokeWidth = dp(2.9f); thread.color = 0xFFB8935A.toInt(); thread.alpha = (255 * show).toInt()
            c.drawLine(px(s, -lean), py(s, -lean), px(m, ml), py(m, ml), thread)
            thread.strokeWidth = dp(1.9f); thread.color = Kit.Fixed.CHAMPAGNE; thread.alpha = (255 * show).toInt()
            c.drawLine(px(s, -lean) - dp(0.25f), py(s, -lean) - dp(0.3f), px(m, ml) - dp(0.25f), py(m, ml) - dp(0.3f), thread)
            val run = hypot(m - s, ml + lean)
            val ply = dp(2.1f)
            var t = ply
            thread.strokeWidth = dp(0.5f); thread.color = 0xFF7A5C30.toInt(); thread.alpha = (170 * show).toInt()
            while (t < run) {
                val k = t / run
                val a = s + (m - s) * k; val b = -lean + (ml + lean) * k
                c.drawLine(px(a - dp(0.6f), b - dp(1.05f)), py(a - dp(0.6f), b - dp(1.05f)), px(a + dp(0.6f), b + dp(1.05f)), py(a + dp(0.6f), b + dp(1.05f)), thread)
                t += ply
            }
            thread.strokeWidth = dp(0.6f); thread.color = 0xFFFFF4DC.toInt(); thread.alpha = (200 * show).toInt()
            c.drawLine(px(s, -lean) - dp(0.5f), py(s, -lean) - dp(0.7f), px(m, ml) - dp(0.5f), py(m, ml) - dp(0.7f), thread)
        }
    }

    /** The plate beside the third in use: the figure, and one small line under it. */
    private fun label(c: Canvas, zone: IntRange, figure: String, under: String, room: String) {
        if (show <= 0.01f) return
        val w = max(max(number.measureText(room), number.measureText(figure)), max(small.measureText(under), small.measureText("+00 MIN 00"))) + dp(36f)
        val h = dp(74f)
        val mid = (zone.first + zone.last) / 2f
        val gap = dp(30f) + dp(8f) * (1f - show)
        if (upright) box.set(reach - gap - w, mid - bounds.top - h / 2, reach - gap, mid - bounds.top + h / 2)
        else box.set(mid - bounds.left - w / 2, reach - gap - h, mid - bounds.left + w / 2, reach - gap)
        val r = dp(20f)
        plate.shader = LinearGradient(0f, box.top, 0f, box.bottom, 0xFF1E2622.toInt(), 0xFF121614.toInt(), Shader.TileMode.CLAMP)
        plate.alpha = (255 * show).toInt()
        c.drawRoundRect(box, r, r, plate)
        rim.shader = LinearGradient(0f, box.top, 0f, box.bottom, 0x8CD9BB86.toInt(), 0x1FD9BB86, Shader.TileMode.CLAMP)
        rim.alpha = (255 * show).toInt()
        box.inset(dp(0.5f), dp(0.5f)); c.drawRoundRect(box, r, r, rim)
        number.alpha = (255 * show).toInt()
        // Concentrato: as the hand quickens the small line falls away and the figure takes the middle
        val lift = dp(7f) * (1f - hush)
        c.drawText(figure, box.centerX() - number.measureText(figure) / 2, box.centerY() + dp(10.5f) - lift, number)
        small.alpha = (255 * show * (1f - hush)).toInt()
        c.drawText(under, box.centerX() - small.measureText(under) / 2 + dp(1f), box.bottom - dp(14f), small)
    }

    private companion object {
        /** Visconti leather across the welt: lit shoulder, pressed channel, shaded shoulder. */
        val LEATHER = intArrayOf(0xFF1B2420.toInt(), 0xFF3A4A42.toInt(), 0xFF27332D.toInt(), 0xFF0C100E.toInt(),
            0xFF111714.toInt(), 0xFF27332D.toInt(), 0xFF2E3B35.toInt(), 0xFF111613.toInt())
        val LEATHER_AT = floatArrayOf(0f, 0.12f, 0.27f, 0.35f, 0.65f, 0.73f, 0.86f, 1f)
    }
}
