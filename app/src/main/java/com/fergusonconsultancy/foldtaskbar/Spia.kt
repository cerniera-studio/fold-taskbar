package com.fergusonconsultancy.foldtaskbar

import com.cerniera.kit.*
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.view.View
import java.util.concurrent.CopyOnWriteArrayList

// ---- Spia (16 Nov 2026) -------------------------------------------------------------------
// A car's tell-tale lamps, in the bar's trim: one small lamp per person or kind of thing that
// matters, lit for as long as its notification stands. Clearing the notification (here, in the
// shade or in the app itself) puts the lamp out. Nothing is stored or sent: the lamps are worked
// out afresh from the notifications Android is showing, in memory only.

/** The kinds of lamp, in the order they sit on the bar. Colour alone says which is which. */
enum class Lamp(val label: String, val detail: String, val colour: Int) {
    PERSON("People", "One rosso lamp for each person you name", 0xFFE5242F.toInt()),
    WORK("Work", "One amber lamp for work apps", 0xFFF5A232.toInt()),
    ARRIVING("Arriving", "One green lamp for something on its way: a ride, a delivery", 0xFF3FD37C.toInt()),
    FAMILY("Cerniera", "One champagne lamp for the Cerniera apps: a Nodo knot falling due, Riserva's reserve notice", 0xFFF0CF8F.toInt()),
}

/** One lit lamp: who or what it is for, the latest line, and the notifications behind it. */
data class Lit(
    val id: String,
    val kind: Lamp,
    val who: String,
    val line: String,
    val keys: List<String>,
    val pkg: String,
    val intent: PendingIntent?,
    val autoCancel: Boolean,
    val time: Long,
)

object Spia {
    /** The lamps lit now, in bar order. */
    @Volatile var lamps: List<Lit> = emptyList(); private set
    /** The listener while Android has it connected; only it can clear a notification. */
    @Volatile var listener: MediaListener? = null
    private val watchers = CopyOnWriteArrayList<() -> Unit>()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    fun watch(f: () -> Unit) { watchers += f }
    fun unwatch(f: () -> Unit) { watchers -= f }

    // Starting points for the kinds (general knowledge of package names, editable in Settings)
    val WORK_DEFAULTS = setOf("com.microsoft.teams", "com.microsoft.office.outlook", "com.Slack", "com.google.android.gm")
    val ARRIVING_DEFAULTS = setOf("com.ubercab", "com.ubercab.eats", "com.deliveroo.orderapp", "com.justeat.app.uk",
        "com.amazon.mShop.android.shopping", "com.royalmail.rmapp", "com.dpd.yourdpd", "com.evri.app")

    /** Works the lamps out again from everything Android is showing. Any thread. */
    fun recompute(c: Context, shown: Array<StatusBarNotification>?) {
        val next = if (!Prefs.spia(c) || shown == null) emptyList() else light(c, shown)
        if (next == lamps) return
        lamps = next
        main.post { watchers.forEach { runCatching { it() } } }
    }

    private fun light(c: Context, shown: Array<StatusBarNotification>): List<Lit> {
        val people = Prefs.spiaPeople(c)
        val work = Prefs.spiaApps(c, Lamp.WORK)
        val arriving = Prefs.spiaApps(c, Lamp.ARRIVING)
        val family = Prefs.spiaFamily(c)
        val byId = LinkedHashMap<String, Lit>()
        for (sbn in shown.sortedBy { it.postTime }) {
            val n = sbn.notification ?: continue
            if (sbn.packageName == c.packageName) continue
            if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) continue
            // Media players are the now-playing tile's business, never a lamp
            if (n.extras?.containsKey(Notification.EXTRA_MEDIA_SESSION) == true) continue
            val pkg = sbn.packageName
            val title = n.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val text = (n.extras?.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: n.extras?.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
            val ongoing = !sbn.isClearable

            val person = if (ongoing) null else people.firstOrNull { name -> senders(n, title).any { it.contains(name, ignoreCase = true) } }
            val (kind, id, who) = when {
                person != null -> Triple(Lamp.PERSON, "person:${person.lowercase()}", person)
                pkg in arriving -> Triple(Lamp.ARRIVING, "kind:arriving", label(c, pkg))
                ongoing -> continue
                pkg in work -> Triple(Lamp.WORK, "kind:work", label(c, pkg))
                family && pkg.startsWith("com.cerniera.") -> Triple(Lamp.FAMILY, "kind:family", label(c, pkg))
                else -> continue
            }
            val line = when {
                kind == Lamp.PERSON -> lastMessage(n) ?: text.ifBlank { title }
                text.isBlank() -> title
                title.isBlank() -> text
                else -> "$title · $text"
            }.replace('\n', ' ').trim()
            val before = byId[id]
            byId[id] = Lit(id, kind, if (kind == Lamp.PERSON) who else if (before != null && before.who != who) before.who + " and others" else who,
                line, (before?.keys ?: emptyList()) + sbn.key, pkg, n.contentIntent,
                n.flags and Notification.FLAG_AUTO_CANCEL != 0, sbn.postTime)
        }
        return byId.values.sortedWith(compareBy<Lit> { it.kind.ordinal }.thenBy { it.who.lowercase() })
    }

    /** Everyone a notification could be from: message senders, the people it lists, its title. */
    private fun senders(n: Notification, title: String): List<String> {
        val out = ArrayList<String>()
        val x = n.extras ?: return listOf(title)
        @Suppress("DEPRECATION")
        x.getParcelableArray(Notification.EXTRA_MESSAGES)?.forEach { p ->
            val b = p as? android.os.Bundle ?: return@forEach
            b.getCharSequence("sender")?.let { out += it.toString() }
            @Suppress("DEPRECATION")
            (b.getParcelable<android.os.Parcelable>("sender_person") as? android.app.Person)?.name?.let { out += it.toString() }
        }
        @Suppress("DEPRECATION")
        x.getParcelableArrayList<android.os.Parcelable>(Notification.EXTRA_PEOPLE_LIST)?.forEach { p ->
            (p as? android.app.Person)?.name?.let { out += it.toString() }
        }
        x.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.let { out += it.toString() }
        // Some apps (Teams among them) give only a name in the title: the fallback
        out += title
        return out
    }

    private fun lastMessage(n: Notification): String? {
        @Suppress("DEPRECATION")
        val m = n.extras?.getParcelableArray(Notification.EXTRA_MESSAGES)?.lastOrNull() as? android.os.Bundle ?: return null
        return m.getCharSequence("text")?.toString()?.takeIf { it.isNotBlank() }
    }

    private fun label(c: Context, pkg: String): String = runCatching {
        c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    /** Opens what the lamp is about, as tapping its notification would. */
    fun open(c: Context, lit: Lit) {
        val sent = lit.intent?.let { pi ->
            runCatching {
                val opts = android.app.ActivityOptions.makeBasic()
                if (android.os.Build.VERSION.SDK_INT >= 34) opts.setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                pi.send(c, 0, null, null, null, null, opts.toBundle())
            }.isSuccess
        } == true
        if (!sent) c.packageManager.getLaunchIntentForPackage(lit.pkg)?.let { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        EventLog.add(c, "Spia: opened ${lit.kind.label.lowercase()} lamp (${lit.who})")
        // Tapped in the shade, these would go; tapped here, they go too
        if (lit.autoCancel) clear(lit, quiet = true)
    }

    /** Puts a lamp out by clearing its notifications, as a swipe in the shade would. */
    fun clear(lit: Lit, quiet: Boolean = false) {
        val l = listener ?: return
        lit.keys.forEach { runCatching { l.cancelNotification(it) } }
        if (!quiet) EventLog.add(l, "Spia: cleared ${lit.kind.label.lowercase()} lamp (${lit.who})")
    }

    fun clearAll() = lamps.forEach { clear(it, quiet = true) }

    /** Tests, debug builds only: one lamp of each kind, lit without notifications ("spia=preview"). */
    fun preview(c: Context, on: Boolean) {
        if ((c.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return
        lamps = if (!on) emptyList() else Lamp.entries.map {
            Lit("preview-${it.name}", it, it.label, "Preview", emptyList(), c.packageName, null, false, System.currentTimeMillis())
        }
        main.post { watchers.forEach { runCatching { it() } } }
    }
}

/**
 * The tell-tale cluster on the bar (16 Nov 2026; redrawn 30 Nov 2026). Each lamp is a lit bead in
 * the Alfa lamp language: a dark housing set into the glass, a lens that is hot and nearly white at
 * its heart and deepens to its colour at the rim, a tight glow and a point of light on the lens.
 * The housing lets a lamp read over any finish (the old flat sage pills smudged into Visconti
 * green). Lamps stand in columns of two, so each bead has room to read at every icon size.
 * A newly lit lamp blooms once, then holds steady, as a tell-tale does. The cluster grows into its
 * place, so the icons beside it ease apart instead of jumping.
 * Concentrato: while an app has the whole screen, the cluster folds down to one bead in the
 * colour of its most urgent lamp, and opens again when the status bar returns.
 */
@SuppressLint("ViewConstructor")
class SpiaView(context: Context, private val sizePx: Int, private val vertical: Boolean) : View(context) {
    private val strip = context.dp(LIGHT_STRIP_DP)
    private val gapPx = context.dp(3).toFloat()
    private val housingPx = context.dp(1.5f).toFloat()
    // The bead: 9 dp, or smaller if two rows would not fit across the bar
    private val beadD = minOf(context.dp(9).toFloat(), (sizePx * 0.8f - gapPx) / 2f - 2 * housingPx)
    private val cell = beadD + 2 * housingPx
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = maxOf(1f, context.resources.displayMetrics.density * 0.6f) }
    private var lamps: List<Lit> = emptyList()
    private var compact = false
    private var darkGlass = true
    /** 0 to 1: how far the cluster has grown into its place. */
    private var grown = 0f
    private var growAnim: android.animation.ValueAnimator? = null

    fun setLamps(l: List<Lit>, compactNow: Boolean) {
        // A lamp newly lit blooms once; a bar laid out again shows them steady
        if (l.size > lastCount) pulseAt = SystemClock.uptimeMillis()
        lastCount = l.size
        val shape = l.size != lamps.size || compactNow != compact
        lamps = l; compact = compactNow
        contentDescription = if (l.isEmpty()) "No lamps lit" else "Lamps lit: " + l.joinToString { it.who }
        if (shape) requestLayout()
        invalidate()
    }

    fun setGlass(dark: Boolean) { if (darkGlass != dark) { darkGlass = dark; invalidate() } }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        growAnim?.cancel()
        // Already on the bar before it was laid out again: in place at once, nothing grows
        if (onBar) { grown = 1f; requestLayout(); return }
        onBar = true
        growAnim = android.animation.ValueAnimator.ofFloat(grown, 1f).apply {
            duration = Kit.GLIDE; interpolator = Kit.ease
            addUpdateListener { grown = it.animatedValue as Float; requestLayout(); invalidate() }
            start()
        }
    }

    /** Shrinks back into the trim before the bar lets it go. */
    fun recede(done: () -> Unit) {
        growAnim?.cancel()
        growAnim = android.animation.ValueAnimator.ofFloat(grown, 0f).apply {
            duration = Kit.QUICK; interpolator = Kit.ease
            addUpdateListener { grown = it.animatedValue as Float; requestLayout(); invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) { onBar = false; done() }
            })
            start()
        }
    }

    private fun cols() = if (compact) 1 else ((lamps.size + 1) / 2).coerceAtLeast(1)
    private fun span() = cols() * cell + (cols() - 1) * gapPx + 2 * glowRoom()
    /** Room either side for the glow, so it is never clipped at the cluster's ends. */
    private fun glowRoom() = context.dp(2).toFloat()

    override fun onMeasure(w: Int, h: Int) {
        // One or two lamps still get room enough for a finger (Reach); they are drawn in its middle
        val across = (maxOf(span(), context.dp(LAMPS_MIN_DP).toFloat()) * grown).toInt().coerceAtLeast(1)
        if (vertical) setMeasuredDimension(sizePx, across) else setMeasuredDimension(across, sizePx + strip)
    }

    override fun onDraw(canvas: Canvas) {
        if (lamps.isEmpty() || beadD < 2f) return
        val alpha = grown
        // One bloom when a lamp lights: the glow swells and settles over 0.9 s, then holds
        val t = (SystemClock.uptimeMillis() - pulseAt) / 900f
        val bloom = if (t < 1f) kotlin.math.sin(Math.PI * t).toFloat() else 0f
        if (t < 1f) postInvalidateDelayed(16)
        val shown = if (compact) listOf(lamps.first()) else lamps
        val rows = if (compact) 1 else minOf(2, shown.size)
        val stack = rows * cell + (rows - 1) * gapPx
        val boxLong = if (vertical) height.toFloat() else width.toFloat()
        val boxShort = if (vertical) width.toFloat() else sizePx.toFloat()
        val startShort = (boxShort - stack) / 2f
        val startLong = (boxLong - (span() - 2 * glowRoom()) * grown) / 2f
        val rBead = beadD / 2f * grown
        if (rBead < 1f) return
        shown.forEachIndexed { i, lit ->
            val col = i / 2; val row = i % 2
            val along = startLong + (col * (cell + gapPx) + cell / 2f) * grown
            val across = startShort + row * (cell + gapPx) + cell / 2f
            val cx = if (vertical) across else along
            val cy = if (vertical) along else across
            drawBead(canvas, cx, cy, rBead, lit.kind.colour, alpha, bloom)
        }
    }

    private fun drawBead(c: Canvas, cx: Float, cy: Float, r: Float, colour: Int, alpha: Float, bloom: Float) {
        val a = (255 * alpha).toInt().coerceIn(0, 255)
        val rgb = colour and 0x00FFFFFF
        // The glow: tight, so neighbours stay apart; wider for a moment while the lamp blooms.
        // Softer over light glass, where light barely shows
        val reach = r + context.dp(3.5f) + context.dp(5) * bloom
        val strength = (if (darkGlass) 0.62f else 0.3f) + 0.3f * bloom
        fill.shader = RadialGradient(cx, cy, reach,
            intArrayOf(rgb or ((255 * strength * alpha).toInt().coerceIn(0, 255) shl 24), rgb or ((90 * strength * alpha).toInt() shl 24), rgb),
            floatArrayOf(r / reach, (r + (reach - r) * 0.35f) / reach, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, reach, fill)
        // The housing: a dark ring set into the glass, the lamp's own colour faint at its lip
        fill.shader = null
        fill.color = if (darkGlass) 0xFF0A0D0C.toInt() else 0xFF1C1F1E.toInt()
        fill.alpha = (a * 0.9f).toInt()
        c.drawCircle(cx, cy, r + housingPx, fill)
        // The lens: nearly white at its heart, the full colour, then deeper at the rim
        fill.shader = RadialGradient(cx - r * 0.18f, cy - r * 0.22f, r * 1.15f,
            intArrayOf(lighten(colour, 0.72f), lighten(colour, 0.25f), colour, darken(colour, 0.35f)),
            floatArrayOf(0f, 0.28f, 0.62f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = a
        c.drawCircle(cx, cy, r, fill)
        fill.shader = null
        // A fine dark rim over light glass, where there is no glow to hold the edge
        if (!darkGlass) {
            edge.color = darken(colour, 0.5f); edge.alpha = (200 * alpha).toInt().coerceIn(0, 255)
            c.drawCircle(cx, cy, r, edge)
        }
        // The point of light on the lens
        fill.color = 0xFFFFFFFF.toInt(); fill.alpha = (200 * alpha).toInt().coerceIn(0, 255)
        c.drawCircle(cx - r * 0.32f, cy - r * 0.36f, maxOf(0.8f, r * 0.2f), fill)
    }

    /** [c] taken [k] of the way to white. */
    private fun lighten(c: Int, k: Float): Int {
        fun ch(s: Int) = (((c shr s) and 0xFF) + (255 - ((c shr s) and 0xFF)) * k).toInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** [c] taken [k] of the way to black. */
    private fun darken(c: Int, k: Float): Int {
        fun ch(s: Int) = (((c shr s) and 0xFF) * (1f - k)).toInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    companion object {
        /** Whether the cluster is on the bar, across the bar being laid out again. */
        private var onBar = false
        private var lastCount = 0
        private var pulseAt = 0L
    }
}
