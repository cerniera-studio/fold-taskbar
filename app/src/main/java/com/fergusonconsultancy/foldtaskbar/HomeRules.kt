package com.fergusonconsultancy.foldtaskbar

import kotlin.math.ceil
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Where everything stands on Atrio, the home screen (Job 52, 2 Jan 2027), and how apps sort into categories.
 * Numbers and words only, no Android, so the tests can hold them to it on every shape.
 */
object HomeRules {
    /** A rectangle in dp. */
    data class Box(val x: Float, val y: Float, val w: Float, val h: Float) {
        val r get() = x + w; val b get() = y + h
        fun meets(o: Box) = x < o.r && o.x < r && y < o.b && o.y < b
    }

    /** The places a widget can stand in. [BIG] is the large one; [SKY] is the weather's. */
    enum class Slot { BIG, A, B, C, D, SKY }

    data class Plan(val clock: Box, val slots: Map<Slot, Box>, val icons: Box, val cols: Int, val rows: Int, val dock: Box?) {
        val seats get() = cols * rows
    }

    /**
     * [w] x [h] dp is what is left once Android's own strips and the bar have had theirs. [dock]: this screen has no
     * bar over it (the cover, or the bar switched off), so the home carries its own. Glance on the left and act on
     * the right of the crease; on the cover, glance above and act below, near the thumb.
     */
    fun plan(w: Float, h: Float, icons: Int, dock: Boolean): Plan {
        val foot = if (dock) Box(0f, h - DOCK, w, DOCK) else null
        val room = h - (if (dock) DOCK else 0f)
        return when {
            w >= 600 && room >= 500 -> open(w, room, icons, foot)
            w > room -> low(w, room, icons, foot)
            else -> tall(w, room, icons, foot)
        }
    }

    private fun open(w: Float, h: Float, icons: Int, dock: Box?): Plan {
        val m = 20f; val gutter = 36f; val cw = (w - 2 * m - gutter) / 2; val rx = m + cw + gutter; val foot = h - 12
        val clock = Box(m, 10f, cw, if (h >= 680) 128f else 104f)
        val slots = HashMap<Slot, Box>()
        val top = clock.b + 12; val rest = foot - top; val sw = (cw - GAP) / 2; val sh = if (h >= 680) 116f else 104f
        val rows = if (rest - 2 * (sh + GAP) >= 220) 2 else if (rest - (sh + GAP) >= 180) 1 else 0
        val bh = rest - rows * (sh + GAP)
        slots[Slot.BIG] = Box(m, top, cw, bh)
        val small = listOf(Slot.A, Slot.B, Slot.C, Slot.D)
        for (i in 0 until rows * 2) slots[small[i]] = Box(m + (i % 2) * (sw + GAP), top + bh + GAP + (i / 2) * (sh + GAP), sw, sh)
        val sky = Box(rx, 14f, cw, if (h >= 680) 164f else 128f); slots[Slot.SKY] = sky
        val iy = sky.b + 14; val cols = if (cw >= 330) 4 else 3
        val fit = floor((foot - iy) / CELL).toInt().coerceAtLeast(1)
        return Plan(clock, slots, Box(rx, iy, cw, foot - iy), cols, rowsFor(icons, cols).coerceAtMost(fit), dock)
    }

    private fun tall(w: Float, h: Float, icons: Int, dock: Box?): Plan {
        val m = 16f; val iw = w - 2 * m; val foot = h - 8
        val clock = Box(m, 8f, iw * 0.56f - GAP / 2, 96f)
        val slots = HashMap<Slot, Box>()
        slots[Slot.SKY] = Box(clock.r + GAP, 8f, m + iw - clock.r - GAP, 96f)
        val top = clock.b + GAP; val cols = 4; val want = rowsFor(icons, cols)
        var rows = 1; var smalls = false
        // As many of the icons as leave the large place its room; the small pair goes before the last row does
        search@ for (r in min(want, 4) downTo 1) for (s in listOf(true, false)) {
            val big = foot - top - r * CELL - GAP - if (s) SMALL + GAP else 0f
            if (big >= (if (s) 190f else 176f) && (s || r == 1)) { rows = r; smalls = s; break@search }
        }
        val iy = foot - rows * CELL
        val bh = iy - GAP - top - (if (smalls) SMALL + GAP else 0f)
        if (bh >= 96) slots[Slot.BIG] = Box(m, top, iw, bh)
        if (smalls) { val sw = (iw - GAP) / 2
            slots[Slot.A] = Box(m, top + bh + GAP, sw, SMALL); slots[Slot.B] = Box(m + sw + GAP, top + bh + GAP, sw, SMALL) }
        return Plan(clock, slots, Box(m, iy, iw, rows * CELL), cols, rows, dock)
    }

    private fun low(w: Float, h: Float, icons: Int, dock: Box?): Plan {
        val m = 18f; val foot = h - 6; val top = 8f; val all = foot - top
        val cw = min(168f, w * 0.24f)
        val clock = Box(m, top, cw, min(104f, all * 0.5f))
        val slots = HashMap<Slot, Box>()
        if (foot - clock.b - 8 >= 64) slots[Slot.SKY] = Box(m, clock.b + 8, cw, foot - clock.b - 8)
        val bx = m + cw + 18; val bw = (w - bx - m) * 0.45f
        slots[Slot.BIG] = Box(bx, top, bw, all)
        val ix = bx + bw + 18; val iw = w - m - ix
        val cols = floor(iw / 74).toInt().coerceIn(3, 6); val fit = floor(all / 84).toInt().coerceAtLeast(1)
        return Plan(clock, slots, Box(ix, top, iw, all), cols, rowsFor(icons, cols).coerceAtMost(fit), dock)
    }

    private fun rowsFor(n: Int, cols: Int) = ceil(n / cols.toFloat()).toInt().coerceAtLeast(1)

    const val DOCK = 84f
    const val GAP = 12f
    /** An icon, its name and the air round them. */
    const val CELL = 90f
    private const val SMALL = 108f

    // ---- Categories ------------------------------------------------------------------------------

    /** In the order they are shown. His own come after these. */
    val CATEGORIES = listOf("Cerniera", "People", "Media", "Work", "Money", "Out and about", "Reading", "Games", "Phone", "Everyday")
    const val HIDDEN = "Hidden"

    private val KNOWN = listOf(
        "People" to listOf("dialer", "messaging", "contacts", "incallui", "whatsapp", "telegram", "securesms", "facebook", "instagram", "snapchat", "discord", "linkedin",
            "twitter", "threads", "gm", "email", "outlook", "meetings", "tachyon", "zoom", "skype", "viber", "reddit"),
        "Money" to listOf("bank", "barclays", "monzo", "starling", "revolut", "hsbc", "natwest", "lloyds", "halifax", "santander", "nationwide", "paypal", "wallet", "walletnfcrel", "spay",
            "samsungpay", "klarna", "amex", "americanexpress", "chase", "ebay", "amazon", "shopping", "vinted", "etsy", "tesco", "sainsburys", "asda", "argos", "asos"),
        "Out and about" to listOf("maps", "waze", "uber", "ubercab", "ubereats", "deliveroo", "justeat", "trainline", "nationalrail", "lner", "citymapper", "booking", "airbnb", "skyscanner",
            "easyjet", "ryanair", "britishairways", "parking", "ringgo", "paybyphone", "weather", "tripadvisor", "strava"),
        "Everyday" to listOf("sbrowser", "chrome", "browser", "firefox", "opera", "edge"),
        "Media" to listOf("camera", "camera2", "gallery", "gallery3d", "photos", "spotify", "music", "youtube", "netflix", "primevideo", "amazonvideo", "avod", "disneyplus", "disney", "iplayer", "bbciplayer", "sounds", "audible", "sonos",
            "sonosone", "sonoscontroller", "plex", "vlc", "poweramp", "podcasts", "itv", "all4", "nowtv", "skygo", "soundcloud", "shazam", "tidal", "deezer", "maxmpz"),
        "Work" to listOf("teams", "slack", "word", "excel", "powerpoint", "office", "officehubrow", "onenote", "skydrive", "onedrive", "docs", "sheets", "slides", "drive", "notion", "notes", "todos", "trello", "asana",
            "github", "powerbi", "powerbim", "tableau", "adobe", "scanner", "anthropic", "claude", "chatgpt", "openai", "bard", "gemini", "copilot", "calendar"),
        "Reading" to listOf("news", "bbc", "guardian", "ft", "medium", "theathletic", "athletic", "kindle", "books", "economist", "pocket", "flipboard", "skysports", "sport", "sports", "onefootball"),
        "Phone" to listOf("settings", "myfiles", "documentsui", "voicerecorder", "recorder", "authenticator", "vending", "galaxyapps", "samsungapps", "tips", "oneconnect", "wearable", "watchmanager", "lool",
            "smartthings", "mobileservice", "members", "voc", "knox", "securefolder", "clockpackage", "deskclock", "calculator", "popupcalculator"),
    )

    /**
     * The category an app falls in until he says otherwise: the family's own first, then apps known by a word of their
     * package's name, then what the app says of itself ([declared], Android's own number for it, -1 for none).
     */
    fun category(pkg: String, declared: Int): String {
        if (pkg.startsWith("com.cerniera.") || pkg.startsWith("com.fergusonconsultancy.")) return "Cerniera"
        val words = pkg.lowercase().split('.', '_', '-').drop(1).toSet()
        if (declared == 0) return "Games"
        KNOWN.firstOrNull { (_, of) -> of.any { it in words } }?.let { return it.first }
        return when (declared) { 1, 2, 3 -> "Media"; 4 -> "People"; 5 -> "Reading"; 6 -> "Out and about"; 7 -> "Work"; else -> "Everyday" }
    }

    // ---- Order -----------------------------------------------------------------------------------

    /** [item] taken from where it is in [list] and put at [at]. Added if it wasn't there. */
    fun <T> moved(list: List<T>, item: T, at: Int): List<T> = (list - item).toMutableList().apply { add(at.coerceIn(0, size), item) }

    /** Which seat of the grid [x],[y] (from its corner) is over, in cells of [cw] x [ch]. */
    fun seatAt(x: Float, y: Float, cw: Float, ch: Float, cols: Int, count: Int): Int =
        (floor(max(0f, y) / ch).toInt() * cols + floor(x / cw).toInt().coerceIn(0, cols - 1)).coerceIn(0, max(0, count - 1))

    /**
     * Whether all apps end open when the finger leaves. [at]: how far up they are, 0 to 1; [opening]: the slide began
     * with them away; [last]: the finger's speed as it left, [whole]: over the whole slide, both dp a millisecond,
     * up is minus. Android calls the last speed nought when the finger's final moves arrive late, as they do when the
     * phone is busy, so a quick slide is also known by its whole.
     */
    fun opens(at: Float, opening: Boolean, last: Float, whole: Float): Boolean = when {
        abs(last) > 0.5f -> last < 0
        abs(whole) > 0.5f -> whole < 0
        else -> at > if (opening) 0.22f else 0.78f
    }

    /**
     * The home must always open. [failed]: how many times running it was started and didn't last. At three it stands
     * aside, and Android goes back to the home app he had.
     */
    fun standAside(failed: Int) = failed >= 3
}
