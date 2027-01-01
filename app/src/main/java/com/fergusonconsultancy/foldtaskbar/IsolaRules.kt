package com.fergusonconsultancy.foldtaskbar

import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/** What Isola works out without Android: unit tested in IsolaRulesTest. */
object IsolaRules {

    /** What may live on the island, the most pressing first. */
    enum class Kind { CALL, NAV, MUSIC }

    // ---- Directions -------------------------------------------------------------------------

    enum class Turn { RIGHT, LEFT, STRAIGHT, BACK }

    /** How far to the next turn: in metres, and in the map's own words. */
    data class Reach(val metres: Double, val words: String)

    private val REACH = Regex("""(?<![\d.,])(\d{1,3}(?:,\d{3})+|\d+(?:[.,]\d+)?)[\s\u00A0\u202F]?(km|miles?|mi|yards?|yds?|feet|ft|metres?|meters?|m)\b""", RegexOption.IGNORE_CASE)

    /** The first distance in [line], or null. "14 min" is a time, never a distance. */
    fun reach(line: String?): Reach? {
        val m = REACH.find(line ?: return null) ?: return null
        val raw = m.groupValues[1]
        val n = (if (Regex("""\d{1,3}(,\d{3})+""").matches(raw)) raw.replace(",", "") else raw.replace(',', '.')).toDoubleOrNull() ?: return null
        val unit = m.groupValues[2].lowercase()
        val each = when {
            unit == "km" -> 1000.0
            unit.startsWith("mi") -> 1609.344
            unit.startsWith("y") -> 0.9144
            unit.startsWith("f") -> 0.3048
            else -> 1.0
        }
        return Reach(n * each, m.value)
    }

    /** [line] without its distance and whatever joined the two. */
    fun without(line: String, words: String): String =
        line.replace(words, "").trim(' ', '·', '-', '–', '—', ',', ':', '•', '\u00A0').trim()

    fun turn(words: String): Turn? {
        val w = words.lowercase()
        return when {
            Regex("""\bu-?\s?turn\b""").containsMatchIn(w) -> Turn.BACK
            Regex("""\bleft\b""").containsMatchIn(w) -> Turn.LEFT
            Regex("""\bright\b""").containsMatchIn(w) -> Turn.RIGHT
            Regex("""\b(straight|continue|head)\b""").containsMatchIn(w) -> Turn.STRAIGHT
            else -> null
        }
    }

    /**
     * How much of the way to this turn is behind you. The map never says how long a leg is, so it is
     * the furthest off this turn has been seen; a new instruction, or a distance that jumps up, starts afresh.
     */
    class Leg {
        private var what = ""
        private var furthest = 0.0
        private var last = 0.0
        fun part(instruction: String, metres: Double): Float {
            if (instruction != what || metres > last * 1.25 + 30) { what = instruction; furthest = metres }
            furthest = max(furthest, metres); last = metres
            return if (furthest <= 0) 1f else (1 - metres / furthest).toFloat().coerceIn(0f, 1f)
        }
    }

    // ---- Calls ------------------------------------------------------------------------------

    enum class Verb { ANSWER, DECLINE, END }

    /** What a call notification's own button does, for an app that doesn't use Android's call style. */
    fun verb(title: String?): Verb? {
        val w = title?.lowercase()?.trim() ?: return null
        return when {
            Regex("""\b(answer|accept)\b""").containsMatchIn(w) -> Verb.ANSWER
            Regex("""\b(decline|reject)\b""").containsMatchIn(w) -> Verb.DECLINE
            Regex("""\b(end|hang\s?up|leave)\b""").containsMatchIn(w) -> Verb.END
            else -> null
        }
    }

    // ---- The glass, in dp -------------------------------------------------------------------

    private fun ss(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
    fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

    private fun belly(u: Float): Float { val s = sin(PI * u.coerceIn(0f, 1f).toDouble().pow(2.2)); return (s * s).toFloat() }

    /** The glass's lower edge, [u] across: a belly under the tiles when closed, an arch when open. */
    fun foot(u: Float, base: Float, sag: Float, arch: Float): Float =
        base + sag * (belly(u) - 0.42f * belly(1 - u)) - arch * (1 - cos(2 * PI * u.coerceIn(0f, 1f)).toFloat()) / 2

    /** The top of the wave of tile, [u] across; [open] is how far the glass is open, [amp] how high the open wave climbs. */
    fun crest(u: Float, base: Float, sag: Float, arch: Float, open: Float, amp: Float, breath: Float): Float {
        val f = foot(u, base, sag, arch)
        val shut = f - ss(0.34f, 0.88f, u) * (base - 6)
        val wide = f - (19 + amp * ss(0.3f, 1.02f, u) + (if (amp > 50) 4f else 6.5f) * sin(u * 6.1f - 0.6f + breath))
        return mix(shut, wide, ss(0.1f, 0.9f, open))
    }

    /** Where the gauge starts, [u]: closed, the tiles begin under the camera; open, they run the whole width. */
    fun start(open: Float) = mix(0.36f, 0f, open)

    /** How brightly the tile at [u] is lit when the gauge stands at [part]. */
    fun lit(u: Float, part: Float, open: Float): Float {
        val s = start(open)
        return ((part - (u - s) / (1 - s)) * 16 + 0.5f).coerceIn(0f, 1f)
    }

    // ---- The mosaic -------------------------------------------------------------------------

    /** One broken tile: its place, its corners around that place, and what makes it unlike the next. */
    class Tile(val x: Float, val y: Float, val corners: FloatArray, val chance: Float, val tilt: Float, val shade: Float, val cluster: Float)

    /** Trencadís: pieces that fit, broken once and always the same. Each is the ground nearest one point. */
    fun mosaic(w: Float, h: Float, g: Float, grout: Float): List<Tile> {
        val rnd = Random(7)
        val pts = ArrayList<FloatArray>()
        var y = -g
        while (y < h + g) {
            var x = -g
            while (x < w + g) { pts += floatArrayOf(x + (rnd.nextFloat() - .5f) * g * 1.05f, y + (rnd.nextFloat() - .5f) * g * 1.05f); x += g }
            y += g
        }
        return pts.mapNotNull { p ->
            var poly = listOf(floatArrayOf(p[0] - 2 * g, p[1] - 2 * g), floatArrayOf(p[0] + 2 * g, p[1] - 2 * g), floatArrayOf(p[0] + 2 * g, p[1] + 2 * g), floatArrayOf(p[0] - 2 * g, p[1] + 2 * g))
            for (q in pts) {
                val dx = q[0] - p[0]; val dy = q[1] - p[1]
                if (q === p || dx * dx + dy * dy > g * g * 14) continue
                val mx = (p[0] + q[0]) / 2; val my = (p[1] + q[1]) / 2
                fun side(a: FloatArray) = (a[0] - mx) * dx + (a[1] - my) * dy
                val out = ArrayList<FloatArray>(poly.size + 1)
                for (i in poly.indices) {
                    val a = poly[i]; val b = poly[(i + 1) % poly.size]
                    val da = side(a); val db = side(b)
                    if (da <= 0) out += a
                    if (da * db < 0) { val t = da / (da - db); out += floatArrayOf(a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t) }
                }
                poly = out
                if (poly.size < 3) break
            }
            val chance = rnd.nextFloat(); val tilt = rnd.nextFloat() * 6.28f; val shade = .86f + rnd.nextFloat() * .26f
            if (poly.size < 3) return@mapNotNull null
            val cx = poly.map { it[0] }.average().toFloat(); val cy = poly.map { it[1] }.average().toFloat()
            val c = FloatArray(poly.size * 2)
            poly.forEachIndexed { i, a ->
                val dx = a[0] - cx; val dy = a[1] - cy; val l = hypot(dx, dy)
                val k = if (l < .01f) 0f else max(0f, l - grout) / l
                c[i * 2] = dx * k; c[i * 2 + 1] = dy * k
            }
            // Neighbours share a colour more often than not, as a tiler works
            val cluster = (sin(cx * .031f + 1.3f) + sin(cy * .07f + cx * .017f)) * .17f + .5f
            Tile(cx, cy, c, chance, tilt, shade, cluster)
        }
    }

    /** Which of [n] colours a tile wears. */
    fun colour(t: Tile, n: Int): Int = ((t.cluster * .62f + t.chance * .38f).coerceIn(0f, .999f) * n).toInt()

    /** A light passing at [head]: how much of it is on [u]. */
    fun glow(u: Float, head: Float, width: Float): Float { val d = (u - head) / width; return exp(-d * d) }
}
