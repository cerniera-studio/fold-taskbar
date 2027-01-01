package com.fergusonconsultancy.foldtaskbar

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import androidx.core.graphics.PathParser
import com.cerniera.kit.Kit
import com.cerniera.kit.blend
import com.cerniera.kit.smooth
import com.cerniera.kit.withAlpha
import com.fergusonconsultancy.foldtaskbar.IsolaRules.Kind
import com.fergusonconsultancy.foldtaskbar.IsolaRules.mix
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Something a hand can do on the open glass. */
enum class IsolaAct { ANSWER, DECLINE, END, PLAY, STOP }

/** One thing on the island: what it says, and how far along it is. */
data class IsolaScene(
    val kind: Kind, val key: String, val pkg: String, val app: String,
    val short: String, val over: String, val head: String, val sub: String, val sub2: String,
    /** 0 to 1, or -1 where there is no end to measure. */
    val part: Float,
    val picture: Bitmap?, val turn: IsolaRules.Turn?,
    val ringing: Boolean, val playing: Boolean, val seekable: Boolean, val acts: List<IsolaAct>,
)

/** Where the closed and the open glass stand on this screen, in dp. */
data class IsolaPlace(
    /** Pixels to a dp on the screen in use: this app's own resources can still carry the other screen's. */
    val density: Float,
    val width: Float, val centre: Float, val hole: Float?, val holeY: Float,
    val base: Float, val openL: Float, val openR: Float, val openBase: Float, val scale: Float,
) {
    val shutL get() = centre - 108; val shutR get() = centre + 96
}

/**
 * The island's glass (1 Jan 2027): one sheet of black hung from the top edge round the camera,
 * with a wave of broken tile along its foot. Gaudí gives the surface: everything that moves curves,
 * and the tile is real trencadís, flat pieces that can follow a curve only because they are broken.
 * The Bauhaus gives the order: a mark, words, one action, and a shape that says the kind (a circle is
 * a person, a square something with a sleeve, a triangle something on the move). Alfa Romeo gives the
 * light: one, that runs the rim when something arrives.
 * The tile earns its place: it is the gauge. Lit pieces are what is behind you of the track or the turn.
 *
 * Drawn in dp. It never takes a touch: that is [Isola]'s, in a window of its own beneath the finger.
 */
@SuppressLint("ViewConstructor")
class IsolaView(context: Context) : View(context) {

    private class Spring(var k: Float, val z: Float) {
        var x = 0f; var v = 0f; var t = 0f
        fun step(dt: Float) { v += (-k * (x - t) - 2 * z * sqrt(k) * v) * dt; x += v * dt }
        fun still() = kotlin.math.abs(x - t) < .05f && kotlin.math.abs(v) < .5f
        fun land() { x = t; v = 0f }
    }

    private val l = Spring(190f, .84f); private val r = Spring(190f, .84f); private val b = Spring(150f, .84f)
    private val e = Spring(150f, 1f); private val a = Spring(260f, 1f)
    private val arch = Spring(170f, .84f); private val sag = Spring(170f, .84f)
    private val springs = listOf(l, r, b, e, a, arch, sag)

    var place: IsolaPlace? = null; private set
    private var scene: IsolaScene? = null
    private var other: IsolaScene? = null
    private var open = false
    private var hidden = true
    private var held = false
    /** Called once the glass has wholly withdrawn. */
    var gone: () -> Unit = {}
    /** Battery Saver, or animations off: the glass is simply where it should be. */
    var still = false
    /** While a finger moves through the track: where it is, or null. */
    var seeking: Float? = null; set(v) { field = v; wake() }
    /** The button under the finger. */
    var pressed: IsolaAct? = null; set(v) { field = v; wake() }

    private var last = 0L
    private var hotUntil = 0L
    private var run = 9f
    private var breath = 0f
    /** The frames drawn and the longest gap between two of them, since the last [light], for the log and the test. */
    var frames = 0; private set
    var slowest = 0L; private set

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    // ---- Being told ---------------------------------------------------------------------------

    fun stand(p: IsolaPlace) {
        if (p == place) return
        val first = place == null
        place = p
        if (first) { l.x = p.centre - 10; r.x = p.centre + 10; b.x = p.holeY + 7; springs.forEach { it.t = it.x } }
        aim()
    }

    fun show(s: IsolaScene, o: IsolaScene?, openNow: Boolean) {
        val arrives = hidden || s.key != scene?.key || (s.ringing && scene?.ringing != true)
        val turns = openNow != open
        if (s == scene && o == other && !arrives && !turns) return
        val jumped = kotlin.math.abs(s.part - (scene?.part ?: s.part)) > .02f || s.playing != scene?.playing
        scene = s; other = o; open = openNow; hidden = false
        if (arrives || turns) aim()
        if (arrives || (turns && openNow)) light()
        // A second passing moves the gauge by a hair: one frame is enough. A bigger step is eased
        else if (!turns) { if (jumped) hotUntil = max(hotUntil, SystemClock.uptimeMillis() + 500); postInvalidateOnAnimation() }
    }

    fun withdraw() { if (!hidden) { hidden = true; open = false; aim() } }

    /** A finger has the glass: [by] is how far open it holds it, past 1 with some give. Null lets go. */
    fun hold(by: Float?, aside: Float = 0f) { held = by != null; aim(by, aside) }

    private fun aim(by: Float? = null, aside: Float = 0f) {
        val p = place ?: return
        val o = by ?: if (open) 1f else 0f
        val t = o.coerceAtLeast(0f)
        val lt: Float; val rt: Float
        if (hidden) { lt = p.centre - 10; rt = p.centre + 10; b.t = if (p.hole != null) p.holeY + 7 else 4f }
        else {
            lt = mix(p.shutL, p.openL, t) + aside; rt = mix(p.shutR, p.openR, t) + aside
            b.t = if (o < 0) (p.base + o * 50).coerceAtLeast(20f) else mix(p.base, p.openBase, t)
        }
        arch.t = if (hidden) 0f else mix(0f, 13f, t); sag.t = if (hidden) 0f else mix(7f, 0f, t.coerceAtMost(1f))
        e.t = t; a.t = if (hidden) 0f else 1f
        // The edge that leads is quick, the edge that trails is soft: the glass stretches as it goes
        val dl = lt - l.x; val dr = rt - r.x; val same = dl * dr > 0
        l.k = if (held) 900f else if (same && dl > 0) 105f else 190f; l.t = lt
        r.k = if (held) 900f else if (same && dr < 0) 105f else 190f; r.t = rt
        b.k = if (held) 900f else 150f; e.k = if (held) 900f else 150f
        wake()
    }

    /** One light along the rim and over the tiles. */
    fun light() { if (!still) run = 0f; frames = 0; slowest = 0; wake() }

    private fun wake() {
        hotUntil = SystemClock.uptimeMillis() + 900
        postInvalidateOnAnimation()
    }

    // ---- Each frame ---------------------------------------------------------------------------

    private fun step(now: Long) {
        val gap = if (last == 0L) 16L else now - last
        last = now
        if (gap < 400) { frames++; if (frames > 1 && gap > slowest) slowest = gap }
        val dt = min(.034f, gap / 1000f)
        if (still) springs.forEach { it.land() } else repeat(4) { springs.forEach { it.step(dt / 4) } }
        if (springs.all { it.still() }) springs.forEach { it.land() }
        run += dt / 1.15f
        val s = scene ?: return
        if (still) return
        if (s.kind == Kind.MUSIC && s.playing && open) breath += dt * 1.5f
        if (s.ringing && run > 2.1f) run = 0f
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val before = last
        step(now)
        val p = place; val s = scene
        if (p != null && s != null && a.x > .01f) {
            c.save(); c.scale(p.density, p.density)
            paint(c, p, s, if (before == 0L) 0f else min(.1f, (now - before) / 1000f))
            c.restore()
        }
        val moving = springs.any { !it.still() } || run < 1.25f || now < hotUntil
        when {
            hidden && !moving -> { last = 0; post { if (hidden) gone() } }
            moving -> postInvalidateOnAnimation()
            // Open and playing, the wave breathes: softly, so at half the screen's rate. Closed, it lies still
            !still && s != null && (s.ringing || open && s.kind == Kind.MUSIC && s.playing) -> postInvalidateDelayed(28)
            else -> last = 0
        }
    }

    // ---- Paint --------------------------------------------------------------------------------

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val black = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BLACK }
    private val pic = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val words = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val glass = Path(); private val wave = Path(); private val lip = Path(); private val cut = Path()
    private val box = RectF()

    /** A tile with the colour and light it has now, which drift towards what they should be. */
    private class Piece(val t: IsolaRules.Tile, val path: Path, val face: Path) { var r = 14f; var g = 19f; var b = 17f; var lit = 0f }
    private val pieces by lazy {
        IsolaRules.mosaic(FIELD_W, FIELD_H, 12.5f, .9f).map { t ->
            // The face sits a hair high and to the left within the piece: the light is from there, as on all our glass
            fun shape(k: Float, dx: Float, dy: Float) = Path().apply {
                for (i in 0 until t.corners.size / 2) { val x = -t.corners[i * 2] * k + dx; val y = -t.corners[i * 2 + 1] * k + dy; if (i == 0) moveTo(x, y) else lineTo(x, y) }
                close()
            }
            Piece(t, shape(1f, 0f, 0f), shape(.8f, -.35f, -.45f))
        }
    }

    private fun outline(p: IsolaPlace) {
        val L = l.x; val R = r.x; val w = R - L; val B = b.x
        val sh = (w * .075f).coerceIn(3f, 20f).coerceAtMost(max(3f, min(L, p.width - R)))
        val rad = min(min(B * .5f, w * .48f), mix(17f, 34f, e.x.coerceIn(0f, 1f)))
        val turn = min(sh, B - rad)
        glass.rewind()
        glass.moveTo(L - sh, -3f); glass.lineTo(L - sh, 0f); glass.cubicTo(L - sh * .38f, 0f, L, turn * .4f, L, turn); glass.lineTo(L, B - rad)
        glass.cubicTo(L, B - rad * .4f, L + rad * .4f, B, L + rad, B)
        for (i in 1..34) glass.lineTo(L + rad + (w - 2 * rad) * i / 34f, foot(i / 34f))
        glass.cubicTo(R - rad * .4f, B, R, B - rad * .4f, R, B - rad); glass.lineTo(R, turn); glass.cubicTo(R, turn * .4f, R + sh * .38f, 0f, R + sh, 0f); glass.lineTo(R + sh, -3f)
        glass.close()
    }

    private fun foot(u: Float) = IsolaRules.foot(u, b.x, sag.x, arch.x)
    private fun crest(u: Float, o: Float, amp: Float) = IsolaRules.crest(u, b.x, sag.x, arch.x, o, amp, breath)

    private fun paint(c: Canvas, p: IsolaPlace, s: IsolaScene, dt: Float) {
        val o = e.x.coerceIn(0f, 1f); val L = l.x; val R = r.x; val w = R - L
        val ga = a.x.coerceIn(0f, 1f)
        val look = LOOKS.getValue(s.kind)
        val amp = if (s.kind == Kind.CALL) 74f else 34f
        val head = -.15f + run * 1.25f
        outline(p)
        val layer = if (ga < .99f) c.saveLayerAlpha(0f, 0f, p.width, HEIGHT, (ga * 255).toInt()) else c.save()

        black.setShadowLayer(7 + 9 * o, 0f, 2 + 4 * o, 0x6B000000)
        c.drawPath(glass, black)

        c.save(); c.clipPath(glass)
        // The wave of tile, and the gold lip where it meets the glass
        lip.rewind()
        for (i in 0..46) { val u = i / 46f; val x = L + w * u; val y = crest(u, o, amp); if (i == 0) lip.moveTo(x, y) else lip.lineTo(x, y) }
        wave.set(lip); wave.lineTo(R, b.x + 20); wave.lineTo(L, b.x + 20); wave.close()
        c.save(); c.clipPath(wave)
        fill.color = GROUT; c.drawRect(L - 2, 0f, R + 2, b.x + 20, fill)
        val part = seeking ?: s.part
        val kc = if (still || dt == 0f) 1f else 1 - exp(-dt * 7); val kl = if (still || dt == 0f) 1f else 1 - exp(-dt * 10)
        val dim = mix(.46f, .38f, o)
        for (q in pieces) {
            val x = R - q.t.x + 6; val y = b.x + 9 - q.t.y
            if (x < L - 14 || x > R + 14 || y < -12) continue
            val u = (x - L) / w
            if (y < crest(u, o, amp) - 12) continue
            val to = look.tiles[IsolaRules.colour(q.t, look.tiles.size)]
            q.r += ((to shr 16 and 255) - q.r) * kc; q.g += ((to shr 8 and 255) - q.g) * kc; q.b += ((to and 255) - q.b) * kc
            q.lit += ((if (part < 0) 1f else IsolaRules.lit(u, part, o)) - q.lit) * kl
            val gl = IsolaRules.glow(u, head, .1f) * (.45f + .55f * sin(q.t.tilt))
            val bright = (dim + (1 - dim) * q.lit) * q.t.shade * (.84f + .2f * sin(q.t.tilt + u * 3.2f))
            val add = gl * 105 * (.35f + .65f * q.lit)
            c.translate(x, y)
            fill.color = rgb(q.r * bright * .8f + add, q.g * bright * .8f + add * .9f, q.b * bright * .8f + add * .7f)
            c.drawPath(q.path, fill)
            fill.color = rgb(q.r * bright * 1.06f + add, q.g * bright * 1.06f + add * .9f, q.b * bright * 1.06f + add * .7f)
            c.drawPath(q.face, fill)
            c.translate(-x, -y)
        }
        c.restore()
        val from = IsolaRules.start(o)
        line.strokeWidth = 1.3f
        line.shader = LinearGradient(L, 0f, R, 0f, intArrayOf(0x00E8BD6A, 0x00E8BD6A, 0xE6F0D69C.toInt(), 0xA6E8BD6A.toInt()),
            floatArrayOf(0f, (from - .04f).coerceAtLeast(0.001f), (from + .14f), 1f), Shader.TileMode.CLAMP)
        c.drawPath(lip, line)
        c.restore()

        // The rim, and the one light that runs it
        val n = 12
        val cols = IntArray(n + 1); val at = FloatArray(n + 1)
        for (i in 0..n) { val u = i / n.toFloat(); val h = IsolaRules.glow(u, head, .13f); at[i] = u
            cols[i] = withAlpha(blend(blend(look.rim, CHAMPAGNE, u * .7f), 0xFFFFF0D2.toInt(), h), mix(.62f, 1f, h)) }
        line.strokeWidth = 1.25f; line.shader = LinearGradient(L - 16, 0f, R + 16, 0f, cols, at, Shader.TileMode.CLAMP)
        c.drawPath(glass, line); line.shader = null

        val shut = (1 - smooth(.02f, .35f, o)) * smooth(.5f, 1f, ga) * smooth(120f, 190f, w)
        if (shut > .01f) closed(c, p, s, L, R, shut)
        val wide = smooth(.55f, .95f, o)
        if (wide > .01f) opened(c, p, s, L, R, wide)
        c.restoreToCount(layer)
    }

    private fun rgb(r: Float, g: Float, b: Float) =
        (255 shl 24) or (r.coerceIn(0f, 255f).toInt() shl 16) or (g.coerceIn(0f, 255f).toInt() shl 8) or b.coerceIn(0f, 255f).toInt()

    /** Closed: a mark and a word to the left of the camera, never behind it; the gauge to its right. */
    private fun closed(c: Canvas, p: IsolaPlace, s: IsolaScene, L: Float, R: Float, al: Float) {
        val mid = if (p.hole != null) p.holeY.coerceIn(15f, p.base - 15) else p.base / 2
        mark(c, s, L + 11, mid - 11.5f, 23f, al)
        text(c, s.short, L + 41, mid, 15f, 500, Kit.Fixed.IVORY, al, p.centre - 11 - (p.centre - 108 + 41), fit = true)
        other?.let { q ->
            black.clearShadowLayer(); black.alpha = (al * 255).toInt()
            c.drawCircle(R - 24, mid, 15f, black); black.alpha = 255
            mark(c, q, R - 24 - 10.5f, mid - 10.5f, 21f, al)
        }
    }

    private fun opened(c: Canvas, p: IsolaPlace, s: IsolaScene, L: Float, R: Float, al: Float) {
        val k = p.scale; val row = ROW * k
        val mid = TOP + row / 2
        mark(c, s, L + 18, mid - 27, 54f, al)
        var right = R - 16
        for (act in s.acts.reversed()) {
            val wide = buttonWidth(act)
            button(c, act, right - wide, mid - 26, wide, al, s)
            right -= wide + 13
        }
        val x = L + 86; val room = right - x - 2
        val lines = listOf(Triple(s.over, 14f, 0), Triple(s.head, 19f, 1), Triple(s.sub, 14f, 0), Triple(s.sub2, 14f, 0)).filter { it.first.isNotEmpty() }
        val heights = lines.map { it.second * k * 1.24f }
        var y = mid - heights.sum() / 2
        lines.forEachIndexed { i, (t, size, strong) ->
            text(c, t, x, y + heights[i] / 2, size * k, if (strong == 1) 500 else 400, if (strong == 1) Kit.Fixed.IVORY else 0xFFC9C5BA.toInt(), al, room)
            y += heights[i]
        }
    }

    private fun text(c: Canvas, t: String, x: Float, mid: Float, size: Float, weight: Int, colour: Int, al: Float, room: Float, fit: Boolean = false) {
        if (t.isEmpty() || room <= 4) return
        words.typeface = Kit.sans(context, weight); words.color = withAlpha(colour, al); words.textSize = size
        words.fontFeatureSettings = "tnum"
        var said: CharSequence = t
        val w = words.measureText(t)
        if (w > room) { if (fit && room / w > .74f) words.textSize = size * room / w else { if (fit) words.textSize = size * .86f; said = TextUtils.ellipsize(t, words, room, TextUtils.TruncateAt.END) } }
        val m = words.fontMetrics
        c.drawText(said, 0, said.length, x, mid - (m.ascent + m.descent) / 2 - words.textSize * .01f, words)
    }

    // ---- Marks: the shape says the kind before it is read -------------------------------------

    private fun mark(c: Canvas, s: IsolaScene, x: Float, y: Float, d: Float, al: Float) {
        box.set(x, y, x + d, y + d); fill.alpha = 255
        when (s.kind) {
            Kind.CALL -> if (d < 30) {
                fill.color = withAlpha(GREEN, al); c.drawCircle(box.centerX(), box.centerY(), d / 2, fill); glyph(c, PHONE, box, .56f, 0f, al)
            } else if (s.picture != null) picture(c, s.picture, box, d / 2, al) else {
                fill.color = withAlpha(0xFFD59A3A.toInt(), al); c.drawCircle(box.centerX(), box.centerY(), d / 2, fill)
                words.typeface = Kit.display(context); words.textSize = d * .6f; words.color = withAlpha(Kit.Fixed.VISCONTI_GROUND, al)
                val i = s.head.firstOrNull { it.isLetter() }?.uppercase() ?: "•"; val m = words.fontMetrics
                c.drawText(i, box.centerX() - words.measureText(i) / 2, box.centerY() - (m.ascent + m.descent) / 2, words)
            }
            Kind.MUSIC -> if (s.picture != null) picture(c, s.picture, box, d * .13f, al) else {
                // No sleeve given: one of ours, a disc and a sail cut from flat colour
                c.save(); cut.rewind(); cut.addRoundRect(box, d * .13f, d * .13f, Path.Direction.CW); c.clipPath(cut)
                fill.color = withAlpha(0xFFEFE2C4.toInt(), al); c.drawRect(box, fill)
                fill.color = withAlpha(0xFFC4572E.toInt(), al); c.drawCircle(x + d * .37f, y + d * .41f, d * .24f, fill)
                fill.color = withAlpha(0xFF173A86.toInt(), al); tri(c, x + d * .15f, y + d, x + d * .78f, y + d * .22f, x + d * .78f, y + d)
                fill.color = withAlpha(0xFFD59A3A.toInt(), al); tri(c, x + d * .78f, y + d * .22f, x + d, y + d * .22f, x + d, y + d * .59f)
                c.restore()
            }
            // The map's own arrow is the truth about the turn. Without one, the triangle points the way the words say
            Kind.NAV -> if (s.picture != null) {
                pic.shader = null; pic.alpha = (al * 255).toInt(); pic.colorFilter = PorterDuffColorFilter(SKY, PorterDuff.Mode.SRC_IN)
                val q = s.picture; val k = d / maxOf(q.width, q.height); val w = q.width * k; val h = q.height * k
                box.set(x + (d - w) / 2, y + (d - h) / 2, x + (d + w) / 2, y + (d + h) / 2); c.drawBitmap(q, null, box, pic); pic.colorFilter = null
            } else {
                fill.color = withAlpha(SKY, al); c.save()
                c.rotate(when (s.turn) { IsolaRules.Turn.RIGHT, null -> 0f; IsolaRules.Turn.LEFT -> 180f; IsolaRules.Turn.STRAIGHT -> -90f; IsolaRules.Turn.BACK -> 90f }, box.centerX(), box.centerY())
                tri(c, x + d * .17f, y + d * .08f, x + d * .94f, y + d * .5f, x + d * .17f, y + d * .92f); c.restore()
            }
        }
    }

    private fun tri(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
        cut.rewind(); cut.moveTo(x1, y1); cut.lineTo(x2, y2); cut.lineTo(x3, y3); cut.close(); c.drawPath(cut, fill)
    }

    private val fitted = Matrix()
    private fun picture(c: Canvas, q: Bitmap, at: RectF, rad: Float, al: Float) {
        val k = maxOf(at.width() / q.width, at.height() / q.height)
        fitted.setScale(k, k); fitted.postTranslate(at.centerX() - q.width * k / 2, at.centerY() - q.height * k / 2)
        pic.shader = BitmapShader(q, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(fitted) }
        pic.alpha = (al * 255).toInt(); c.drawRoundRect(at, rad, rad, pic); pic.shader = null
    }

    private fun glyph(c: Canvas, p: Path, at: RectF, share: Float, turn: Float, al: Float, colour: Int = WHITE) {
        fill.color = withAlpha(colour, al)
        c.save(); c.translate(at.centerX(), at.centerY()); c.rotate(turn); val k = at.height() * share / 18f; c.scale(k, k); c.translate(-12f, -12f); c.drawPath(p, fill); c.restore()
    }

    // ---- Buttons ------------------------------------------------------------------------------

    private fun button(c: Canvas, act: IsolaAct, x: Float, y: Float, w: Float, al: Float, s: IsolaScene) {
        c.save()
        if (pressed == act) c.scale(.93f, .93f, x + w / 2, y + 26)
        box.set(x, y, x + w, y + 52)
        when (act) {
            IsolaAct.ANSWER, IsolaAct.DECLINE, IsolaAct.END -> {
                // Set into the tile with a ring of glass, so the colour never touches the mosaic
                black.clearShadowLayer(); black.alpha = (al * 255).toInt(); c.drawCircle(box.centerX(), box.centerY(), 31f, black); black.alpha = 255
                fill.color = withAlpha(if (act == IsolaAct.ANSWER) GREEN else Kit.Fixed.ROSSO, al); c.drawCircle(box.centerX(), box.centerY(), 26f, fill)
                glyph(c, PHONE, box, .42f, if (act == IsolaAct.ANSWER) 0f else 135f, al)
            }
            IsolaAct.PLAY -> {
                fill.color = withAlpha(Kit.Fixed.IVORY, al); c.drawCircle(box.centerX(), box.centerY(), 26f, fill)
                glyph(c, if (s.playing) PAUSE else PLAY, box, .36f, 0f, al, Kit.Fixed.VISCONTI_GROUND)
            }
            IsolaAct.STOP -> {
                line.strokeWidth = 1.5f; line.color = withAlpha(Kit.Fixed.IVORY, al * .45f); box.inset(.75f, .75f); c.drawRoundRect(box, 26f, 26f, line)
                words.typeface = Kit.sans(context, 400); words.textSize = 15f; words.color = withAlpha(Kit.Fixed.IVORY, al)
                val m = words.fontMetrics; c.drawText("End", box.centerX() - words.measureText("End") / 2, box.centerY() - (m.ascent + m.descent) / 2, words)
            }
        }
        c.restore()
    }

    private class Look(val rim: Int, val tiles: IntArray)

    companion object {
        /** The window's height: the open glass, its shadow, and room for it to overshoot. */
        const val HEIGHT = 250f
        const val TOP = 44f
        const val ROW = 60f
        const val FIELD_W = 430f
        const val FIELD_H = 108f
        fun buttonWidth(a: IsolaAct) = if (a == IsolaAct.STOP) 62f else 52f

        private const val BLACK = 0xFF000000.toInt()
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val CHAMPAGNE = Kit.Fixed.CHAMPAGNE
        private const val GREEN = 0xFF2F8F57.toInt()
        private const val SKY = 0xFF6F9FE0.toInt()
        private const val GROUT = 0xFF4F432C.toInt()

        private val COBALT = intArrayOf(0x1F4FAE, 0x2B6BD0, 0x173A86, 0x6F9FE0)
        private val OCHRE = intArrayOf(0xD59A3A, 0xB9772A, 0xE8BD6A)
        private val CLAY = intArrayOf(0xC4572E, 0x9F3D22)
        private val CREAM = intArrayOf(0xEFE2C4, 0xD9C69D)
        private fun tiles(vararg of: Pair<IntArray, Int>) = of.flatMap { (c, n) -> List(n) { c[it % c.size] } }.toIntArray()
        private val LOOKS = mapOf(
            Kind.CALL to Look(0xFF4D86E6.toInt(), tiles(COBALT to 6, OCHRE to 5, CREAM to 3)),
            Kind.MUSIC to Look(0xFFD98A3A.toInt(), tiles(CLAY to 5, OCHRE to 7, CREAM to 3)),
            Kind.NAV to Look(0xFF4D86E6.toInt(), tiles(COBALT to 10, CREAM to 2, OCHRE to 1)),
        )
        private fun path(d: String) = PathParser.createPathFromPathData(d)
        private val PHONE = path("M6.62 10.79c1.44 2.83 3.76 5.14 6.59 6.59l2.2-2.2c.27-.27.67-.36 1.02-.24 1.12.37 2.33.57 3.57.57.55 0 1 .45 1 1V20c0 .55-.45 1-1 1-9.39 0-17-7.61-17-17 0-.55.45-1 1-1h3.5c.55 0 1 .45 1 1 0 1.25.2 2.45.57 3.57.11.35.03.74-.25 1.02l-2.2 2.2z")
        private val PAUSE = path("M6 4h4v16H6zM14 4h4v16h-4z")
        private val PLAY = path("M7.5 3.5L21 12L7.5 20.5z")
    }
}
