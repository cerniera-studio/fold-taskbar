package com.fergusonconsultancy.foldtaskbar

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Choreographer
import android.view.Surface
import android.view.View
import java.lang.ref.WeakReference
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * Laccatura (12 Dec 2026). Rosso, Carbonio and Smoked glass were single flat colours, a fill
 * standing in for a material, short of the premium standard (claude/premium-detail.md). Each is
 * now painted as the thing it is named after, over the same adaptive, zone-by-zone colour:
 *
 * - **Rosso lacquer:** car paint in its three layers. The base coat (the zone's red) is shaded
 *   as a curved panel and deepens at the ends, where lacquer always looks deeper. A fine metallic
 *   flake, one device pixel per flake, shows only in the pool of light, never all over (the
 *   lesson of Frame of Light, 22 Oct: flake everywhere reads as glitter). Over both, the clear
 *   coat carries one sharp reflection, fading towards its ends like light on a curve.
 * - **Carbonio:** real 2×2 twill, tows about 1.2 mm wide as on a car's trim, each tow rounded
 *   and dipping where it passes under its neighbour, its fibres drawn. Under a clear coat with
 *   the same single reflection.
 * - **Smoked glass:** a polished edge. A slab of glass shows its thickness at the rim: the
 *   chamfer catches the light along the top, the edge body carries float glass's faint green,
 *   the lower edge falls into shadow, and a hairline marks where the polish meets the face.
 *
 * Every detail answers to a force (Bellezza Necessaria): the light. [Luce] reads how the phone
 * is held, so the reflection slides along the bar as it tilts, the flakes that catch the light
 * change, and carbon's checker flips as the tows' sheen turns, as real lacquer and weave do.
 * One highlight at a time; warm, never white-hot. With animations off, the light holds still.
 */
class Laccatura(private val context: Context) {

    companion object {
        /** The finishes painted as materials. The rest keep their own fills. */
        fun paints(f: Finish) = f == Finish.ROSSO || f == Finish.CARBONIO || f == Finish.SMOKE

        private var flakeA: Bitmap? = null
        private var flakeB: Bitmap? = null
        private var weaveKey = 0
        private var weaveH: Bitmap? = null
        private var weaveV: Bitmap? = null
        private var weaveShadow: Bitmap? = null

        /** Seeded, so a redraw never shimmers. */
        private class Seed(var s: Long) { fun next(): Float { s = s * 6364136223846793005L + 1442695040888963407L; return ((s ushr 33) and 0xFFFFFF).toFloat() / 0xFFFFFF } }

        /**
         * One layer of metallic flake: single-pixel specks of warm champagne and bright red, the
         * colours a red metallic shows under its clear coat. Two layers with different flakes,
         * so tilting turns some flakes off and others on.
         */
        private fun makeFlake(seed: Long): Bitmap {
            val n = 96
            val px = IntArray(n * n)
            val r = Seed(seed)
            // Stallo's clean-up (21 Dec 2026): at 60 to 170 of alpha, mostly champagne, each flake
            // read as a white speck, dust on the paint rather than metal in it. Real flake is never
            // seen one by one at arm's length, only as a sparkle in the light: more flakes, each
            // far fainter, and most of them the paint's own red catching the light
            repeat(n * n / 22) {
                val i = (r.next() * (n * n - 1)).toInt()
                val a = (22 + r.next() * 58).toInt()
                val warm = r.next() < 0.40f
                val rgb = if (warm) 0xF0CF9C else 0xE85A4C
                px[i] = (a shl 24) or rgb
            }
            return Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888)
        }

        /**
         * 2×2 twill at [t] pixels a tow. Each vertical tow goes over two and under two, the next
         * column stepped by one, which draws the diagonal. [weaveH] holds the sheen of the tows
         * running along the bar, [weaveV] of those across it, [weaveShadow] the gaps and dips.
         */
        private fun weave(t: Int) {
            if (weaveKey == t && weaveH != null) return
            val s = t * 4
            val h = IntArray(s * s); val v = IntArray(s * s); val sh = IntArray(s * s)
            val fibre = FloatArray(s) { val r = Seed(it * 7919L + 17); 0.72f + 0.28f * r.next() }
            for (y in 0 until s) for (x in 0 until s) {
                val i = x / t; val j = y / t
                val p = ((i - j) % 4 + 4) % 4
                val vOnTop = p < 2
                // Across the tow on top: rounded, brightest at its crown
                val fa = ((if (vOnTop) x else y) % t + 0.5f) / t
                // A tow is a flat ribbon of fibre, rounding off only at its edges
                val crown = sin(PI * fa).toFloat().pow(0.25f)
                // Along it: the two cells it lies over, dipping at each end where it goes under
                val fl = ((if (vOnTop) y else x) % t + 0.5f) / t
                // Vertical tows lie over rows p = 1 then 0; horizontal ones over columns p = 2 then 3
                val along = ((if (vOnTop) 1 - p else p - 2) + fl) / 2f
                val dip = sin(PI * along).toFloat().pow(0.18f)
                val fib = fibre[if (vOnTop) x else y]
                val hi = (crown.pow(0.8f) * fib * dip * 255).toInt().coerceIn(0, 255)
                if (vOnTop) v[y * s + x] = (hi shl 24) or 0xFFFFFF else h[y * s + x] = (hi shl 24) or 0xFFFFFF
                val shade = ((1 - crown).pow(2) * 0.9f + (1 - dip) * 0.5f).coerceIn(0f, 1f)
                sh[y * s + x] = ((shade * 255).toInt() shl 24)
            }
            weaveH = Bitmap.createBitmap(h, s, s, Bitmap.Config.ARGB_8888)
            weaveV = Bitmap.createBitmap(v, s, s, Bitmap.Config.ARGB_8888)
            weaveShadow = Bitmap.createBitmap(sh, s, s, Bitmap.Config.ARGB_8888)
            weaveKey = t
        }
    }

    private val dp = context.resources.displayMetrics.density
    private val clip = Path()
    private val local = RectF()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val texture = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    init {
        if (flakeA == null) { flakeA = makeFlake(0x5EED1L); flakeB = makeFlake(0x5EED2L) }
        // About 1.2 mm a tow, the scale of a car's carbon trim
        weave((1.2f / 25.4f * context.resources.displayMetrics.xdpi).toInt().coerceAtLeast(6))
    }

    /**
     * Paints [finish]'s material over a shape already filled with its colour: [bounds] with
     * corners of [radius] (or [shape], for the grid's liquid outline). [vertical] when the bar
     * runs down a side. [textures] scales the flake and weave (they thin away as the bar rests
     * to its line of trim), and [light] is whether this is the finish's light face.
     */
    fun paint(canvas: Canvas, bounds: RectF, radius: Float, vertical: Boolean, finish: Finish,
              light: Boolean, textures: Float = 1f, shape: Path? = null, sx: Float = Luce.x, sy: Float = Luce.y) {
        if (!paints(finish) || bounds.width() < 2 || bounds.height() < 2) return
        canvas.save()
        if (shape != null) canvas.clipPath(shape)
        else { clip.reset(); clip.addRoundRect(bounds, radius, radius, Path.Direction.CW); canvas.clipPath(clip) }
        // Work in the bar's own frame: length along x, thickness down y, the lit edge at y = 0
        val len: Float; val thick: Float; val u: Float
        if (vertical) {
            canvas.translate(bounds.left, bounds.bottom); canvas.rotate(-90f)
            len = bounds.height(); thick = bounds.width()
            // Light from above: the reflection rides high on a side bar, lower as it tips back
            u = 1f - (0.30f + 0.40f * (0.75f - sy)).coerceIn(0.10f, 0.90f)
        } else {
            canvas.translate(bounds.left, bounds.top)
            len = bounds.width(); thick = bounds.height()
            u = (0.32f + 0.5f * sx).coerceIn(0.10f, 0.90f)
        }
        local.set(0f, 0f, len, thick)
        val tex = textures.coerceIn(0f, 1f)
        when (finish) {
            Finish.ROSSO -> { depth(canvas, len, thick, 0x47); flake(canvas, len, u, tex, light, sx, sy); clearCoat(canvas, len, thick, radius, u, sy, 0x9A, 0x30) }
            Finish.CARBONIO -> { twill(canvas, tex, light, sx); depth(canvas, len, thick, 0x38); clearCoat(canvas, len, thick, radius, u, sy, 0x6A, 0x22) }
            Finish.SMOKE -> polishedEdge(canvas, len, thick, radius, u, light)
            else -> Unit
        }
        canvas.restore()
    }

    /** A curved panel: a lift along the lit edge, shadow gathering at the lower one, deeper at the ends. */
    private fun depth(cv: Canvas, len: Float, thick: Float, shadow: Int) {
        p.shader = LinearGradient(0f, 0f, 0f, thick, intArrayOf(0x16FFFFFF, 0x00FFFFFF, 0x00000000, shadow shl 24),
            floatArrayOf(0f, 0.32f, 0.58f, 1f), Shader.TileMode.CLAMP)
        cv.drawRect(local, p)
        val end = (thick / len * 1.1f).coerceIn(0.04f, 0.22f)
        p.shader = LinearGradient(0f, 0f, len, 0f, intArrayOf(0x2E000000, 0, 0, 0x2E000000),
            floatArrayOf(0f, end, 1f - end, 1f), Shader.TileMode.CLAMP)
        cv.drawRect(local, p)
        p.shader = null
    }

    /** Metallic flake, seen only where the light falls, some flakes turning off as others turn on with the tilt. */
    private fun flake(cv: Canvas, len: Float, u: Float, tex: Float, light: Boolean, sx: Float, sy: Float) {
        if (tex <= 0.01f) return
        val half = len * 0.26f
        val cx = u * len
        val pool = LinearGradient(cx - half, 0f, cx + half, 0f, intArrayOf(0x1A000000, 0xFF000000.toInt(), 0x1A000000),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        val w = (0.5f + 0.5f * cos(sx * 9f + sy * 5f))
        val k = (if (light) 0.44f else 0.50f) * tex
        for ((bmp, weight) in listOf(flakeA to w, flakeB to 1f - w)) {
            val b = bmp ?: continue
            texture.shader = ComposeShader(BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT), pool, PorterDuff.Mode.DST_IN)
            texture.alpha = (255 * k * (0.35f + 0.65f * weight)).toInt()
            cv.drawRect(local, texture)
        }
        texture.shader = null; texture.alpha = 255
    }

    /** The twill: each direction of tow lit by how it lies to the light, the gaps and dips in shadow. */
    private fun twill(cv: Canvas, tex: Float, light: Boolean, sx: Float) {
        if (tex <= 0.01f) return
        val turn = 0.5f + 0.5f * ((sx + 0.3f) * 1.8f).coerceIn(-1f, 1f)
        val lift = if (light) 0.18f else 0.16f
        texture.shader = BitmapShader(weaveShadow!!, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        texture.alpha = (255 * 0.14f * tex).toInt(); cv.drawRect(local, texture)
        texture.shader = BitmapShader(weaveH!!, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        texture.alpha = (255 * (0.05f + lift * turn) * tex).toInt(); cv.drawRect(local, texture)
        texture.shader = BitmapShader(weaveV!!, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        texture.alpha = (255 * (0.05f + lift * (1f - turn)) * tex).toInt(); cv.drawRect(local, texture)
        texture.shader = null; texture.alpha = 255
    }

    /**
     * The clear coat's one reflection: light caught in the lacquer high on the panel, like a
     * window seen in a car's paint, fading towards its ends. Fine on the bar, never fat on the grid.
     *
     * Stallo's clean-up (21 Dec 2026): it was a solid round-ended stick at one strength along
     * most of its length, so on a side bar it read as a painted line (grey over Carbonio, pink
     * over Rosso) with a dark gutter beside it, not as light. A reflection has no edges: a fine
     * bright [core] where the light is sharpest, a soft [bloom] either side that falls away to
     * nothing, and a length that swells to its brightest point and dies away on a curve.
     */
    private fun clearCoat(cv: Canvas, len: Float, thick: Float, radius: Float, u: Float, sy: Float, core: Int, bloom: Int) {
        val bandH = minOf(thick * 0.075f, 4f * dp).coerceAtLeast(1.5f * dp)
        val top = minOf(thick * (0.14f + 0.04f * (sy - 0.5f).coerceIn(-1f, 1f)), 9f * dp).coerceAtLeast(1.2f * dp)
        val inset = radius * 0.55f
        val half = (len * 0.30f).coerceAtMost((len - 2 * inset) / 2f).coerceAtLeast(0f)
        val cx = (u * len).coerceIn(inset + half, (len - inset - half).coerceAtLeast(inset + half))
        if (half <= 1f) return
        val warm = 0xFFF4E2
        fun a(v: Float) = ((v.coerceIn(0f, 255f)).toInt() shl 24) or warm
        // Across the bar: the core, then the bloom, then nothing
        val c = top + bandH / 2f
        val coreW = bandH * 0.32f
        val reach = bandH * 2.6f
        val across = LinearGradient(0f, c - reach, 0f, c + reach,
            intArrayOf(a(0f), a(bloom * 0.35f), a(bloom.toFloat()), a(core * 0.85f), a(core.toFloat()), a(core * 0.85f), a(bloom.toFloat()), a(bloom * 0.35f), a(0f)),
            floatArrayOf(0f, 0.19f, 0.5f - coreW * 1.8f / (2 * reach), 0.5f - coreW / (2 * reach), 0.5f, 0.5f + coreW / (2 * reach), 0.5f + coreW * 1.8f / (2 * reach), 0.81f, 1f),
            Shader.TileMode.CLAMP)
        // Along it: swelling to the brightest point and dying away, never a plateau
        val along = LinearGradient(cx - half, 0f, cx + half, 0f,
            intArrayOf(0x00000000, 0x29000000, 0x9E000000.toInt(), 0xFF000000.toInt(), 0x9E000000.toInt(), 0x29000000, 0x00000000),
            floatArrayOf(0f, 0.19f, 0.35f, 0.5f, 0.65f, 0.81f, 1f), Shader.TileMode.CLAMP)
        p.shader = ComposeShader(across, along, PorterDuff.Mode.DST_IN)
        cv.drawRect(cx - half, c - reach, cx + half, c + reach, p)
        p.shader = null
    }

    /** Smoked glass's polished edge: chamfer, green edge body, shadowed lower edge, hairline, and a glint where the light is. */
    private fun polishedEdge(cv: Canvas, len: Float, thick: Float, radius: Float, u: Float, light: Boolean) {
        val e = 1.75f * dp
        val r = RectF(local).apply { inset(e / 2, e / 2) }
        stroke.strokeWidth = e
        stroke.shader = LinearGradient(0f, 0f, 0f, thick,
            // Seen over a dark screen the pale glass's edge reads darker and greener than its
            // face; over a bright one the smoke's edge reads lighter. Either way it shows the slab.
            if (light) intArrayOf(0x8CFFFFFF.toInt(), 0x5C5E8572, 0x664A6E5D, 0x80262E2A.toInt())
            else intArrayOf(0x80E9F5EE.toInt(), 0x47608F78, 0x332F5544, 0x66000000),
            floatArrayOf(0f, 0.4f, 0.65f, 1f), Shader.TileMode.CLAMP)
        cv.drawRoundRect(r, (radius - e / 2).coerceAtLeast(0f), (radius - e / 2).coerceAtLeast(0f), stroke)
        val hair = RectF(local).apply { inset(e + 0.3f * dp, e + 0.3f * dp) }
        stroke.strokeWidth = (0.6f * dp).coerceAtLeast(1f)
        stroke.shader = LinearGradient(0f, 0f, 0f, thick, if (light) intArrayOf(0x24000000, 0x0A000000, 0x00000000) else intArrayOf(0x38FFFFFF, 0x0AFFFFFF, 0x00FFFFFF),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        val hr = (radius - e - 0.3f * dp).coerceAtLeast(0f)
        cv.drawRoundRect(hair, hr, hr, stroke)
        // The glint: the polished chamfer catching the light along the upper edge only
        cv.save()
        cv.clipRect(0f, 0f, len, thick * 0.45f)
        val half = (len * 0.18f).coerceAtLeast(12f * dp)
        val cx = u * len
        stroke.strokeWidth = e * 0.75f
        stroke.shader = LinearGradient(cx - half, 0f, cx + half, 0f,
            intArrayOf(0x00FFFDF6, 0xF2FFFDF6.toInt(), 0x00FFFDF6), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        val g = RectF(local).apply { inset(e * 0.35f, e * 0.35f) }
        cv.drawRoundRect(g, (radius - e * 0.35f).coerceAtLeast(0f), (radius - e * 0.35f).coerceAtLeast(0f), stroke)
        cv.restore()
        stroke.shader = null
    }

}

/**
 * Where the light is (Laccatura, 12 Dec 2026): how the phone is held, from the accelerometer
 * alone (the cheapest sensor; no gyroscope), eased so the reflection glides rather than jitters.
 * Listening only while the screen is on, something wearing a material is showing, and
 * animations are on. While the phone is still nothing is redrawn.
 *
 * [x] runs -1..1 across the screen, [y] up it. At rest flat, the light sits at the upper left,
 * where every Cerniera finish has always been lit.
 */
object Luce : SensorEventListener, Choreographer.FrameCallback {
    @Volatile var x = 0f; private set
    @Volatile var y = 0.6f; private set
    private var tx = 0f
    private var ty = 0.6f
    private var fx = 0f
    private var fy = 6f
    private val views = mutableListOf<WeakReference<View>>()
    private var app: Context? = null
    private var listening = false
    private var interactive = true
    private var ticking = false
    private var last = 0L
    private var receiver: BroadcastReceiver? = null

    fun watch(view: View) {
        val ctx = view.context.applicationContext
        if (app == null) {
            app = ctx
            interactive = (ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isInteractive
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) { interactive = i.action == Intent.ACTION_SCREEN_ON; update() }
            }
            val f = IntentFilter().apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF) }
            runCatching {
                if (android.os.Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED) else ctx.registerReceiver(r, f)
                receiver = r
            }
        }
        views.removeAll { it.get() == null || it.get() === view }
        views += WeakReference(view)
        update()
    }

    fun unwatch(view: View) {
        views.removeAll { it.get() == null || it.get() === view }
        update()
    }

    private fun animationsOn(ctx: Context) = runCatching {
        android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }.getOrDefault(true)

    private fun update() {
        val ctx = app ?: return
        val want = views.any { it.get() != null } && interactive && animationsOn(ctx)
        if (want == listening) return
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        if (want) sm.registerListener(this, acc, SensorManager.SENSOR_DELAY_UI)
        else { sm.unregisterListener(this); Choreographer.getInstance().removeFrameCallback(this); ticking = false }
        listening = want
    }

    override fun onSensorChanged(e: SensorEvent) {
        // A low-pass filter keeps gravity and drops the hand's tremor
        val rx = e.values[0]; val ry = e.values[1]
        val rot = (app?.getSystemService(Context.DISPLAY_SERVICE) as? android.hardware.display.DisplayManager)
            ?.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        val (sx, sy) = when (rot) {
            Surface.ROTATION_90 -> -ry to rx
            Surface.ROTATION_180 -> -rx to -ry
            Surface.ROTATION_270 -> ry to -rx
            else -> rx to ry
        }
        fx += (sx - fx) * 0.15f; fy += (sy - fy) * 0.15f
        tx = (fx / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
        ty = (fy / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
        if (!ticking && (kotlin.math.abs(tx - x) > 0.004f || kotlin.math.abs(ty - y) > 0.004f)) {
            ticking = true; last = 0L
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit

    override fun doFrame(now: Long) {
        val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0f, 0.05f)
        last = now
        val k = 1f - exp(-dt / 0.16f)
        x += (tx - x) * k; y += (ty - y) * k
        views.removeAll { it.get() == null }
        views.forEach { it.get()?.invalidate() }
        if (kotlin.math.abs(tx - x) > 0.002f || kotlin.math.abs(ty - y) > 0.002f) Choreographer.getInstance().postFrameCallback(this)
        else ticking = false
    }
}
