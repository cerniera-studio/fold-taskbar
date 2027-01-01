package com.fergusonconsultancy.foldtaskbar

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Rect
import android.media.session.MediaController
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import com.fergusonconsultancy.foldtaskbar.IsolaRules.Kind
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Isola, "island" (1 Jan 2027, a trial): calls, directions and music, hung round the camera of the
 * cover screen, where the bar never goes. Nothing live, and it isn't there.
 *
 * - Closed: a mark, a word and a gauge. A call that rings opens by itself.
 * - Tap it, or pull it down, and it opens under the finger; tap, or push up, and it closes. Pushed
 *   up when closed it goes away, until there is something new. Two things at once: tap the round
 *   mark, or slide it sideways, to change over.
 * - Open: touch the picture for the app itself; slide along the tiles to move through a track.
 * - Pulled on past open, it gives way to the notification shade, which it otherwise sits in front of.
 *
 * Two windows. The glass fills the top of the screen and takes no touch, so it can move at the
 * screen's own rate without the window manager; the other is only as big as the glass, holds the
 * buttons (and their names, for TalkBack), and changes only when the glass opens or closes.
 */
class Isola(private val service: AccessibilityService, private val wm: WindowManager) {

    private val main = Handler(Looper.getMainLooper())
    private var density = service.resources.displayMetrics.density
    private var glass: IsolaView? = null
    private var pad: Pad? = null
    private var padBounds: Rect? = null

    /** What is playing, and who plays it. */
    var track: () -> Track? = { null }
    var player: () -> MediaController? = { null }
    var openPlayer: () -> Unit = {}

    private var scenes: List<IsolaScene> = emptyList()
    private var picked: String? = null
    private var open = false
    private val leg = IsolaRules.Leg()
    /** Put away by hand, until it ends. Music comes back when it is next set playing. */
    private val away = HashSet<String>()
    private var pausedAt = 0L
    private var rang: String? = null
    private var inFront: String? = null
    private var allowed = false
    private var film = false
    private val tick = Runnable { refresh() }
    private val leave = Runnable { allowed = false; open = false; refresh() }

    val here get() = glass != null
    private fun now() = scenes.firstOrNull { it.key == picked } ?: scenes.firstOrNull()

    // ---- Being there, and not -----------------------------------------------------------------

    /**
     * From the service, whenever it has looked at the screen. [ok]: the cover is in use, unlocked, with
     * nothing of Android's in front. [front]: the app on screen, which needs no reminder of itself.
     * [fullScreen]: the app has hidden the status bar, and the music is its own business.
     */
    fun look(ok: Boolean, front: String?, fullScreen: Boolean) {
        // Something of Android's can be in front for an instant and gone again (a turn, a fold, an unlock): the island
        // waits as long as the bar does to be sure, rather than shut under the finger that has just opened it
        if (!ok && allowed) { if (!main.hasCallbacks(leave)) main.postDelayed(leave, LEAVE_MS); return }
        main.removeCallbacks(leave)
        allowed = ok; inFront = front; film = fullScreen
        refresh()
    }

    /** Gone this frame: the phone is opening, or locked. */
    fun drop() {
        main.removeCallbacks(tick); main.removeCallbacks(leave); allowed = false; open = false; scenes = emptyList()
        pad?.let(::remove); pad = null; padBounds = null
        glass?.let(::remove); glass = null
    }

    fun refresh() {
        main.removeCallbacks(tick)
        val p = if (allowed) place() else null
        val was = scenes
        scenes = if (p == null) emptyList() else gather()
        // A call coming in has the island at once, open
        val ring = scenes.firstOrNull { it.ringing }
        if (ring != null && ring.key != rang) { rang = ring.key; picked = ring.key; open = true }
        else if (rang != null && ring == null) { rang = null; if (now()?.kind == Kind.CALL || was.firstOrNull { it.key == picked }?.ringing == true) open = false }
        // Something more pressing has come: it takes the island, and what was there is a touch away
        val held = scenes.firstOrNull { it.key == picked }
        if (held != null && ring == null) scenes.firstOrNull { s -> s.kind < held.kind && was.none { it.key == s.key } }?.let { picked = it.key; open = false }
        if (scenes.none { it.key == picked }) { if (picked != null) open = ring != null; picked = scenes.firstOrNull()?.key }
        val s = now()
        if (p == null || s == null) { open = false; away(); return }
        if (p.density != density) { density = p.density; glass?.let(::remove); glass = null; pad?.let(::remove); pad = null; padBounds = null }
        val g = glass ?: IsolaView(service).also { v ->
            v.gone = { if (glass === v && now() == null) { remove(v); glass = null } }
            add(v, params(0, 0, WindowManager.LayoutParams.MATCH_PARENT, (IsolaView.HEIGHT * density).roundToInt(), false)); glass = v
            EventLog.add(service, "Isola: ${s.kind.name.lowercase()} on the cover${if (p.hole == null) ", no camera reported" else ""}")
        }
        g.still = !ValueAnimator.areAnimatorsEnabled() || service.getSystemService(PowerManager::class.java).isPowerSaveMode
        g.stand(p); g.show(s, scenes.firstOrNull { it.key != s.key }, open)
        layPad(p, s)
        // Only figures that change by themselves need asking again
        if (s.playing || s.kind == Kind.CALL && !s.ringing || pausedAt > 0) main.postDelayed(tick, 1000 - SystemClock.uptimeMillis() % 1000 + 5)
    }

    private fun away() { glass?.withdraw(); pad?.let(::remove); pad = null; padBounds = null }

    /** Where the camera is and how much room there is, asked of the display itself each time. */
    private fun place(): IsolaPlace? {
        val d = service.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY) ?: return null
        val m = android.util.DisplayMetrics(); @Suppress("DEPRECATION") d.getRealMetrics(m)
        if (m.widthPixels <= 0) return null
        val k = m.density; val w = m.widthPixels / k
        // The hole at the top edge, if there is one. Turned, the camera is at the side, and the glass hangs clear of it
        val hole = runCatching { d.cutout?.boundingRectTop?.takeIf { !it.isEmpty } }.getOrNull()
        val x = hole?.exactCenterX()?.div(k)?.takeIf { abs(it - w / 2) < w * .12f }
        val centre = x ?: (w / 2)
        val bar = service.resources.getIdentifier("status_bar_height", "dimen", "android").let { if (it > 0) service.resources.getDimensionPixelSize(it) / service.resources.displayMetrics.density else 28f }
        // The hole's rectangle can run up to the screen's edge: its centre is measured from its foot
        val holeY = if (x != null && hole != null) (hole.bottom - min(hole.width(), hole.height()) / 2f) / k else bar / 2
        val scale = service.resources.configuration.fontScale.coerceIn(1f, 1.3f)
        // On the cover it opens nearly to both edges, so the clock and the status icons don't peep out beside it
        val wide = min(w - 20, 404f)
        val left = (centre - wide / 2).coerceIn(10f, max(10f, w - 10 - wide))
        return IsolaPlace(k, w, centre, x, holeY.coerceIn(12f, 30f), (bar + 2).coerceIn(32f, 40f), left, left + wide,
            174 + IsolaView.ROW * (scale - 1), scale)
    }

    // ---- What there is to say -------------------------------------------------------------------

    private fun gather(): List<IsolaScene> {
        val out = ArrayList<IsolaScene>()
        val front = inFront
        IsolaNews.calls.firstOrNull()?.let { n ->
            // The call's own screen is in front: it has better buttons than these. Samsung keeps its screen and its notification apart
            val own = front == n.pkg || front in PHONES && n.pkg in PHONES
            if (!own && n.key !in away) {
                val time = CucituraRules.clock(System.currentTimeMillis() - n.since)
                val acts = if (n.ringing) listOfNotNull(IsolaAct.ANSWER.takeIf { n.answer != null }, IsolaAct.DECLINE.takeIf { n.decline != null }) else listOfNotNull(IsolaAct.END.takeIf { n.end != null })
                out += IsolaScene(Kind.CALL, n.key, n.pkg, app(n.pkg), if (n.ringing) n.who else time, if (n.ringing) "Incoming call" else time, n.who, "", "",
                    -1f, n.face, null, n.ringing, false, false, acts)
            }
        }
        IsolaNews.directions.firstOrNull()?.let { n ->
            if (front != n.pkg && n.key !in away) {
                val far = n.reach?.words.orEmpty()
                out += IsolaScene(Kind.NAV, n.key, n.pkg, app(n.pkg), far.ifEmpty { n.words.ifEmpty { "Route" } }, "", far.ifEmpty { n.words }, if (far.isEmpty()) n.eta else n.words, if (far.isEmpty()) "" else n.eta,
                    n.reach?.let { leg.part(n.words, it.metres) } ?: -1f, n.arrow, n.turn, false, false, false, listOfNotNull(IsolaAct.STOP.takeIf { n.end != null }))
            }
        }
        val t = track(); val m = player()
        pausedAt = if (t == null || t.playing) 0L else if (pausedAt == 0L) SystemClock.uptimeMillis() else pausedAt
        if (t == null || (t.playing && !wasPlaying)) away.remove(MUSIC)
        wasPlaying = t?.playing == true
        // Paused, it stays a minute: long enough to start it again, not long enough to be furniture
        if (t != null && !film && front != t.pkg && MUSIC !in away && (t.playing || SystemClock.uptimeMillis() - pausedAt < PAUSED_MS)) {
            val length = m?.let(NowPlaying::length) ?: 0L
            val at = m?.let(NowPlaying::position)?.coerceIn(0, max(length, 0L).let { if (it > 0) it else Long.MAX_VALUE }) ?: 0L
            out += IsolaScene(Kind.MUSIC, MUSIC, t.pkg, app(t.pkg), if (m == null) "" else CucituraRules.clock(at), "", t.title, t.artist,
                if (length > 0) "${CucituraRules.clock(at)} / ${CucituraRules.clock(length)}" else CucituraRules.clock(at),
                if (length > 0) at / length.toFloat() else -1f, t.art, null, false, t.playing, length > 0 && m != null && NowPlaying.seekable(m), listOf(IsolaAct.PLAY))
        }
        away.retainAll((IsolaNews.calls.map { it.key } + IsolaNews.directions.map { it.key } + MUSIC).toSet())
        return out
    }
    private var wasPlaying = false

    private val names = HashMap<String, String>()
    private fun app(pkg: String) = names.getOrPut(pkg) {
        runCatching { service.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrDefault("the app")
    }

    // ---- What is done ---------------------------------------------------------------------------

    private fun act(a: IsolaAct) {
        val c = IsolaNews.calls.firstOrNull(); val n = IsolaNews.directions.firstOrNull()
        pad?.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        val done = when (a) {
            IsolaAct.ANSWER -> send(c?.answer)
            IsolaAct.DECLINE -> send(c?.decline)
            IsolaAct.END -> send(c?.end)
            IsolaAct.STOP -> send(n?.end)
            IsolaAct.PLAY -> player()?.transportControls?.let { if (track()?.playing == true) it.pause() else it.play(); true } ?: false
        }
        EventLog.add(service, "Isola: ${a.name.lowercase()}${if (done) "" else ", refused"}")
        android.util.Log.i("Isola", "act ${a.name} $done")
    }

    private fun openApp() {
        val s = now() ?: return
        android.util.Log.i("Isola", "open ${s.kind}")
        val sent = when (s.kind) {
            Kind.CALL -> send(IsolaNews.calls.firstOrNull()?.open)
            Kind.NAV -> send(IsolaNews.directions.firstOrNull()?.open)
            Kind.MUSIC -> { openPlayer(); true }
        }
        if (!sent) service.packageManager.getLaunchIntentForPackage(s.pkg)?.let { runCatching { service.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
        open = false; refresh()
    }

    private fun send(p: PendingIntent?): Boolean = p != null && runCatching {
        val o = ActivityOptions.makeBasic()
        if (Build.VERSION.SDK_INT >= 34) o.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        p.send(service, 0, null, null, null, null, o.toBundle())
    }.isSuccess

    private fun turn(to: Boolean) {
        if (to != open) pad?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        open = to; android.util.Log.i("Isola", "pull or tap: open=$to"); refresh()
    }

    private fun swap() {
        val s = now() ?: return
        picked = scenes.firstOrNull { it.key != s.key }?.key ?: return
        pad?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); refresh()
    }

    private fun putAway() { now()?.let { away += it.key; EventLog.add(service, "Isola: ${it.kind.name.lowercase()} put away") }; open = false; refresh() }

    private fun shade() { open = false; refresh(); service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS) }

    // ---- Where it is touched --------------------------------------------------------------------

    private var padKey = ""
    private fun layPad(p: IsolaPlace, s: IsolaScene) {
        if (pad?.busy == true) return          // laid again as the finger lifts
        val k = density
        // Closed, a little wider than the glass and never under 48 dp deep
        val b = if (open) Rect((p.openL * k).roundToInt(), 0, (p.openR * k).roundToInt(), ((p.openBase + 2) * k).roundToInt())
            else Rect(((p.shutL - 6) * k).roundToInt(), 0, ((p.shutR + 6) * k).roundToInt(), (max(48f, p.base + 8) * k).roundToInt())
        val v = pad ?: Pad().also { pad = it; add(it, params(b.left, b.top, b.width(), b.height(), true)); padBounds = b; padKey = "" }
        if (b != padBounds) { padBounds = b; runCatching { wm.updateViewLayout(v, params(b.left, b.top, b.width(), b.height(), true)) } }
        val key = "$open|${s.key}|${s.acts}|${s.playing}|${s.head}|${scenes.size}|$b"
        if (key != padKey) { padKey = key; v.lay(p, s) }
        v.body.contentDescription = listOf(s.over, s.head, s.sub, s.sub2).filter { it.isNotEmpty() }.joinToString(", ") + if (open) ". Close" else ". Open"
    }

    @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
    private inner class Pad : FrameLayout(service) {
        val body = spot("") { turn(!open) }
        var busy = false; private set
        private val slop = ViewConfiguration.get(service).scaledTouchSlop
        private var x0 = 0f; private var y0 = 0f; private var yt = 0f; private var t0 = 0L; private var speed = 0f
        private var goneX = 0f; private var goneY = 0f
        private var mode = 0       // 0 not yet, 1 pulling, 2 sideways, 3 seeking
        private var wasOpen = false
        private var place: IsolaPlace? = null

        private fun spot(name: String, tap: () -> Unit) = View(service).apply { contentDescription = name; isClickable = true; isFocusable = true; setOnClickListener { tap() } }

        fun lay(p: IsolaPlace, s: IsolaScene) {
            place = p
            removeAllViews()
            addView(body, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            fun put(v: View, l: Float, t: Float, w: Float, h: Float) = addView(v, LayoutParams((w * density).roundToInt(), (h * density).roundToInt()).apply {
                leftMargin = (l * density).roundToInt(); topMargin = (t * density).roundToInt() })
            val wide = p.openR - p.openL
            if (open) {
                val mid = IsolaView.TOP + IsolaView.ROW * p.scale / 2
                put(spot("Open ${s.app}") { openApp() }, 12f, mid - 32, 66f, 64f)
                var right = wide - 16
                for (a in s.acts.reversed()) {
                    val w = IsolaView.buttonWidth(a)
                    val name = when (a) { IsolaAct.ANSWER -> "Answer"; IsolaAct.DECLINE -> "Decline"; IsolaAct.END -> "Hang up"; IsolaAct.STOP -> "End route"; IsolaAct.PLAY -> if (s.playing) "Pause" else "Play" }
                    put(spot(name) { act(a) }.apply { setOnTouchListener { _, e ->
                        if (e.actionMasked == MotionEvent.ACTION_DOWN) glass?.pressed = a
                        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) glass?.pressed = null
                        false } }, right - w - 4, mid - 30, w + 8, 60f)
                    right -= w + 13
                }
            } else scenes.firstOrNull { it.key != s.key }?.let { o ->
                put(spot("Show ${o.app}") { swap() }, p.shutR - p.shutL + 12 - 58, 0f, 58f, 48f)
            }
        }

        private fun start(e: MotionEvent) { x0 = e.rawX; y0 = e.rawY; yt = y0; t0 = e.eventTime; speed = 0f; mode = 0; wasOpen = open; goneX = 0f; goneY = 0f }

        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked != MotionEvent.ACTION_MOVE) android.util.Log.i("Isola", "pull raw ${MotionEvent.actionToString(e.actionMasked)} ${e.x.roundToInt()},${e.y.roundToInt()} late=${SystemClock.uptimeMillis() - e.eventTime} open=$open")
            return super.dispatchTouchEvent(e)
        }

        /** Buttons have their taps; anything that moves is the glass's. */
        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { start(e); val s = now(); if (open && s?.seekable == true && y0 > bandTop()) { begin(3, e); return true } }
                MotionEvent.ACTION_MOVE -> if (moved(e)) return true
                // A flick so quick that it is only a touch and a lift, apart: a flick all the same, never a tap
                MotionEvent.ACTION_UP -> if (moved(e)) { finish(true); return true }
                // Taken by Android before it had moved far enough to tell. It takes only a pull down from the top edge
                MotionEvent.ACTION_CANCEL -> if (mode == 0 && !wasOpen) { mode = 1; finish(false) }
            }
            return false
        }

        private fun moved(e: MotionEvent): Boolean {
            if (mode != 0 || hypot(e.rawX - x0, e.rawY - y0) <= slop) return false
            begin(if (!open && abs(e.rawX - x0) > abs(e.rawY - y0) * 1.3f) 2 else 1, e); return true
        }

        private fun bandTop() = ((place?.let { IsolaView.TOP + IsolaView.ROW * it.scale + 8 }) ?: 112f) * density

        private fun begin(m: Int, e: MotionEvent) { mode = m; busy = true; if (m == 3) { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); seek(e) } else {
            // From where the finger landed, less the first slip that made it a pull: a fast pull can arrive in one jump
            val far = hypot(e.rawX - x0, e.rawY - y0).coerceAtLeast(1f); x0 += (e.rawX - x0) / far * slop; y0 += (e.rawY - y0) / far * slop
            goneX = (e.rawX - x0) / density; goneY = (e.rawY - y0) / density
        } }

        private fun seek(e: MotionEvent) { val p = place ?: return; glass?.seeking = ((e.rawX / density - p.openL) / (p.openR - p.openL)).coerceIn(0f, .995f) }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            // A cancelled touch says nothing of where the finger was: the last word is its last move
            if (e.actionMasked != MotionEvent.ACTION_CANCEL) { goneX = (e.rawX - x0) / density; goneY = (e.rawY - y0) / density }
            val dx = goneX; val dy = goneY
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    speed = (e.rawY - yt) / density / max(1L, e.eventTime - t0); yt = e.rawY; t0 = e.eventTime
                    when (mode) {
                        1 -> { var o = (if (wasOpen) 1f else 0f) + dy / 140; if (o > 1) o = 1 + (1 - exp(-(o - 1) * 1.2f)) * .16f; glass?.hold(o) }
                        2 -> glass?.hold(0f, dx * .25f)
                        3 -> seek(e)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> finish(e.actionMasked == MotionEvent.ACTION_UP)
            }
            return true
        }

        /** The finger has gone: lifted ([up]), or taken by Android. */
        private fun finish(up: Boolean) {
            val dx = goneX; val dy = goneY
            val m = mode; mode = 0; busy = false
            glass?.hold(null)
            android.util.Log.i("Isola", "pull mode=$m ${if (up) "up" else "cancelled"} from=$wasOpen dy=${dy.roundToInt()} dx=${dx.roundToInt()} speed=$speed")
            when {
                m == 3 -> { val to = glass?.seeking; if (up && to != null) player()?.let { c -> c.transportControls.seekTo((to * NowPlaying.length(c)).toLong()); android.util.Log.i("Isola", "seek ${(to * 100).roundToInt()}") }
                    // Held where it was put until the player has caught up, so the tiles don't jump back
                    main.postDelayed({ glass?.seeking = null; refresh() }, 350) }
                // The top edge is Android's own ground, and it can take a pull away as it starts (seen on Android 13 and 17).
                // What the finger had begun is finished for it
                !up && m == 1 && !wasOpen && dy >= 0 -> { EventLog.add(service, "Isola: Android took a pull away; opened all the same"); turn(true) }
                !up -> refresh()
                m == 2 -> if (abs(dx) > 36 && scenes.size > 1) swap() else refresh()
                m == 1 && dy > (if (wasOpen) PAST else PAST + 140) -> shade()
                m == 1 && !wasOpen && dy < -12 -> putAway()
                m == 1 -> turn(if (abs(speed) > .35f) speed > 0 else if (wasOpen) dy > -28 else dy > 50)
            }
        }
    }

    private fun params(x: Int, y: Int, w: Int, h: Int, touch: Boolean) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or (if (touch) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        this.x = x; this.y = y
        setFitInsetsTypes(0)
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        title = if (touch) "Isola touch" else "Isola glass"
    }

    private fun add(v: View, p: WindowManager.LayoutParams) { runCatching { wm.addView(v, p) }.onFailure { EventLog.add(service, "Isola: no window, ${it.javaClass.simpleName}") } }
    private fun remove(v: View) { runCatching { wm.removeViewImmediate(v) } }

    /** Tests: where it is, what it says, and how smoothly it last moved. */
    fun stand(): String {
        val s = now(); val b = padBounds
        return "{\"kind\":\"${s?.kind ?: ""}\",\"open\":$open,\"short\":\"${s?.short ?: ""}\",\"ringing\":${s?.ringing ?: false},\"playing\":${s?.playing ?: false},\"part\":${s?.part ?: -1f}," +
            "\"n\":${scenes.size},\"ok\":$allowed,\"front\":\"$inFront\",\"glass\":${glass != null},\"pad\":${b?.let { "[${it.left},${it.top},${it.right},${it.bottom}]" } ?: "null"},\"frames\":${glass?.frames ?: 0},\"slowest\":${glass?.slowest ?: 0}}"
    }

    private companion object {
        const val MUSIC = "music"
        const val PAUSED_MS = 60_000L
        const val LEAVE_MS = 220L
        /** Pulled this much further than open, in dp, it gives way to the shade. */
        const val PAST = 70f
        /** Phone apps whose call screen and call notification can come from different packages (Samsung's, Google's). */
        val PHONES = setOf("com.samsung.android.incallui", "com.samsung.android.dialer", "com.samsung.android.app.telephonyui", "com.android.server.telecom", "com.google.android.dialer", "com.android.dialer", "com.android.incallui")
    }
}
