package com.fergusonconsultancy.foldtaskbar

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.AlarmClock
import android.provider.Settings
import android.util.SizeF
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import com.cerniera.kit.Crash
import com.cerniera.kit.Kit
import com.fergusonconsultancy.foldtaskbar.HomeRules.Slot
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Atrio (Job 52, 2 Jan 2027): a home screen of our own, as a one-page trial. Mechack: "bring certain cerniera-studio
 * apps together to create a home launcher of sorts". The wallpaper is Solco's, the large place is Momento's, the rest
 * are the family's own widgets, and the bar is the one he already uses: the page stops where the bar begins.
 *
 * Never offered to Android until he tries it from Fold Taskbar's settings. If it fails to last three times running it
 * withdraws itself, and Android goes back to the home app he had.
 */
class HomeActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    lateinit var apps: Apps; private set
    private lateinit var root: Root
    private lateinit var page: FrameLayout
    private lateinit var tray: HomeTray
    private lateinit var clock: LinearLayout
    private lateinit var time: TextClock
    private lateinit var date: TextClock
    private lateinit var grid: Cells
    private lateinit var dock: Dock
    private lateinit var menus: FrameLayout
    private lateinit var ghost: ImageView
    private lateinit var plaque: Plaque
    private val places = LinkedHashMap<Slot, Place>()
    private lateinit var host: HomeHost
    private val widgets by lazy { AppWidgetManager.getInstance(this) }
    private var plan: HomeRules.Plan? = null
    /** What is left of the screen for the page, in pixels: Android's strips and the bar taken off. */
    private val room = Rect()
    private var insets: WindowInsets? = null
    private var ink = Kit.Fixed.IVORY
    private var ready = false
    @Volatile var front = false; private set

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        val failed = HomeStore.failed(this)
        if (HomeRules.standAside(failed)) {
            HomeStore.starting(this, 0); EventLog.add(this, "Atrio stood aside after failing $failed times: Android goes back to the home app before it")
            runCatching { HomeStore.offer(this, false) }; finish(); return
        }
        HomeStore.starting(this, failed + 1); main.postDelayed({ HomeStore.starting(this, 0) }, LASTED_MS)
        Crash.install(this, "Fold Taskbar")
        apps = TaskbarService.instance?.homeApps ?: Apps(this)
        host = HomeHost(this)
        window.setDecorFitsSystemWindows(false)
        seeWallpaper(null)
        build()
        setContentView(root)
        up = this; ready = true
        Dots.changed = { dots() }
        runCatching { WallpaperManager.getInstance(this).addOnColorsChangedListener(wallpaperChanged, main) }
        if (TaskbarService.instance == null) runCatching { apps.onPackagesChanged { packagesChanged() } }
        load()
    }

    private val wallpaperChanged = WallpaperManager.OnColorsChangedListener { c, which -> if (which and WallpaperManager.FLAG_SYSTEM != 0) { seeWallpaper(c); paint() } }

    /** Ivory over a dark wallpaper, iron over a light one, as Android itself judges it. */
    private fun seeWallpaper(c: WallpaperColors?) {
        val colors = c ?: runCatching { WallpaperManager.getInstance(this).getWallpaperColors(WallpaperManager.FLAG_SYSTEM) }.getOrNull()
        val pale = (colors?.colorHints ?: 0) and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0
        ink = if (pale) 0xFF1D1B19.toInt() else Kit.Fixed.IVORY
        window.decorView.windowInsetsController?.setSystemBarsAppearance(if (pale) BARS else 0, BARS)
    }

    private fun load() { Thread {
        runCatching { if (TaskbarService.instance == null) apps.preload() else apps.all().forEach { apps.icon(it.pkg) } }
        main.post { if (!isDestroyed) { fillIcons(); tray.fill() } }
    }.start() }

    /** An app came, went or changed. Called by the bar's service too, once it has read them again. */
    fun packagesChanged() { if (ready && !isDestroyed) { if (TaskbarService.instance == null) apps.forget(); load() } }

    override fun onStart() { super.onStart(); if (!ready) return; runCatching { host.startListening() }; showWidgets() }
    override fun onResume() { super.onResume(); if (!ready) return; front = true; seeWallpaper(null); paint(); fillIcons(); dots(); arrange(); TaskbarService.instance?.homeMoved() }
    override fun onPause() { super.onPause(); front = false }
    override fun onStop() { super.onStop(); if (!ready) return
        HomeStore.starting(this, 0); runCatching { host.stopListening() }; closeMenu(); closePicker(); root.letGo(); setTray(false, animate = false) }
    override fun onDestroy() { super.onDestroy(); if (!ready) return
        if (up === this) { up = null; Dots.changed = null }; runCatching { WallpaperManager.getInstance(this).removeOnColorsChangedListener(wallpaperChanged) }; main.removeCallbacksAndMessages(null) }
    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); if (ready) { closeMenu(); root.letGo(); root.post { arrange(force = true) } } }

    /** Home pressed while already home: everything over the page is put away. */
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); if (!ready) return; closeMenu(); closePicker(); setTray(false) }
    @Deprecated("Deprecated in Java") override fun onBackPressed() { if (!ready) return; when { menus.childCount > 0 -> closeMenu(); picker != null -> closePicker(); trayAt > 0f -> setTray(false) } }

    // ---- The page ----------------------------------------------------------------------------------

    private fun build() {
        root = Root(this)
        page = FrameLayout(this).apply { clipChildren = false; clipToPadding = false }
        time = TextClock(this).apply { format24Hour = "HH:mm"; format12Hour = "h:mm"; typeface = Kit.display(this@HomeActivity); includeFontPadding = false; maxLines = 1 }
        date = TextClock(this).apply { format24Hour = "EEEE d MMMM"; format12Hour = "EEEE d MMMM"; typeface = Kit.sans(this@HomeActivity, 450); maxLines = 1 }
        clock = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; addView(time); addView(date); isClickable = true; isFocusable = true; contentDescription = "Clock"; setOnClickListener { it.tick(); openClock() } }
        page.addView(clock)
        for (s in Slot.entries) { val p = Place(this, s) { if (s == Slot.BIG && places.values.all { it.widget == null }) bringIn() else pick(s) }; places[s] = p; page.addView(p) }
        grid = Cells(this, 4, 3); page.addView(grid)
        dock = Dock(this) { toggleTray() }; page.addView(dock)
        tray = HomeTray(this).apply { visibility = View.INVISIBLE }
        menus = FrameLayout(this).apply { visibility = View.GONE; setOnClickListener { closeMenu() }; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        ghost = ImageView(this).apply { visibility = View.GONE; elevation = dp(20).toFloat() }
        plaque = Plaque(this)
        root.addView(page, FrameLayout.LayoutParams(-1, -1)); root.addView(tray, FrameLayout.LayoutParams(-1, -1))
        root.addView(plaque, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        root.addView(menus, FrameLayout.LayoutParams(-1, -1)); root.addView(ghost, FrameLayout.LayoutParams(-2, -2))
        root.setOnApplyWindowInsetsListener { _, i -> insets = i; root.post { arrange() }; i }
        root.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) root.post { arrange() } }
        paint()
    }

    private fun paint() { if (!::time.isInitialized) return
        val shade = if (AppIcon.light(ink)) 0xCC0A0E0C.toInt() else 0x99FFFFFF.toInt()
        for (t in listOf<TextView>(time, date)) { t.setTextColor(ink); t.setShadowLayer(dp(4).toFloat(), 0f, 0f, shade) } }

    /** Whether the bar stands over this screen. Without it (the cover, or switched off) the page has its own dock. */
    private fun barHere() = min(root.width, root.height) >= dp(600) && TaskbarService.instance != null

    private var arranged = ""
    fun arrange(force: Boolean = false) {
        if (!ready || root.width == 0) return
        val i = insets ?: return; val sys = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()); val keys = i.getInsets(WindowInsets.Type.ime()).bottom
        val bar = barHere(); val dockHere = !bar
        val r = Rect(sys.left, sys.top, root.width - sys.right, root.height - sys.bottom)
        if (bar) TaskbarService.instance?.homeRoom()?.let { if (!r.intersect(it)) Unit }
        val n = (HomeStore.icons(this) ?: emptyList()).size
        val key = "$r|$dockHere|$n|$keys|${root.width}x${root.height}|${resources.displayMetrics.density}|${resources.configuration.fontScale}"
        if (key == arranged && !force) return
        arranged = key; room.set(r)
        val d = resources.displayMetrics.density
        val p = HomeRules.plan(r.width() / d, r.height() / d, n, dockHere); plan = p
        fun View.at(b: HomeRules.Box) { layoutParams = FrameLayout.LayoutParams((b.w * d).toInt(), (b.h * d).toInt()).apply { leftMargin = r.left + (b.x * d).toInt(); topMargin = r.top + (b.y * d).toInt() } }
        clock.at(p.clock)
        // The figures as large as their place allows, the date in its own line beneath
        val big = min(p.clock.h * 0.60f, p.clock.w / 2.5f); time.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, big * d); date.textSize = if (p.clock.h > 110) 19f else 15.5f
        for ((s, f) in places) { val b = p.slots[s]; f.visibility = if (b == null) View.GONE else View.VISIBLE
            if (b != null) { f.at(b); measureWidget(s) } }
        grid.cols = p.cols; grid.rows = p.rows; grid.at(p.icons)
        dock.visibility = if (p.dock != null) View.VISIBLE else View.GONE
        p.dock?.let { dock.at(it); dock.under = root.height - r.bottom; dock.layoutParams = (dock.layoutParams as FrameLayout.LayoutParams).apply { leftMargin = 0; width = root.width; height += dock.under }; fillDock() }
        fillIcons()
        val foot = max(root.height - r.bottom + (if (dockHere) (HomeRules.DOCK * d).toInt() else 0), keys) + dp(10)
        tray.setPadding(r.left + dp(16), r.top + dp(10), root.width - r.right + dp(16), foot); tray.shape(r.width() / d >= 560)
        plaque.layoutParams = (plaque.layoutParams as FrameLayout.LayoutParams).apply { bottomMargin = foot + dp(6) }
        places.values.forEach { label(it) }
        showTray()
        page.requestLayout()
    }

    private fun label(p: Place) = when (p.slot) {
        Slot.BIG -> if (places.values.all { it.widget == null }) p.say("Your widgets go here", "Bring in Momento, Nodo, Riserva, Dorso and Cielo") else p.say(null, "Add a widget")
        Slot.SKY -> p.say(null, "Add the weather")
        else -> p.say(null, "Add a widget")
    }

    // ---- Icons ---------------------------------------------------------------------------------------

    fun icon(a: AppEntry, sizeDp: Int, color: Int, tray: Boolean = false, named: Boolean = true) = AppIcon(this, a, apps.icon(a.pkg), sizeDp, color, named).apply {
        waiting = a.pkg in Dots.on
        if (carrying?.pkg == a.pkg) alpha = 0.3f
        setOnClickListener { it.tick(); open(a.pkg, it) }
        setOnLongClickListener { v -> root.take(Held(pkg = a.pkg, view = v, fromTray = tray)); appMenu(a.pkg, v, tray); true }
    }

    private fun home(): List<String> = HomeStore.icons(this) ?: firstIcons().also { if (it.isNotEmpty()) HomeStore.setIcons(this, it) }

    /** What the home starts with: the family first, then what every phone is used for. The apps already on the bar are left to it. */
    private fun firstIcons(): List<String> {
        val all = apps.all(); if (all.isEmpty()) return emptyList(); val pinned = Prefs.pinned(this)
        fun named(vararg l: String) = l.mapNotNull { n -> all.firstOrNull { it.label.equals(n, true) }?.pkg }
        return (named("Camera", "Gallery", "Photos", "Calendar", "Maps", "Schedario", "Dorso", "Nastro", "Sveglia", "Abaco", "Officina", "Cielo", "Nodo", "Riserva", "Indagine", "Spotify", "Settings") + all.filter { HomeRules.category(it.pkg, -1) == "Cerniera" }.map { it.pkg })
            .distinct().filter { it !in pinned }.take(16).ifEmpty { all.take(8).map { it.pkg } }
    }

    private fun fillIcons() {
        if (!ready) return
        val p = plan ?: return; val hidden = HomeStore.hidden(this)
        val show = home().filter { it !in hidden }.mapNotNull { apps.entry(it) }.take(p.seats)
        val was = (0 until grid.childCount).associate { (grid.getChildAt(it) as AppIcon).app.pkg to grid.getChildAt(it) as AppIcon }
        val cell = p.icons.w / p.cols; val size = if (cell < 72 || p.icons.h / p.rows < 84) 50 else 58
        val key = "$size|$ink|${apps.hashCode()}|${resources.displayMetrics.densityDpi}|${resources.configuration.fontScale}"; val fresh = key != iconKey; iconKey = key
        grid.removeAllViews()
        for (a in show) grid.addView(was[a.pkg]?.takeIf { !fresh && it.app == a && it.hasPicture } ?: icon(a, size, ink))
        fillDock()
    }
    private var iconKey = ""
    private val AppIcon.hasPicture get() = compoundDrawables[1] != null

    private fun fillDock() { if (dock.visibility != View.VISIBLE || root.width == 0) return
        val hidden = HomeStore.hidden(this)
        dock.show(Prefs.pinned(this).filter { it !in hidden }.mapNotNull { apps.entry(it) }.take(dock.room(root.width)).map { icon(it, 50, ink, named = false).apply { setPadding(0, dp(4), 0, dp(4)) } }) }

    private fun dots() { fun see(v: View) { if (v is AppIcon) v.waiting = v.app.pkg in Dots.on else if (v is android.view.ViewGroup) for (i in 0 until v.childCount) see(v.getChildAt(i)) }; see(grid); see(dock); see(tray) }

    /** Opened with the bar's own motion where the bar is, so an app arrives as it does from the bar. */
    fun open(pkg: String, v: View?) {
        HomeStore.used(this, pkg); closeMenu()
        val s = TaskbarService.instance
        if (s != null && barHere() && s.openFromHome(pkg, v)) return
        val e = apps.entry(pkg) ?: return
        val at = v?.takeIf { it.isAttachedToWindow }?.let { val l = IntArray(2); it.getLocationOnScreen(l); Rect(l[0], l[1], l[0] + it.width, l[1] + it.height) }
        val o = v?.takeIf { it.isAttachedToWindow }?.let { ActivityOptions.makeScaleUpAnimation(it, 0, 0, it.width, it.height).toBundle() }
        runCatching { getSystemService(LauncherApps::class.java).startMainActivity(e.component, Process.myUserHandle(), at, o) }.onFailure { plaque.say("${e.label} wouldn't open") }
    }

    private fun openClock() {
        val mine = apps.all().firstOrNull { it.label.equals("Sveglia", true) }
        if (mine != null) open(mine.pkg, clock) else runCatching { startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS)) }
    }

    // ---- The hold menu -------------------------------------------------------------------------------

    private fun appMenu(pkg: String, v: View, inTray: Boolean) {
        val e = apps.entry(pkg) ?: return; val hidden = pkg in HomeStore.hidden(this)
        if (hidden) { showMenu(e.label, listOf<Pair<CharSequence, () -> Unit>>("Show again" to { unhide(pkg) }), v); return }
        val onHome = pkg in home(); val pinned = pkg in Prefs.pinned(this)
        val quick = shortcuts(pkg).map { s -> (s.shortLabel ?: s.longLabel ?: "") to { closeMenu(); runCatching { getSystemService(LauncherApps::class.java).startShortcut(s, null, null) }.onFailure { plaque.say("${e.label} refused it") }; Unit } }
        val rows = quick + buildList<Pair<CharSequence, () -> Unit>> {
            if (!onHome) add("Put on the home screen" to { closeMenu(); HomeStore.setIcons(this@HomeActivity, home() + pkg); arrange(); fillIcons()
                plaque.say(if (home().indexOf(pkg) < (plan?.seats ?: 0)) "${e.label} is on the home screen" else "${e.label} is added. It shows once there is a place free") { HomeStore.setIcons(this@HomeActivity, home() - pkg); arrange(); fillIcons() } })
            add((if (pinned) "Unpin from taskbar" else "Pin to taskbar") to { closeMenu(); pin(pkg, e.label, !pinned) })
            if (inTray) add("Move to another category" to { categories(pkg, v) })
            add("App info" to { closeMenu(); runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))) }; Unit })
        }
        val off = buildList<Pair<CharSequence, () -> Unit>> {
            if (onHome && !inTray) add("Take off the home screen" to { closeMenu(); val at = home().indexOf(pkg); HomeStore.setIcons(this@HomeActivity, home() - pkg); arrange(); fillIcons()
                plaque.say("${e.label} is off the home screen") { HomeStore.setIcons(this@HomeActivity, HomeRules.moved(home(), pkg, at)); arrange(); fillIcons() } })
            add("Hide" to { hide(pkg) })
        }
        showMenu(e.label, rows, v, off)
    }

    private fun shortcuts(pkg: String): List<ShortcutInfo> { val l = getSystemService(LauncherApps::class.java)
        if (!runCatching { l.hasShortcutHostPermission() }.getOrDefault(false)) return emptyList()
        return runCatching { l.getShortcuts(LauncherApps.ShortcutQuery().setPackage(pkg).setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST), Process.myUserHandle()) }
            .getOrNull().orEmpty().filter { it.isEnabled }.sortedWith(compareBy({ !it.isDeclaredInManifest }, { it.rank })).take(3) }

    private fun pin(pkg: String, label: String, on: Boolean) {
        val at = Prefs.pinned(this).indexOf(pkg); Prefs.togglePin(this, pkg); if (on) Prefs.trayRemove(this, pkg); fillDock()
        plaque.say(if (on) "$label is on the taskbar" else "$label is off the taskbar") { if (on) Prefs.togglePin(this, pkg) else Prefs.restorePin(this, pkg, at); fillDock() }
    }

    /** From the home, the bar, all apps and search. Android's own settings still list it. */
    private fun hide(pkg: String) {
        closeMenu(); val e = apps.entry(pkg) ?: return; val pins = Prefs.pinned(this); val at = pins.indexOf(pkg)
        if (pkg == "com.android.settings") { plaque.say("Settings stays in view: it is the way back from most things"); return }
        HomeStore.setHidden(this, pkg, true); if (at >= 0) Prefs.togglePin(this, pkg); Prefs.forgetRecent(this, pkg); refill()
        plaque.say("${e.label} is hidden") { HomeStore.setHidden(this, pkg, false); if (at >= 0) Prefs.restorePin(this, pkg, at); refill() }
    }
    private fun unhide(pkg: String) { closeMenu(); HomeStore.setHidden(this, pkg, false); refill(); plaque.say("${apps.entry(pkg)?.label} is back in ${HomeStore.categoryOf(this, pkg)}") }
    private fun refill() { fillIcons(); tray.fill(); TaskbarService.instance?.homeHid() }

    private fun file(pkg: String, to: String) {
        val was = HomeStore.filed(this)[pkg]; if (HomeStore.categoryOf(this, pkg) == to) { tray.fill(); return }
        HomeStore.file(this, pkg, to); tray.fill(); plaque.say("${apps.entry(pkg)?.label} is now in $to") { HomeStore.file(this, pkg, was); tray.fill() } }

    private fun categories(pkg: String, v: View) { closeMenu(); val now = HomeStore.categoryOf(this, pkg)
        showMenu("${apps.entry(pkg)?.label} belongs in", (HomeRules.CATEGORIES + HomeStore.ownCategories(this)).filter { it != now }.map { c -> c to { closeMenu(); file(pkg, c) } }, v,
            listOf<Pair<CharSequence, () -> Unit>>("New category" to { closeMenu(); newCategory(pkg) })) }

    private fun newCategory(pkg: String) {
        val edit = android.widget.EditText(this).apply { hint = "Its name"; setSingleLine(); filters = arrayOf(android.text.InputFilter.LengthFilter(24)) }
        val box = FrameLayout(this).apply { setPadding(dp(22), dp(8), dp(22), 0); addView(edit) }
        android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("New category").setView(box).setNegativeButton("Cancel", null).setPositiveButton("Add") { _, _ ->
            val n = edit.text.toString().trim(); if (n.isNotEmpty()) { val same = (HomeRules.CATEGORIES + HomeStore.ownCategories(this)).firstOrNull { it.equals(n, true) }
                if (same == null) HomeStore.addCategory(this, n); file(pkg, same ?: n) } }.show()
    }

    private fun showMenu(title: String, rows: List<Pair<CharSequence, () -> Unit>>, v: View, after: List<Pair<CharSequence, () -> Unit>> = emptyList()) {
        closeMenu()
        val menu = ScrollView(this).apply { isVerticalScrollBarEnabled = false; isClickable = true; clipToPadding = false; addView(ActionMenu(this@HomeActivity, Finish.SMOKE, title, rows, after = after).apply { elevation = 0f; background = solid(this@HomeActivity) }) }
        val tall = room.height() - dp(16)
        menu.measure(View.MeasureSpec.makeMeasureSpec(root.width - dp(24), View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(tall, View.MeasureSpec.AT_MOST))
        val at = IntArray(2); v.getLocationInWindow(at); val mw = menu.measuredWidth; val mh = menu.measuredHeight
        val x = (at[0] + v.width / 2 - mw / 2).coerceIn(dp(10), max(dp(10), root.width - mw - dp(10)))
        val above = at[1] - mh - dp(6); val y = (if (above >= room.top) above else at[1] + v.height + dp(6)).coerceIn(room.top + dp(4), max(room.top + dp(4), root.height - dp(20) - mh - (root.height - room.bottom)))
        menus.visibility = View.VISIBLE; menus.addView(menu, FrameLayout.LayoutParams(mw, mh).apply { leftMargin = x; topMargin = y })
        menu.alpha = 0f; menu.scaleX = 0.96f; menu.scaleY = 0.96f; menu.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(Kit.QUICK).setInterpolator(Kit.ease).start()
    }
    fun closeMenu() { if (!::menus.isInitialized) return; menus.removeAllViews(); menus.visibility = View.GONE }

    private fun pageMenu(x: Float, y: Float) {
        val spot = View(this); page.addView(spot, FrameLayout.LayoutParams(1, 1).apply { leftMargin = x.toInt(); topMargin = y.toInt() }); spot.post {
            showMenu("Atrio", buildList {
                if (places.values.any { it.visibility == View.VISIBLE && it.widget == null }) add("Bring in my widgets" to { closeMenu(); bringIn() })
                add("Wallpaper" to { closeMenu(); runCatching { startActivity(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), "Wallpaper")) }; Unit })
                add("Taskbar settings" to { closeMenu(); startActivity(Intent(this@HomeActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) })
                add("Change the home app" to { closeMenu(); runCatching { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }; Unit })
            }, spot); page.removeView(spot) } }

    // ---- Widgets --------------------------------------------------------------------------------------

    private val views = HashMap<Int, HomeWidget>()
    private val asked = ArrayDeque<Pair<Slot, ComponentName>>()
    private var binding: Triple<Slot, Int, ComponentName>? = null

    private fun showWidgets() { for ((s, p) in places) { val id = HomeStore.widget(this, s)
        val info = id?.let { runCatching { widgets.getAppWidgetInfo(it) }.getOrNull() }
        // Its app is gone: the place is free again
        if (id != null && info == null) { runCatching { host.deleteAppWidgetId(id) }; views.remove(id); HomeStore.setWidget(this, s, null); p.hold(null); continue }
        if (id == null || info == null) { p.hold(null); continue }
        val v = views[id] ?: runCatching { host.createView(this, id, info) as HomeWidget }.getOrNull()?.also { views[id] = it; it.onHold = { w -> heldWidget(w) } }
        p.hold(v); measureWidget(s) }
        places.values.forEach { label(it) } }

    private fun slotOf(w: HomeWidget) = places.entries.firstOrNull { it.value.widget === w }?.key

    /**
     * Told the one size it has now, and again when the phone is opened or turned. Told both screens' sizes at once (the
     * first round), the family's widgets took them for one place seen two ways and drew one too small for it.
     */
    private fun sizeOf(s: Slot): SizeF? = plan?.slots?.get(s)?.let { SizeF(it.w.toInt().toFloat(), it.h.toInt().toFloat()) }
    private val told = HashMap<Int, SizeF>()
    private fun measureWidget(s: Slot) { val w = places[s]?.widget ?: return; val z = sizeOf(s) ?: return
        if (told[w.appWidgetId] == z) return
        // Straight to Android, not through the view, which would take off a margin the places here don't have
        runCatching { widgets.updateAppWidgetOptions(w.appWidgetId, options(s)) }.onSuccess { told[w.appWidgetId] = z } }

    private fun options(s: Slot) = Bundle().apply { val z = sizeOf(s) ?: return@apply
        putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(z))
        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, z.width.toInt()); putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, z.width.toInt())
        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, z.height.toInt()); putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, z.height.toInt()) }

    /** The family's own, each in the place made for it. Momento has the large one: it is the widget that changes with the hour. */
    private fun bringIn() {
        val all = widgets.installedProviders
        fun find(end: String) = all.firstOrNull { it.provider.className.endsWith(end) && (it.provider.packageName.startsWith("com.cerniera.") || it.provider.packageName.startsWith("com.fergusonconsultancy.")) }?.provider
        val want = listOf(Slot.BIG to ".MomentoWidget", Slot.A to ".NodoWidget", Slot.B to ".GaugeWidget", Slot.C to ".Nightstand", Slot.D to ".MusicCompact", Slot.SKY to ".SkyWidget")
        asked.clear(); for ((s, end) in want) if (places[s]?.widget == null) find(end)?.let { asked += s to it }
        if (asked.isEmpty()) { plaque.say("None of the family's widgets are on this phone yet. Hold a place to choose another"); pick(Slot.BIG); return }
        bindNext()
    }

    private fun bindNext() {
        val (s, c) = asked.removeFirstOrNull() ?: run { arrange(force = true); return }
        val id = runCatching { host.allocateAppWidgetId() }.getOrNull() ?: return
        binding = Triple(s, id, c)
        if (runCatching { widgets.bindAppWidgetIdIfAllowed(id, c, options(s)) }.getOrDefault(false)) bound()
        // Android asks once, with "always allow", before any home app may show widgets
        else runCatching { startActivityForResult(Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id).putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, c).putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, options(s)), BIND) }
            .onFailure { refused("Android wouldn't ask about widgets here") }
    }

    private fun bound() { val (s, id, _) = binding ?: return
        val info = widgets.getAppWidgetInfo(id) ?: return refused("That widget couldn't be added")
        val must = info.configure != null && info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL == 0
        if (must) runCatching { host.startAppWidgetConfigureActivityForResult(this, id, 0, SET_UP, null) }.onFailure { settled(s, id) } else settled(s, id) }

    private fun settled(s: Slot, id: Int) { binding = null
        HomeStore.widget(this, s)?.let { old -> runCatching { host.deleteAppWidgetId(old) }; views.remove(old) }
        HomeStore.setWidget(this, s, id); showWidgets(); bindNext() }
    private fun refused(why: String?) { binding?.let { runCatching { host.deleteAppWidgetId(it.second) } }; binding = null; asked.clear(); why?.let { plaque.say(it) } }

    @Deprecated("Deprecated in Java") override fun onActivityResult(request: Int, result: Int, data: Intent?) { if (!ready) return
        val b = binding
        when (request) { BIND -> if (result == RESULT_OK) bound() else refused("No widgets were added")
            SET_UP -> if (b != null) { if (result == RESULT_OK) settled(b.first, b.second) else refused(null) } } }

    private fun heldWidget(w: HomeWidget) { val s = slotOf(w) ?: return; val id = HomeStore.widget(this, s) ?: return; val info = widgets.getAppWidgetInfo(id) ?: return
        w.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); root.take(Held(slot = s, view = w))
        showMenu(info.loadLabel(packageManager) ?: "Widget", buildList<Pair<CharSequence, () -> Unit>> {
            if (s != Slot.BIG) add("Put in the large place" to { closeMenu(); swap(s, Slot.BIG) })
            add("Choose another" to { closeMenu(); pick(s) })
            if (info.configure != null && info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0) add("Set it up" to { closeMenu(); runCatching { host.startAppWidgetConfigureActivityForResult(this@HomeActivity, id, 0, AGAIN, null) }; Unit })
        }, w, listOf<Pair<CharSequence, () -> Unit>>("Take away" to { closeMenu(); HomeStore.setWidget(this, s, null); showWidgets()
            plaque.say("${info.loadLabel(packageManager)} is taken away") { HomeStore.widget(this, s)?.let { runCatching { host.deleteAppWidgetId(it) } }; HomeStore.setWidget(this, s, id); showWidgets() } })) }

    private fun swap(a: Slot, b: Slot) { val x = HomeStore.widget(this, a); val y = HomeStore.widget(this, b); places[a]?.hold(null); places[b]?.hold(null)
        HomeStore.setWidget(this, a, y); HomeStore.setWidget(this, b, x); showWidgets()
        for (s in listOf(a, b)) places[s]?.widget?.let { it.alpha = 0.2f; it.scaleX = 0.94f; it.scaleY = 0.94f; it.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(Kit.GLIDE).setInterpolator(Kit.ease).start() } }

    private var picker: WidgetPicker? = null
    private fun pick(s: Slot) { closePicker()
        val all = widgets.installedProviders.filter { it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }
            .map { it to (apps.entry(it.provider.packageName)?.label ?: runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(it.provider.packageName, 0)).toString() }.getOrDefault("")) }
            .sortedWith(compareBy({ HomeRules.category(it.first.provider.packageName, -1) != "Cerniera" }, { it.second.lowercase() }))
        picker = WidgetPicker(this, if (s == Slot.BIG) "For the large place" else "Choose a widget", all.map { (i, app) -> Triple(i.loadLabel(packageManager) ?: app, app, apps.icon(i.provider.packageName)) },
            { n -> closePicker(); asked.clear(); asked += s to all[n].first.provider; bindNext() }, { closePicker() }).also {
            it.setPadding(room.left + dp(16), room.top + dp(10), root.width - room.right + dp(16), root.height - room.bottom); root.addView(it, root.indexOfChild(plaque), FrameLayout.LayoutParams(-1, -1)) } }
    private fun closePicker() { picker?.let { root.removeView(it) }; picker = null }

    // ---- All apps ------------------------------------------------------------------------------------

    /** 0 put away, 1 open; it follows the finger between. */
    private var trayAt = 0f
    private var trayRun: android.animation.ValueAnimator? = null
    val trayOpen get() = trayAt > 0.5f
    fun toggleTray() = setTray(!trayOpen)
    fun setTray(open: Boolean, animate: Boolean = true, speed: Float = 0f) {
        if (!::tray.isInitialized) return
        trayRun?.cancel(); val to = if (open) 1f else 0f
        if (open && trayAt == 0f) tray.opened(); if (!open) tray.closed()
        if (!animate || trayAt == to) { trayAt = to; showTray(); return }
        trayRun = android.animation.ValueAnimator.ofFloat(trayAt, to).apply { duration = (Kit.GLIDE * (0.45f + 0.55f * abs(to - trayAt)) / (1f + min(1f, abs(speed) / 4f))).toLong(); interpolator = Kit.ease
            addUpdateListener { trayAt = it.animatedValue as Float; showTray() }; start() }
    }
    private fun showTray() { tray.visibility = if (trayAt <= 0.001f) View.INVISIBLE else View.VISIBLE
        tray.translationY = (1 - trayAt) * root.height; tray.alpha = min(1f, trayAt * 2.5f); page.alpha = 1 - min(1f, trayAt * 1.5f); page.scaleX = 1 - 0.05f * trayAt; page.scaleY = page.scaleX
        page.visibility = if (trayAt > 0.98f) View.INVISIBLE else View.VISIBLE }

    // ---- Hold and carry ------------------------------------------------------------------------------

    /** What a long press has hold of: an app, or the widget in a place. */
    class Held(val pkg: String? = null, val slot: Slot? = null, val view: View, val fromTray: Boolean = false)
    var carrying: Held? = null; private set

    private fun lift(h: Held, x: Float, y: Float) {
        closeMenu(); val v = h.view
        val pic = if (h.pkg != null) { val s = dp(66); Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888).also { b -> apps.icon(h.pkg)?.apply { setBounds(0, 0, s, s); draw(Canvas(b)) } } }
            else runCatching { Bitmap.createBitmap(max(1, v.width), max(1, v.height), Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) } }.getOrNull()
        carrying = h; ghost.setImageBitmap(pic); ghost.visibility = View.VISIBLE
        val k = if (h.slot != null) min(1f, dp(170).toFloat() / max(1, v.width)) else 1f; ghost.scaleX = k; ghost.scaleY = k
        ghost.measure(0, 0)
        if (h.fromTray) { if (tray.sorting) tray.fill() else tray.alpha = 1f } else v.alpha = 0.25f
        carry(x, y)
    }

    private var over: Any? = null
    private fun carry(x: Float, y: Float) { val h = carrying ?: return
        ghost.translationX = x - ghost.measuredWidth / 2f; ghost.translationY = y - ghost.measuredHeight / 2f - (if (h.pkg != null) dp(30) else 0)
        when {
            h.slot != null -> { val s = placeAt(x, y)?.takeIf { it != h.slot }; if (s != over) { (over as? Slot)?.let { places[it]?.light(false) }; s?.let { places[it]?.light(true); root.tick() }; over = s } }
            h.fromTray -> { val c = if (tray.sorting) tray.under(x + rootX(), y + rootY()) else null; if (c != over) { if (c != null) root.tick(); over = c }
                // Near either end the list runs on
                if (y < tray.scroll.top + tray.paddingTop + dp(70)) tray.scroll.scrollBy(0, -dp(7)) else if (y > tray.height - tray.paddingBottom - dp(150)) tray.scroll.scrollBy(0, dp(7)) }
            else -> { val p = plan ?: return; val d = resources.displayMetrics.density; val b = p.icons; val ix = x - room.left - b.x * d; val iy = y - room.top - b.y * d
                if (ix > -dp(20) && iy > -dp(20) && ix < b.w * d + dp(20) && iy < b.h * d + dp(10)) {
                    val to = HomeRules.seatAt(ix, iy, b.w * d / p.cols, b.h * d / p.rows, p.cols, grid.childCount); val at = (0 until grid.childCount).indexOfFirst { (grid.getChildAt(it) as AppIcon).app.pkg == h.pkg }
                    if (at >= 0 && to != at && android.os.SystemClock.uptimeMillis() - moved > 180) { moved = android.os.SystemClock.uptimeMillis(); val v = grid.getChildAt(at); grid.slide = true; grid.removeViewAt(at); grid.addView(v, to); root.tick() }
                    over = "grid"
                } else over = if (y > room.bottom - (if (p.dock != null) HomeRules.DOCK * d else 0f)) "bar" else null }
        }
    }
    private var moved = 0L
    private fun rootX() = IntArray(2).also { root.getLocationOnScreen(it) }[0]
    private fun rootY() = IntArray(2).also { root.getLocationOnScreen(it) }[1]
    private fun placeAt(x: Float, y: Float): Slot? = places.entries.firstOrNull { (_, p) -> p.visibility == View.VISIBLE && x >= p.left && x < p.right && y >= p.top && y < p.bottom }?.key

    private fun putDown(done: Boolean) { val h = carrying ?: return; val to = over; carrying = null; over = null
        ghost.visibility = View.GONE; ghost.setImageBitmap(null); h.view.alpha = 1f; places.values.forEach { it.light(false) }; tray.unlight()
        when {
            h.slot != null -> if (done && to is Slot) swap(h.slot, to)
            h.fromTray -> { val pkg = h.pkg!!; val gone = pkg in HomeStore.hidden(this)
                if (done && to is String) { if (to == HomeRules.HIDDEN) { if (!gone) hide(pkg) } else if (gone) { HomeStore.file(this, pkg, to); unhide(pkg) } else file(pkg, to) }
                tray.fill() }
            else -> { val pkg = h.pkg!!
                if (done && to == "grid") { val shown = (0 until grid.childCount).map { (grid.getChildAt(it) as AppIcon).app.pkg }; HomeStore.setIcons(this, shown + home().filter { it !in shown }) }
                else if (done && to == "bar" && pkg !in Prefs.pinned(this)) pin(pkg, apps.entry(pkg)?.label ?: "It", true)
                fillIcons() }
        } }

    /**
     * All touch passes here first. Once something is held, the finger is the home's until it lifts: still, its menu
     * stays; moved, the thing is carried. Otherwise an upward slide brings all apps, following the finger, and a
     * downward one the notifications.
     */
    private inner class Root(c: Context) : FrameLayout(c) {
        private var held: Held? = null
        private var x0 = 0f; private var y0 = 0f; private var hx = 0f; private var hy = 0f; private var way = 0
        private val slop = ViewConfiguration.get(c).scaledTouchSlop
        private var speed: VelocityTracker? = null
        private var at0 = 0f
        private val long = Runnable { performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); way = 9; pageMenu(x0, y0) }

        fun take(h: Held) { held = h; hx = lx; hy = ly
            // What was being pressed is told the press is over; the finger is ours now
            val e = MotionEvent.obtain(0, android.os.SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, lx, ly, 0); super.dispatchTouchEvent(e); e.recycle() }
        fun letGo() { held = null; if (carrying != null) putDown(false); removeCallbacks(long) }
        private var lx = 0f; private var ly = 0f

        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            lx = e.x; ly = e.y
            val h = held ?: return super.dispatchTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { held = null; return super.dispatchTouchEvent(e) }
                MotionEvent.ACTION_MOVE -> if (carrying != null) carry(e.x, e.y) else if (far(e.x, e.y, hx, hy) > slop * 1.6f) lift(h, e.x, e.y)
                MotionEvent.ACTION_UP -> { held = null; putDown(true) }
                MotionEvent.ACTION_CANCEL -> { held = null; putDown(false) }
            }
            return true
        }

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            if (menus.childCount > 0 || picker != null) return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; way = 0; at0 = trayAt; speed?.recycle(); speed = VelocityTracker.obtain().apply { addMovement(e) } }
                MotionEvent.ACTION_MOVE -> { speed?.addMovement(e); return turn(e) }
            }
            return false
        }

        private fun follow(y: Float) { trayAt = (at0 - (y - y0 + (if (way == 1) slop * 1.8f else -slop * 1.8f)) / (height * 0.7f)).coerceIn(0f, 1f); showTray() }

        /** Whether this finger has become a slide of ours. */
        private fun turn(e: MotionEvent): Boolean { if (way != 0) return way < 9
            val dx = e.x - x0; val dy = e.y - y0; if (abs(dy) < slop * 1.8f || abs(dy) < abs(dx) * 1.2f) return false
            way = if (trayAt > 0.5f) (if (dy > 0 && tray.atTop() && y0 < tray.height - tray.paddingBottom - dp(130)) 2 else 8) else if (dy < 0) 1 else 3
            if (way == 8) return false
            removeCallbacks(long); if (way == 1) { trayRun?.cancel(); tray.opened() }; if (way == 2) trayRun?.cancel()
            return true }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            speed?.addMovement(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> if (trayAt == 0f) postDelayed(long, HomeWidget.HOLD_MS + 60)
                MotionEvent.ACTION_MOVE -> { if (far(e.x, e.y, x0, y0) > slop * 1.5f) removeCallbacks(long)
                    if (way == 0) turn(e)
                    if (way == 1 || way == 2) follow(e.y) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { removeCallbacks(long); speed?.computeCurrentVelocity(1000); val d = resources.displayMetrics.density
                    val last = (speed?.yVelocity ?: 0f) / d / 1000f; val whole = (e.y - y0) / d / max(1L, e.eventTime - e.downTime)
                    // A slide taken away by Android goes back to where it began
                    val stopped = e.actionMasked == MotionEvent.ACTION_CANCEL
                    when (way) { 1, 2 -> { if (!stopped) follow(e.y); setTray(if (stopped) way == 2 else HomeRules.opens(trayAt, way == 1, last, whole), speed = last) }
                        3 -> if (!stopped && e.y - y0 > dp(44)) TaskbarService.instance?.shade() }
                    way = 0 }
            }
            return true
        }
    }

    // ---- Tests, debug builds only ---------------------------------------------------------------------

    /** The largest picture in a place, in pixels: [width, height] as it is shown. */
    private fun drawn(p: Place): String { var w = 0; var h = 0
        fun see(v: View) { if (v.visibility != View.VISIBLE) return
            if (v is ImageView && v.drawable != null && v.width > 0) { val k = min(v.width / max(1f, v.drawable.intrinsicWidth.toFloat()), v.height / max(1f, v.drawable.intrinsicHeight.toFloat())); val a = (v.drawable.intrinsicWidth * k).toInt(); val b = (v.drawable.intrinsicHeight * k).toInt(); if (a * b > w * h) { w = a; h = b } }
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) see(v.getChildAt(i)) }
        p.widget?.let { see(it) }; return "[$w,$h]" }

    /** Where everything stands, for the emulator's walk to read and check. */
    private fun tell() { fun box(v: View): String { val l = IntArray(2); v.getLocationOnScreen(l); return "[${l[0]},${l[1]},${l[0] + v.width},${l[1] + v.height}]" }
        val j = "{\"room\":[${room.left},${room.top},${room.right},${room.bottom}],\"clock\":${box(clock)},\"slots\":{${places.filter { it.value.visibility == View.VISIBLE }.map { "\"${it.key}\":{\"at\":${box(it.value)},\"full\":${it.value.widget != null},\"drawn\":${drawn(it.value)}}" }.joinToString(",")}}," +
            "\"icons\":{${(0 until grid.childCount).joinToString(",") { "\"${(grid.getChildAt(it) as AppIcon).app.pkg}\":${box(grid.getChildAt(it))}" }}},\"dock\":${if (dock.visibility == View.VISIBLE) box(dock) else "null"},\"tray\":$trayOpen," +
            "\"panels\":[${tray.names().joinToString(",") { "\"$it\"" }}],\"hidden\":[${HomeStore.hidden(this).joinToString(",") { "\"$it\"" }}],\"menu\":${menus.childCount},\"search\":${box(tray.search)},\"asking\":\"${tray.asking}\",\"focus\":\"${currentFocus?.javaClass?.simpleName}\",\"undo\":${plaque.offered?.let { box(it) } ?: "null"}}"
        // A widget that shows nothing is described, so its log says what Android was given
        places.filter { it.value.visibility == View.VISIBLE && it.value.widget != null && drawn(it.value) == "[0,0]" }.forEach { (k, p) ->
            fun tree(v: View, n: Int) { android.util.Log.i("AtrioBlank", "$k ${"  ".repeat(n)}${v.javaClass.simpleName} ${v.width}x${v.height} vis=${v.visibility} a=${v.alpha}" + if (v is ImageView) " d=${v.drawable?.let { d -> "${d.intrinsicWidth}x${d.intrinsicHeight}" }}" else if (v is android.widget.TextView) " '${v.text}'" else "")
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) if (v.getChildAt(i).let { it !is FrameLayout || it.childCount > 0 }) tree(v.getChildAt(i), n + 1) }
            tree(p.widget!!, 0) }
        j.chunked(3000).forEachIndexed { n, part -> android.util.Log.i("Atrio", "$n $part") }; android.util.Log.i("Atrio", "end") }
    fun tellForTest() { if (ready) tell() }
    fun bringForTest() { if (ready) bringIn() }

    companion object {
        /** The home, while there is one. */
        @Volatile var up: HomeActivity? = null; private set
        /** In front of him now, not only running. */
        val inFront get() = up?.front == true
        private const val BARS = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        private const val LASTED_MS = 12_000L
        private const val BIND = 41; private const val SET_UP = 42; private const val AGAIN = 43
    }
}
