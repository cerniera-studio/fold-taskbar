package com.fergusonconsultancy.foldtaskbar

import com.cerniera.kit.*
import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.FrameLayout
import kotlin.math.abs

/**
 * Runs the taskbar. An accessibility service is the one kind of app Android lets draw
 * over every other app and ask for split screen, so the bar lives here.
 *
 * Steadiness rules, learned on the Fold:
 * - The bar's windows are created once and kept. Changes update the icons in place.
 * - Showing is instant; hiding waits until the reason to hide has lasted a moment, so the
 *   brief gaps during app transitions never blink the bar.
 * - Reading the window list happens off the main thread, so touches never queue behind it.
 */
class TaskbarService : AccessibilityService(), CapsuleActions, DragListener, GridDrag,
    SharedPreferences.OnSharedPreferenceChangeListener, android.hardware.SensorEventListener {

    private lateinit var wm: WindowManager
    private lateinit var apps: Apps
    private val main = Handler(Looper.getMainLooper())
    private val worker = HandlerThread("taskbar-scan").apply { start() }
    private val bg = Handler(worker.looper)
    /** Cortesia looks from here, so an app slow to answer never holds up the reading of the screen. */
    private val looker = HandlerThread("taskbar-cortesia").apply { start() }
    private val eyes = Handler(looker.looper)

    private val capsules = mutableListOf<Capsule>()
    private val hosts = mutableListOf<BarHost>()
    private var layoutKey = ""
    private var layoutLook = ""
    private var pendingKey: String? = null
    private var pendingKeyAt = 0L
    /** The screen the bar was laid out for: what every placement measures against, so a passing change cannot move it. */
    private var layoutBounds: Rect? = null
    private var barOn = false
    private var menuWindow: View? = null
    private lateinit var drawer: AppDrawer
    private lateinit var pour: Pour
    private var lastIconSummary: String? = null

    /** Picking the second app of a new pair from the grid. */
    private var pairingFirst: String? = null

    /** Auto-hide: whether the bar has been called up, and the strips that call it. */
    private var revealed = false
    private val stripWindows = mutableListOf<View>()

    /** Collapsed to a tab. */
    private var tab: TabView? = null
    /** While collapsing or expanding, the point the capsules fold into or grow out of. */
    private var morphTarget: Pair<Float, Float>? = null
    private val settling = mutableSetOf<Int>()
    /** Stallo: the app whose own place the bar is in now (null: the usual place), and the offer beside the bar. */
    private var stalled: String? = null
    private var ticket: StalloTicket? = null
    private var ticketFor: String? = null

    /** Apps with a window on screen right now, the focused one first. */
    @Volatile private var onScreen: List<String> = emptyList()
    /** Left edge of each app's window, to tell which side of a split each app is on. */
    @Volatile private var onScreenLeft: Map<String, Int> = emptyMap()
    @Volatile private var onScreenBounds: Map<String, Rect> = emptyMap()
    @Volatile private var keyboardTop: Int? = null
    /** Looks still to be taken at a keyboard that has just moved. Worker thread only. */
    private var keyboardLooks = 0
    private var keyboardDoubts = 0
    private val sight = KeyboardSight()
    /** Where the keyboard's window was last seen, up or not. Worker thread only. */
    private var keyboardAt: Int? = null
    /** Set when the bar is called back while a keyboard is up: the call wins until a keyboard next comes up. */
    @Volatile private var keyboardOverride = false
    @Volatile private var systemInFront = false
    @Volatile private var systemTitle: String? = null
    /**
     * 2 Nov 2026, the log showed the bar hidden for "a system panel (untitled)" until it was called
     * back from the Quick Settings tile, twice in three minutes. A call-back is the owner saying
     * nothing is in front that matters: that panel is ignored for as long as it stays listed.
     */
    @Volatile private var systemId = -1
    @Volatile private var ignoredSystemId = -1
    private var hidePackages: Set<String> = emptySet()
    /** The home apps (launchers). The bar belongs here more than anywhere. */
    @Volatile private var homes: Set<String> = emptySet()
    private var lastHideWhy: String? = null
    private var hubFront: String? = null
    private var hubWas = false

    /** On the home screen with the hub rule on: the bar is in full, and nothing sends it away. */
    private fun hubInFull() = Prefs.homeInFull(this) && atHome(onScreen.firstOrNull())
    /** Whether [pkg], in front, is a home screen. Atrio (Job 52) lives in this same app, as its settings do: only Atrio itself counts. */
    private fun atHome(pkg: String?) = pkg in homes || (pkg == packageName && HomeActivity.inFront)
    /** Where nothing lies beneath the bar, it has no reason to step back: at home, and by an app opened clear of it (Job 29). */
    private fun inFull() = hubInFull() || besideApp()
    private var noRecents: Set<String> = emptySet()

    /** Folding: true from the moment the hinge starts to close until the main screen is back. */
    @Volatile private var folding = false
    private lateinit var guide: DragGuide
    private var dragFromCurrent: String? = null

    /** Zoom's pictures of each app's last screen, kept in memory only, never saved. */
    private val snapshots = object : LinkedHashMap<String, Bitmap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > 8
    }
    /** Each picture's soft copy, for Fuoco's focus pull and depth: made once, off the main thread. */
    private val softs = object : LinkedHashMap<String, Bitmap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > 8
    }

    /** Where each picture's window was on screen when it was taken, so a switch lands exactly on it. */
    private val snapshotBounds = HashMap<String, Rect>()

    private var pendingOpen: String? = null
    private var pendingOpenAt = 0L
    private var dragFrom = IntArray(2)

    // ---- Lifecycle ----------------------------------------------------------------

    /** Nodo's knots that wait for an app: told when one comes to the front (NodoCues.kt). */
    private val nodoCues by lazy { NodoCues(this) }

    // Spiegato (31 Dec 2026): how long the phone was folded, for Nodo's knots that wait for the next unfold
    /** Beside the bar's health, not among its settings: a change to those lays the bar out again. */
    private val foldNote by lazy { getSharedPreferences("fold_taskbar_health", MODE_PRIVATE) }
    private val spiegato by lazy { Spiegato(foldNote.getLong(FOLDED_SINCE, 0L)) }
    private fun seeFold(shut: Boolean = false) {
        val main = when { shut -> false; displayIsMain() -> true; displayIsCover() -> false; else -> return }
        if (spiegato.seen(main, System.currentTimeMillis())) foldNote.edit().putLong(FOLDED_SINCE, spiegato.since).apply()
    }
    /** Open and unlocked: told once Fold Motion's opening has cleared, so the knot isn't lost beneath it. */
    private val unfolded = Runnable {
        if (!isMainScreen() || locked()) return@Runnable
        if (covered()) { unfoldedSoon(); return@Runnable }
        spiegato.arrived(System.currentTimeMillis())?.let { ms ->
            foldNote.edit().remove(FOLDED_SINCE).apply()
            nodoCues.unfolded(ms)
        }
    }
    private fun unfoldedSoon() { main.removeCallbacks(unfolded); main.postDelayed(unfolded, UNFOLDED_AFTER_MS) }

    override fun onServiceConnected() {
        nodoCues.start()
        seeFold()
        // If anything ever does take the service down, the reason is written to the event log
        // first, so it can be found and fixed rather than guessed at (29 Oct 2026)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val at = e.stackTrace.firstOrNull { it.className.startsWith("com.fergusonconsultancy") }
                EventLog.addNow(this, "Stopped by an error: ${e.javaClass.simpleName}: ${e.message?.take(120)} at ${at?.fileName}:${at?.lineNumber}")
                getSharedPreferences("fold_taskbar_health", MODE_PRIVATE).edit().putLong("crashed_at", System.currentTimeMillis()).commit()
            }
            previous?.uncaughtException(t, e)
        }
        wm = getSystemService(WindowManager::class.java)
        apps = Apps(this)
        Prefs.offerFanale(this)
        listenForScrolls()
        val filter = android.content.IntentFilter("com.fergusonconsultancy.foldmotion.REVEAL")
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(revealReceiver, filter, RECEIVER_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(revealReceiver, filter)
        val ask = android.content.IntentFilter("com.cerniera.ASK_FRONT_APP")
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(askReceiver, ask, RECEIVER_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(askReceiver, ask)
        // Tests, debug builds only (4 Dec 2026): open the all-apps grid for the studio site's pictures.
        // Held behind the DUMP permission, so only the shell can send it.
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            val f = android.content.IntentFilter("$packageName.SHOWCASE")
            if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(showcaseReceiver, f, android.Manifest.permission.DUMP, null, RECEIVER_EXPORTED)
            else @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(showcaseReceiver, f, android.Manifest.permission.DUMP, null)
        }
        // Locking and unlocking are system broadcasts: no flag needed, and nothing else sends them
        registerReceiver(lockReceiver, android.content.IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
        })
        preloadPictures()
        guide = DragGuide(this, wm)
        getSystemService(android.hardware.SensorManager::class.java)?.let { sm ->
            sm.getDefaultSensor(android.hardware.Sensor.TYPE_HINGE_ANGLE)?.let { sm.registerListener(this, it, android.hardware.SensorManager.SENSOR_DELAY_UI, main) }
        }
        pour = Pour(this, wm)
        nowPlaying = NowPlaying(this) {
            capsules.forEach { c -> c.setTrack(liveTrack()) }
            feedPlaying()
            main.removeCallbacks(applyNow); main.post(applyNow)
        }
        liveCheck()
        Spia.watch(spiaChanged)
        IsolaNews.watch(isolaChanged)
        meter = Meter(this, { Meter.using(onScreen, noRecents - Meter.SETTINGS + (if (HomeActivity.inFront) setOf(packageName) else emptySet()), locked()) }) { isMainScreen() }
        meter.start()
        drawer = AppDrawer(this, wm, apps, onOpenApp = { pkg, v -> fromGrid(pkg, v) }, onHoldApp = { pkg, v -> openMenu(pkg, v) }, drag = this, look = ::scheduleScan)
        // The bar now stays on the home screen too; only system surfaces such as the
        // notification shade push it aside.
        hidePackages = setOf("com.android.systemui")
        readHomes()
        fluidoCheck()
        Prefs.of(this).registerOnSharedPreferenceChangeListener(this)
        Stallo.offer = { pkg -> main.removeCallbacks(showOffer); offerPkg = pkg; main.postDelayed(showOffer, OFFER_AFTER_MS) }
        getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, main)
        running = true
        instance = this
        apps.onPackagesChanged { warmApps(rebuildList = true); if (::meter.isInitialized) meter.start() }
        warmApps(rebuildList = false)
        EventLog.add(this, "Taskbar started. Home app: ${apps.homePackage() ?: "unknown"}")
        useAccessibilityButton()
        runCatching { android.service.quicksettings.TileService.requestListeningState(this, android.content.ComponentName(this, TaskbarTile::class.java)) }
        scheduleScan()
    }

    // ---- Calling the bar back (29 Oct 2026) ------------------------------------------------
    // However the bar has gone from view (tucked into its tab, auto-hidden, receded), these
    // bring it back in one move: the Quick Settings tile, or Android's accessibility button or
    // gesture once it is assigned to Fold Taskbar. The tile also shows whether the bar is
    // actually running, so "has it stopped?" always has an answer.

    /** Brings the bar back into full view, from wherever it has gone, and says so in the log. */
    fun summon() {
        main.post {
            // From the lock screen's Quick Settings or the accessibility button: never while locked
            if (locked()) { EventLog.add(this, "Call ignored: the phone is locked"); return@post }
            val was = when {
                Prefs.collapsed(this) != null -> "its tab"
                Prefs.autoHide(this) && !revealed -> "auto-hide"
                receded -> "receding"
                !barOn -> "hidden (${hideReason()})"
                keyboardTop != null -> "beside the keyboard"
                else -> "already in view"
            }
            // Calling the bar back is not choosing a place, so it never offers Only in this app
            if (Prefs.collapsed(this) != null) Stallo.quietly { expand() }
            if (keyboardTop != null) keyboardOverride = true
            if (systemInFront) { ignoredSystemId = systemId; systemInFront = false }
            returnFromRecede(gentle = false)
            if (Prefs.autoHide(this)) { revealed = true; scheduleAutoHide() }
            layoutKey = ""
            scheduleScan()
            apply()
            capsules.forEach { it.setResting(false); it.setDark(false) }
            scheduleRest()
            EventLog.add(this, "Called back from $was")
        }
    }

    /** Why the bar is not showing, in plain words, for the log. */
    private fun hideReason(): String = when {
        folding && displayIsMain() -> "the hinge reads folded (${if (hingeAngle.isNaN()) "no reading" else "${hingeAngle.toInt()}°"})"
        !isMainScreen() -> "not on the main screen"
        locked() -> "phone locked"
        systemInFront -> "a system panel is in front (${systemTitle ?: "untitled"})"
        onScreen.isEmpty() -> "no app seen on screen yet"
        else -> "front app ${onScreen.first()} is excluded"
    }

    private fun useAccessibilityButton() {
        runCatching {
            val info = serviceInfo ?: return
            info.flags = info.flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_ACCESSIBILITY_BUTTON
            serviceInfo = info
            accessibilityButtonController.registerAccessibilityButtonCallback(object : android.accessibilityservice.AccessibilityButtonController.AccessibilityButtonCallback() {
                override fun onClicked(controller: android.accessibilityservice.AccessibilityButtonController) = summon()
            })
        }
    }

    override fun onDestroy() {
        nodoCues.stop()
        main.removeCallbacks(unfolded)
        if (::nowPlaying.isInitialized) nowPlaying.stop()
        senso?.let { it.unwatch(sensoChanged); it.stop() }
        senso = null
        Spia.unwatch(spiaChanged)
        if (::meter.isInitialized) meter.stop()
        running = false
        instance = null
        runCatching { getSystemService(android.hardware.SensorManager::class.java)?.unregisterListener(this) }
        runCatching { Prefs.of(this).unregisterOnSharedPreferenceChangeListener(this) }
        Stallo.offer = null; Stallo.front = null; Stallo.expire()
        main.removeCallbacks(showOffer); removeTicket(); endUndo()
        runCatching { getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener) }
        runCatching { unregisterReceiver(revealReceiver) }
        runCatching { unregisterReceiver(askReceiver) }
        runCatching { unregisterReceiver(showcaseReceiver) }
        runCatching { unregisterReceiver(lockReceiver) }
        runCatching { android.service.quicksettings.TileService.requestListeningState(this, android.content.ComponentName(this, TaskbarTile::class.java)) }
        cucitura?.drop(); testSession?.release()
        IsolaNews.unwatch(isolaChanged); isola?.drop()
        removeBar()
        removeTab()
        closePanels()
        worker.quitSafely()
        looker.quitSafely()
        super.onDestroy()
    }

    override fun onInterrupt() = Unit

    private var lastConfig: Configuration? = null

    /**
     * Opening an app often changes the configuration for a moment (One UI passes the new app's
     * window configuration around), and rebuilding the bar on every one of those made it flash
     * in the wrong place mid-switch (24 Oct 2026). Only changes that alter how the bar looks
     * (density, font scale, language, dark mode) rebuild it now; anything that
     * moves it waits until the screen has settled (see apply).
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val diff = lastConfig?.diff(newConfig) ?: -1
        lastConfig = Configuration(newConfig)
        // A change can land before the service has connected (12 Nov: the screen resized as it
        // was switched on); there is nothing built yet to change
        if (!::apps.isInitialized) return
        val looks = android.content.pm.ActivityInfo.CONFIG_DENSITY or android.content.pm.ActivityInfo.CONFIG_FONT_SCALE or
            android.content.pm.ActivityInfo.CONFIG_LOCALE or android.content.pm.ActivityInfo.CONFIG_UI_MODE
        if (diff and looks != 0) {
            apps.forget()
            layoutKey = ""
            removeTab()
            warmApps(rebuildList = false)
        }
        scheduleScan()
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            seeFold()
            if (::wm.isInitialized && !isMainScreen()) vanish()
            // Opening: the island is the cover's, and leaves with it
            if (displayIsMain()) leaveCover()
            settleScans()
        }
    }

    override fun onSharedPreferenceChanged(p: SharedPreferences?, key: String?) {
        if (key == Stallo.PRESENCE || (key != null && key.startsWith("stallo|") && key.endsWith("|" + Stallo.PRESENCE))) main.post { restIfTrim(); listenForScrolls() }
        if (key == "live_music") main.post { liveCheck(); fluidoCheck() }
        if (key == Prefs.BUIO) main.post { liveCheck(); if (!Prefs.buio(this)) buioSince = 0L }
        if (key == Prefs.CUCITURA) main.post { liveCheck() }
        if (key == Prefs.ISOLA) main.post { liveCheck(); Spia.listener?.relight() }
        if (key == Prefs.FLUIDO) main.post { fluidoCheck(); liveCheck() }
        if (key != null && key.startsWith("spia")) main.post { liveCheck(); Spia.listener?.relight() }
        if (key == "riserva_meter" && ::meter.isInitialized) main.post { meter.start() }
        if (key == Prefs.ICON_PACK) {
            // New icons everywhere: rebuild the bar and reload the grid
            layoutKey = ""
            warmApps(rebuildList = true)
        }
        main.removeCallbacks(applyNow)
        main.post(applyNow)
    }

    // ---- Watching the screen ------------------------------------------------------

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Scrolls are only listened for when the bar's presence is Recede, and never rescan the screen
        if (event?.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            if (event.packageName?.toString() == onScreen.firstOrNull()) main.post { recede(); lookSoon(LOOK_SCROLLED_MS) }
            return
        }
        // Cortesia: something in the app has moved, come or gone. Only that it did is used, never what.
        // A change of words alone (a clock, a timer) moves no button and is passed over
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            val what = event.contentChangeTypes
            val wordsOnly = what != 0 && what and (AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT or
                AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION or AccessibilityEvent.CONTENT_CHANGE_TYPE_STATE_DESCRIPTION).inv() == 0
            // A busy app says so many times a second: heard as one
            if (!wordsOnly && !stirred && event.packageName?.toString() in onScreen) { stirred = true; main.postDelayed(settled, 100) }
            return
        }
        // Home says so itself, sooner and surer than its window can be read: whatever step aside was being kept ends now
        // Only the home screen itself opening counts: a launcher also reports its own panes changing, out of sight
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && event.contentChangeTypes == 0 &&
            "${event.packageName}/${event.className}" in homeScreens && onScreen.firstOrNull() != criedHome) {
            homeSaidAt = SystemClock.uptimeMillis(); leftBehind = onScreen.firstOrNull()
            if (moves.any { !it.still }) step(hosts.map { CortesiaRules.Move() })
        } else if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && event.packageName?.toString() == leftBehind) {
            // The same app come back, by its own word too
            homeSaidAt = 0L; leftBehind = null
        }
        scheduleScan()
    }

    // ---- Recede (25 Oct 2026): Concentrato for the bar --------------------------------------
    // While the app beneath is scrolled, the bar steps back: it fades to a faint presence and
    // eases a little towards its edge, so what you are reading has the screen. When the scrolling
    // stops it returns, unhurried. A touch on it brings it back at once.
    private var receded = false
    private val comeBack = Runnable { returnFromRecede(gentle = true) }

    // 30 Oct 2026: the bar receded on the scrolls a new app makes as it opens, so having picked
    // one app, it had stepped back before you could pick the next. Now it stays in full for a
    // chosen time after you last used it or an app arrived, and only then will a scroll (or,
    // if chosen, a tap elsewhere) send it back. Receded by a tap, it stays back until touched.
    @Volatile private var usedAt = 0L
    private var recededByTap = false

    private fun markUsed() { usedAt = SystemClock.uptimeMillis() }

    /** Whether the bar is still within its time in full. A new app always gets a moment to settle. */
    private fun stillInFull(): Boolean {
        val hold = maxOf(RECEDE_SETTLE_MS, Prefs.RECEDE_AFTER_MS[Prefs.recedeAfter(this)])
        return SystemClock.uptimeMillis() - usedAt < hold
    }

    private fun recede(byTap: Boolean = false) {
        if (Prefs.presence(this) != Presence.RECEDE || !barOn || (::drawer.isInitialized && drawer.isOpen) || menuWindow != null) return
        // In the dark the bar is already trim: a video's own scrubbing never fades it further
        if (buio) return
        // Never on the home screen: turning its pages and its live widgets report as scrolling,
        // and that kept the bar faded on the one screen it exists for (30 Oct 2026)
        if (inFull()) return
        if (!receded && stillInFull()) return
        if (byTap) { recededByTap = true; main.removeCallbacks(comeBack) }
        else if (!recededByTap) { main.removeCallbacks(comeBack); main.postDelayed(comeBack, RECEDE_HOLD_MS) }
        if (receded) return
        receded = true
        hosts.forEachIndexed { i, h ->
            // As Cortesia's line it has already stepped back; fainter still, it couldn't be found
            if (h.visibility != View.VISIBLE || h.tag != null || moves.getOrNull(i)?.thin == true) return@forEachIndexed
            h.animate().cancel()
            h.animate().alpha(0.22f).scaleX(0.95f).scaleY(0.95f).setStartDelay(0).setDuration(240).setInterpolator(Curves.OPEN).start()
        }
    }

    private fun returnFromRecede(gentle: Boolean) {
        main.removeCallbacks(comeBack)
        if (!receded) return
        receded = false
        recededByTap = false
        hosts.forEach { h ->
            if (h.visibility != View.VISIBLE || h.tag != null) return@forEach
            h.animate().cancel()
            h.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(if (gentle) 460 else 160)
                .setInterpolator(android.view.animation.PathInterpolator(0.25f, 0.1f, 0.25f, 1f)).start()
        }
    }

    /**
     * Listens for scrolls only while the presence is Recede, and for scrolls and changes inside the app only
     * while Cortesia has a bar to seat there, so nothing else pays for them.
     */
    private fun listenForScrolls() {
        val recedes = Prefs.presence(this) == Presence.RECEDE
        // Asked for once and kept while the main screen is in use, not app by app: telling Android afresh each time
        // an app came or went is a change to the whole phone's accessibility, and costs far more than it saves
        val courteous = Prefs.cortesia(this) && !Prefs.autoHide(this) && isMainScreen() && !locked()
        val want = (if (recedes || courteous) AccessibilityEvent.TYPE_VIEW_SCROLLED else 0) or
            (if (courteous) AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED else 0)
        if (want != listening) {
            val info = serviceInfo ?: return
            info.eventTypes = (info.eventTypes and (AccessibilityEvent.TYPE_VIEW_SCROLLED or AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED).inv()) or want
            serviceInfo = info
            listening = want
        }
        if (!recedes) returnFromRecede(gentle = false)
    }
    private var listening = -1

    private val keyboardWatch = Runnable { scheduleScan() }
    private val scan = Runnable {
        runCatching { scanWindows() }.onFailure { EventLog.add(this, "Recovered from ${it.javaClass.simpleName} while reading the screen") }
        main.post(applyNow)
    }
    private val applyNow = Runnable {
        // One bad moment must never take the whole bar down: log it and carry on
        runCatching { apply() }.onFailure { EventLog.add(this, "Recovered from ${it.javaClass.simpleName} while laying out the bar: ${it.message?.take(100)}") }
    }

    /**
     * The bar must be there on the main screen. Unlocking, unfolding and the screen waking each
     * pass through moments when the screen cannot yet be read (the lock screen leaving, the
     * display still reporting the cover screen's size). The bar used to read the screen once at
     * that moment, find it unready and stay hidden until some later event. Now it reads again
     * as the moment settles, and keeps looking for as long as it is hidden on the unfolded,
     * unlocked main screen (30 Oct 2026).
     */
    private fun settleScans() {
        scheduleScan()
        for (d in longArrayOf(160, 420, 900, 1600, 2600)) bg.postDelayed({ main.post { scheduleScan() } }, d)
    }

    private val watch = Runnable { scheduleScan() }
    private fun watchSoon() { main.removeCallbacks(watch); main.postDelayed(watch, WATCH_MS) }

    private fun scheduleScan() {
        bg.removeCallbacks(scan)
        bg.postDelayed(scan, 40)
    }

    /**
     * Whether a keyboard is up, and where: settled, and acted on, before anything else is read (Job 30, 1 Jan 2027).
     * An app slow to answer can hold up the rest of a look for five seconds and more, and the news that the
     * keyboard had gone waited behind it, with the bar out of sight. Runs on the worker thread.
     */
    private fun lookForKeyboard(list: List<AccessibilityWindowInfo>) {
        var imeTop: Int? = null
        var imeAt: Int? = null
        val r = Rect()
        // 1 Nov 2026, the bar vanished in an app and did not come back, even from the
        // Quick Settings tile, after SwiftKey was closed. A keyboard can leave its window
        // listed when it is down (a toolbar strip, or nothing showing), and the bar went on
        // stepping aside for it. Now only a keyboard actually up counts: tall enough to be
        // keys, showing something, and not parked at the screen's foot
        for (w in list) if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
            w.getBoundsInScreen(r)
            val showing = sight.sees(w.id, runCatching { w.root?.isVisibleToUser }.getOrNull(), SystemClock.uptimeMillis())
            // 27 Dec 2026: only the part of it on the screen counts. Sliding away, its window is as tall
            // as ever and mostly below the glass; caught so, once, the bar went on believing in it
            val foot = liveBounds().bottom
            if (showing && minOf(r.bottom, foot) - r.top >= dp(120)) imeTop = r.top
            imeAt = r.top
        }
        val changed = imeTop != keyboardTop
        if (imeAt == null) sight.gone()
        if ((imeTop == null) != (keyboardTop == null)) {
            // A keyboard coming up afresh ends any call-back that overrode the last one
            if (imeTop != null) keyboardOverride = false
            val up = imeTop != null
            main.post {
                EventLog.add(this, if (up) "Keyboard up: the bar waits as a tab if it would cover it" else "Keyboard down")
                hosts.indices.forEach(::place)
            }
        }
        // Told at every look, not only at a change: the grid may have doubted the last word
        main.post { if (::drawer.isInitialized) drawer.keyboard(imeTop) }
        // Each time the keyboard's window has moved it is looked at again for about a second: Android may tell of it
        // only as it sets out, coming or going, and never of where it came to rest. At rest, nothing more is asked
        if (imeAt != keyboardAt) { keyboardLooks = KEYBOARD_LOOKS; keyboardDoubts = KEYBOARD_DOUBTS }
        keyboardAt = imeAt
        // And while the bar stands aside for one, it makes sure of it every second. Android's word that the keyboard
        // went can be lost, and with it the bar: hidden for minutes, on the home screen, for a keyboard long gone
        bg.removeCallbacks(keyboardWatch)
        if (keyboardLooks > 0) { keyboardLooks--; bg.postDelayed(keyboardWatch, KEYBOARD_LOOK_MS) }
        else if (imeTop != null) { keyboardDoubts = KEYBOARD_DOUBTS; bg.postDelayed(keyboardWatch, KEYBOARD_WATCH_MS) }
        // Listed but silent: looked at a little longer, in case it is only slow to wake, and then let be
        else if (sight.unsure && keyboardDoubts > 0) { keyboardDoubts--; bg.postDelayed(keyboardWatch, KEYBOARD_WATCH_MS) }
        keyboardTop = imeTop
        if (changed) main.post(applyNow)
    }

    /** Runs on the worker thread. */
    private fun scanWindows() {
        // Read afresh while a keyboard is thought to be up, never from what this service remembers of the screen
        if (keyboardAt != null && android.os.Build.VERSION.SDK_INT >= 33) runCatching { clearCache() }
        val list = runCatching { windows }.getOrDefault(emptyList())
        lookForKeyboard(list)
        val found = mutableListOf<String>()
        val lefts = HashMap<String, Int>()
        val boxes = HashMap<String, Rect>()
        var system = false
        var statusSeen = false
        var unreadableFront = false
        var seenIgnored = false
        val screenW = liveBounds().width()
        val r = Rect()
        for (w in list) {
            when (w.type) {
                // 30 Oct 2026, the log showed the bar hidden for "a system panel" on the home
                // screen and after unlocking or unfolding. Any focused system window counted,
                // including small ones One UI focuses in passing. Now only a panel that covers a
                // real part of the screen (the shade, Quick Settings, the power menu) puts the bar aside.
                AccessibilityWindowInfo.TYPE_SYSTEM -> if (!w.isFocused) {
                    // Live (3 Nov 2026): Android's status bar, a thin system window across the top.
                    // When an app hides it for full screen, it is no longer listed
                    w.getBoundsInScreen(r)
                    if (r.top <= 2 && r.height() in 1..(statusPx + dp(10)) && r.width() * 2 >= screenW) statusSeen = true
                } else if (w.id == ignoredSystemId) {
                    seenIgnored = true
                } else {
                    w.getBoundsInScreen(r)
                    val screenArea = (liveBounds().width().toLong() * liveBounds().height()).coerceAtLeast(1)
                    // ...and only one actually showing something. One UI can leave the lock
                    // screen's full-screen window focused but empty after unlocking
                    val showing = runCatching { w.root?.let { it.isVisibleToUser && it.childCount > 0 } }.getOrNull() ?: false
                    if (showing && r.width().toLong() * r.height() * 4 >= screenArea) {
                        system = true; systemId = w.id
                        systemTitle = "${w.title ?: "untitled"}, ${r.toShortString()}"
                    }
                }
                AccessibilityWindowInfo.TYPE_APPLICATION -> {
                    // Some windows, launchers among them, will not give up their contents. For the
                    // focused one, ask the active window instead; failing that, it is counted
                    // as unreadable rather than silently skipped (30 Oct 2026)
                    val pkg = runCatching { w.root?.packageName?.toString() }.getOrNull()
                        ?: (if (w.isFocused) runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull() else null)
                        ?: run { if (w.isFocused) unreadableFront = true; null }
                        ?: continue
                    if (w.isFocused) found.add(0, pkg) else found.add(pkg)
                    w.getBoundsInScreen(r); lefts[pkg] = r.left; boxes[pkg] = Rect(r)
                }
            }
        }
        systemInFront = system
        if (!seenIgnored) ignoredSystemId = -1
        if (statusSeen) statusReadable = true
        // Only an app in front can hide the status bar; a moment with no app read is a transition
        if (found.isNotEmpty()) statusVisible = statusSeen
        // An empty list is a transition in progress, not a real state. Keep the last one.
        // Nothing readable in front, and nothing seen yet: it is almost always the home screen,
        // which used to leave the bar hidden until the first app was opened
        if (found.isEmpty() && unreadableFront && onScreen.isEmpty()) homes.firstOrNull()?.let { found.add(it) }
        // Whether the app in front was read this time, or only remembered from before (Cortesia)
        unsure = if (unreadableFront || found.isEmpty()) unsure + 1 else 0
        if (found.isNotEmpty()) {
            val changed = found.first() != onScreen.firstOrNull()
            if (changed) markUsed()
            onScreen = found.distinct(); onScreenLeft = lefts; onScreenBounds = boxes
            if (changed) tellFoldMotion()
        }
    }

    /** The phone's home apps, read again when Atrio is first offered. This app's own name is never among them: see [atHome]. */
    private fun readHomes() {
        homes = linkedSetOf<String>().apply { apps.homePackage()?.let(::add); addAll(homePackages()); remove(packageName); remove("android") }
        noRecents = homes + hidePackages
    }

    // ---- Atrio, the home screen (Job 52) ------------------------------------------------------
    internal val homeApps get() = apps

    /** What of the screen the home may use: all that is clear of the bar. Null while the bar is away, when it may use all. */
    internal fun homeRoom(): Rect? = if (!::wm.isInitialized || !barOn || Prefs.collapsed(this) != null || !isMainScreen()) null else
        aboveSeat()?.box?.let { Rect(it.l, it.t, it.r, it.b) }
    /** Atrio has come forward, or wants the bar looked at again. */
    internal fun homeMoved() { main.post { readHomes(); scheduleScan() } }
    /** An app was hidden or shown again there: the grid and the recents follow. */
    internal fun homeHid() { main.post { drawer.refreshApps(); layoutKey = ""; apply() } }
    internal fun openFromHome(pkg: String, view: View?): Boolean { if (!barOn) return false; launch(pkg, view); return true }
    internal fun shade() { performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) }

    private fun homePackages(): Set<String> =
        packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_ALL
        ).also { all -> homeScreens = all.flatMap { r -> listOfNotNull(r.activityInfo.name, r.activityInfo.targetActivity).map { "${r.activityInfo.packageName}/$it" } }.toSet() }
            .map { it.activityInfo.packageName }.toSet()
    /** The home screens themselves, package and activity. */
    @Volatile private var homeScreens: Set<String> = emptySet()

    /**
     * Asks the display itself, not this service's copy of its size, which can lag the
     * switch to the cover screen by seconds.
     */
    private fun isMainScreen(): Boolean {
        if (folding) return false
        val d = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val m = android.util.DisplayMetrics()
        @Suppress("DEPRECATION") d?.getRealMetrics(m)
        if (m.widthPixels == 0) {
            val b = wm.currentWindowMetrics.bounds
            return minOf(b.width(), b.height()) / resources.displayMetrics.density >= 600
        }
        return minOf(m.widthPixels, m.heightPixels) / m.density >= 600
    }

    /**
     * The hinge. The bar leaves the instant the phone starts to close, before the cover
     * screen even wakes, and comes back once it is open and the main screen is on.
     */
    /**
     * 30 Oct 2026: the bar treated any angle under 150° as closing, so it left the main screen
     * whenever the phone was held a little short of flat, or stood half open in Flex mode (the
     * log read 90°). The main screen is in use at any angle. Now the bar leaves early only when
     * the hinge is actually closing (falling fast) or nearly shut; held still at any angle above
     * that, it stays. When a fast fall stops short of shut, it comes back.
     */
    private var hingeAt = 0L
    private val hingeStill = Runnable {
        // No reading since a fast fall: the hinge has stopped moving
        if (folding && hingeAngle >= SHUT_DEG) { folding = false; settleScans() }
    }

    override fun onSensorChanged(event: android.hardware.SensorEvent) {
        val angle = event.values.firstOrNull() ?: return
        val now = SystemClock.uptimeMillis()
        val rate = if (!hingeAngle.isNaN() && now > hingeAt) (angle - hingeAngle) * 1000f / (now - hingeAt) else 0f
        hingeAngle = angle; hingeAt = now
        // Dittico: how fast the phone was last opened (the sensor is coarse, so this comes in steps)
        if (rate > 0f) { openRate = if (now - openAt < 1500) maxOf(openRate, rate) else rate; openAt = now }
        if (angle < SHUT_DEG) seeFold(shut = true)
        val shutting = angle < SHUT_DEG || (angle < CLOSING_BELOW_DEG && rate < -CLOSING_RATE_DEG_S)
        main.removeCallbacks(hingeStill)
        if (shutting && !folding) {
            folding = true
            vanish()
        } else if (!shutting && folding && rate >= -CLOSING_RATE_DEG_S / 3f) {
            folding = false
            settleScans()
        }
        if (folding && angle >= SHUT_DEG) main.postDelayed(hingeStill, 260)
    }

    override fun onAccuracyChanged(sensor: android.hardware.Sensor?, accuracy: Int) = Unit

    /**
     * 30 Oct 2026: the bar could stay away on the open main screen until the phone was folded
     * and opened again. The hinge sensor only reports changes, and an opening made while the
     * phone was asleep could go unreported, leaving the bar believing the phone still folded.
     * Listening afresh makes the sensor report where the hinge is now. Done on every wake and
     * unlock, and whenever the bar thinks it is folded while the display says the main screen is on.
     */
    private var hingeAngle = Float.NaN
    private var hingeAskedAt = 0L
    private fun refreshHinge() {
        val now = SystemClock.uptimeMillis()
        if (now - hingeAskedAt < 800) return
        hingeAskedAt = now
        runCatching {
            val sm = getSystemService(android.hardware.SensorManager::class.java) ?: return
            val hinge = sm.getDefaultSensor(android.hardware.Sensor.TYPE_HINGE_ANGLE) ?: return
            sm.unregisterListener(this, hinge)
            sm.registerListener(this, hinge, android.hardware.SensorManager.SENSOR_DELAY_UI, main)
        }
    }

    /** The display itself is the main screen, whatever the hinge flag says. */
    private fun displayIsMain() = displaySide() >= 600

    /** The display itself is the cover. A display that gives no size is neither. */
    private fun displayIsCover() = displaySide().let { it > 0 && it < 600 }

    /** The display's shorter side in dp, or 0 when it can't say. */
    private fun displaySide(): Float {
        val d = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val m = android.util.DisplayMetrics()
        @Suppress("DEPRECATION") d?.getRealMetrics(m)
        return if (m.widthPixels > 0) minOf(m.widthPixels, m.heightPixels) / m.density else 0f
    }

    /** Gone this frame: no fade, no panels, no tab left behind on either screen. */
    private fun vanish() {
        main.removeCallbacks(hideNow)
        barOn = false
        arriving = true
        dismissGhost(quick = true)
        hosts.forEach { Tuning.cancel(it); it.animate().cancel(); it.tag = null; it.visibility = View.GONE; it.alpha = 1f; it.scaleX = 1f; it.scaleY = 1f }
        closeMenu()
        if (::drawer.isInitialized) drawer.close(animated = false)
        heldSearch = null
        if (::pour.isInitialized) pour.cancel()
        guide.end()
        removeStrips()
        removeTab()
        removePeeks()
        revealed = false
        // Gone for a fold or a lock: the lights come up, and the next video starts the wait afresh
        if (buio) { buio = false; capsules.forEach { it.setDark(false) } }
        buioSince = 0L
        main.removeCallbacks(buioRecheck)
        cucitura?.drop()
        forgetCourtesy()
        listenForScrolls()
    }

    private fun shouldShow(): Boolean {
        val front = onScreen.firstOrNull()
        return isMainScreen() && !locked() && !systemInFront && front != null && front !in hidePackages
    }

    /**
     * Locked, in every form (30 Oct 2026): the screen off, the lock screen showing, or the
     * phone still locked beneath something shown over the lock screen (the camera from the
     * lock screen, a call). Whatever its presence, the bar is never there while any holds.
     */
    private fun locked(): Boolean {
        val power = getSystemService(android.os.PowerManager::class.java)
        val keyguard = getSystemService(KeyguardManager::class.java)
        return !power.isInteractive || keyguard.isKeyguardLocked || keyguard.isDeviceLocked
    }

    /**
     * The bar used to learn of a lock only when the screen next changed, and then waited a
     * moment to be sure, so it could linger on the lock screen. Now locking takes it away in
     * the same frame, like folding, and unlocking brings it back with its soft entrance.
     */
    private val lockReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context?, i: Intent?) {
            when (i?.action) {
                Intent.ACTION_SCREEN_OFF -> { if (::wm.isInitialized) vanish(); isola?.drop() }
                Intent.ACTION_SCREEN_ON -> { if (::wm.isInitialized && locked()) vanish(); refreshHinge(); settleScans() }
                Intent.ACTION_USER_PRESENT -> { refreshHinge(); settleScans(); liveCheck() }
            }
        }
    }

    // ---- Drawing the bar ----------------------------------------------------------

    private val hideNow = Runnable {
        // The log says why, once each time the reason changes, so a missing bar can be traced
        val why = hideReason()
        if (why != lastHideWhy) { lastHideWhy = why; EventLog.add(this, "Bar hidden: $why") }
        setBarOn(false)
    }

    /** Main thread. Cheap when nothing has changed. */
    private fun apply() {
        if (!::wm.isInitialized) return
        followFront()
        onScreen.firstOrNull()?.let { senso?.front(it); nodoCues.front(it) }
        HomeActivity.up?.takeIf { it.front }?.arrange()
        if (::meter.isInitialized) meter.follow()
        statusPx = statusInset()
        recordRecents()
        reportOpenTime()
        sampleSoon()
        checkIsola()

        if (!isMainScreen() || locked()) {
            vanish()
            // Still on and unfolded: the lock screen or the unfold is on its way out. Look again
            // shortly rather than wait for an event that may never come
            val awake = getSystemService(android.os.PowerManager::class.java).isInteractive
            if (awake && folding && displayIsMain()) {
                // Folded by the hinge's last word, open by the display's: ask the hinge again
                val why = hideReason()
                if (why != lastHideWhy) { lastHideWhy = why; EventLog.add(this, "Bar hidden: $why") }
                refreshHinge()
            }
            if (awake) watchSoon()
            return
        }
        seeFold()
        if (spiegato.waiting && !main.hasCallbacks(unfolded)) unfoldedSoon()
        if (!shouldShow()) {
            watchSoon()
            // Anything other than folding waits a moment to be sure.
            val delay = 220L
            main.removeCallbacks(hideNow); main.postDelayed(hideNow, delay)
            if (!isMainScreen()) closePanels()
            cucitura?.lay(null)
            removeStrips()
            removeTab()
            revealed = false
            return
        }
        main.removeCallbacks(hideNow)
        main.removeCallbacks(watch)
        if (lastHideWhy != null) { EventLog.add(this, "Bar shown over ${onScreen.firstOrNull()}"); lastHideWhy = null }
        // Home has come forward: a receded bar comes back in full
        // The hub: arriving home, the bar is there in full, whatever it was doing in the app
        val front = onScreen.firstOrNull()
        if (front != hubFront) {
            val wasHub = hubWas
            hubFront = front; hubWas = atHome(front)
            if (hubInFull()) {
                if (receded) returnFromRecede(gentle = true)
                capsules.forEach { if (it.resting) it.setResting(false) }
                main.removeCallbacks(autoHideNow)
            } else if (wasHub) {
                // Leaving the hub for an app: the presence chosen for apps takes over again
                scheduleRest()
                if (Prefs.autoHide(this)) { revealed = false }
            }
        }
        // An app opened clear of the bar (Job 29): its window can land a moment after its name is known
        val beside = besideApp()
        if (beside != wasBeside) {
            wasBeside = beside
            if (beside) {
                if (receded) returnFromRecede(gentle = true)
                capsules.forEach { if (it.resting) it.setResting(false) }
                main.removeCallbacks(autoHideNow)
            } else if (!hubInFull()) scheduleRest()
        }

        val shape = Prefs.shape(this)
        val finish = Prefs.finish(this)
        val iconDp = Prefs.iconDp(this)
        val bounds = liveBounds()
        val geometry = "${bounds.width()}x${bounds.height()}|${resources.configuration.densityDpi}"
        val profile = Prefs.profile(this)
        val key = "$shape|$finish|$iconDp|$profile|$geometry"
        if (key != layoutKey || hosts.isEmpty()) {
            val onlyGeometry = hosts.isNotEmpty() && layoutLook == "$shape|$finish|$iconDp|$profile"
            val now = SystemClock.uptimeMillis()
            // Waiting only protects a bar that is on screen; one arriving after an unfold has
            // nothing to protect, so it is laid out at once
            if (onlyGeometry && barOn && (pendingKey != key || now - pendingKeyAt < SETTLE_MS)) {
                // The screen changed shape or insets: wait until it holds still before moving the
                // bar, so a passing change during an app switch never shows (24 Oct 2026)
                if (pendingKey != key) { pendingKey = key; pendingKeyAt = now }
                main.removeCallbacks(applyNow); main.postDelayed(applyNow, SETTLE_MS)
            } else {
                pendingKey = null
                // A search under way when the screen turns is taken up again on the new one (Job 9)
                heldSearch = drawer.held() ?: heldSearch
                removeBar()
                layoutBounds = Rect(bounds)
                buildBar(shape, finish, iconDp)
                // Once the bar has its icons and its place, so the grid lines up with it as ever
                main.removeCallbacks(resumeSearch)
                if (heldSearch != null) main.postDelayed(resumeSearch, 260)
                // Laid out afresh in the dark: the new capsules sink straight into the trim
                if (buio) main.post(restNow)
                layoutKey = key
                layoutLook = "$shape|$finish|$iconDp|$profile"
                if (onlyGeometry) EventLog.add(this, "Screen settled at $geometry: bar laid out again")
            }
        } else pendingKey = null

        val groups = slotGroups(shape, iconDp, bounds.width())
        val active = onScreen.toSet() + Prefs.pairs(this)
            .filter { (l, r) -> l in onScreen && r in onScreen }
            .map { (l, r) -> Slot.AppPair(l, r).key }
        checkBuio()
        val track = liveTrack()
        val lamps = spiaLamps()
        capsules.forEachIndexed { i, c -> c.setTrack(track); c.setLamps(lamps, statusShowing); c.show(groups.getOrElse(i) { emptyList() }, active) }

        val collapsed = Prefs.collapsed(this)
        val panelsOpen = drawer.isOpen || menuWindow != null
        val autoHidden = collapsed == null && Prefs.autoHide(this) && !revealed && !panelsOpen && !inFull()
        // While a keyboard is up and would cover the bar, the bar steps aside but never vanishes:
        // it waits as a tab on the right edge, clear of the text field above the keyboard, and a
        // tap brings it back above the keys (2 Nov 2026)
        if (collapsed != null) showTab(collapsed) else if (keyboardHidesBar() && !drawer.searching) showTab(KEYBOARD_TAB) else removeTab()
        if (autoHidden) showStrips() else removeStrips()
        setBarOn(true)
        checkCucitura()
        beCourteous()
    }

    private fun keyboardHidesBar(): Boolean {
        val top = keyboardTop ?: drawer.keysTop ?: return false
        if (keyboardOverride || !barOn) return false
        return hosts.any { h -> (h.layoutParams as? WindowManager.LayoutParams)?.let { it.y + h.height - dp(10) > top } ?: false }
    }

    /** Whether one capsule should be on screen right now. */
    private fun hostWanted(i: Int): Boolean {
        if (!barOn || Prefs.collapsed(this) != null) return false
        if (Prefs.autoHide(this) && !revealed && !drawer.isOpen && menuWindow == null && !inFull()) return false
        // The keyboard only pushes aside a capsule it would actually cover, and never one just called back
        if (keyboardOverride) return true
        val top = keyboardTop ?: drawer.keysTop ?: return true
        val lp = hosts[i].layoutParams as? WindowManager.LayoutParams ?: return true
        return lp.y + hosts[i].height - dp(10) <= top
    }

    // ---- The entrance (25 Oct 2026) -----------------------------------------------------
    // After an unfold the bar does not simply appear: once the screen is whole (Fold Motion
    // tells us when its reveal ends; without it, at once) the bar rises a little way from the
    // edge it rests against, its glass coming into view on a long, soft ease, and its icons
    // settle in from the middle outwards. Unhurried, never bouncing: an invitation.

    /** Set when the bar vanished for a fold; the next arrival is an entrance. */
    private var arriving = false
    /** True while an entrance is being played by showHost. */
    private var entering = false
    /** Until when Fold Motion is covering the screen with its opening (0 when it is not). */
    private var coveredUntil = 0L

    private val revealReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context?, i: Intent?) {
            when (i?.getStringExtra("phase")) {
                "covering" -> {
                    coveredUntil = SystemClock.uptimeMillis() + COVER_FAILSAFE_MS
                    main.removeCallbacks(coverEnded); main.postDelayed(coverEnded, COVER_FAILSAFE_MS)
                }
                "revealed" -> { main.removeCallbacks(coverEnded); coverEnded.run() }
            }
        }
    }
    private val showcaseReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context?, i: Intent?) {
            when (i?.getStringExtra("atrio")) { "tell" -> { HomeActivity.up?.tellForTest() ?: android.util.Log.i("Atrio", "none"); return }; "bring" -> { HomeActivity.up?.bringForTest(); return } }
            main.post {
                when (i?.getStringExtra("drawer")) {
                    "open" -> if (!drawer.isOpen) { closeMenu(); attachDrawer(); readDrawerBackdrop(); drawer.open(null) }
                    "close" -> if (drawer.isOpen) drawer.close()
                    "stand" -> android.util.Log.i("FoldTaskbar", "grid ${drawer.stand()}")
                }
                // Tests: the open menu's lines and the Undo plaque, where they stand
                if (i?.getStringExtra("menu") == "stand") android.util.Log.i("FoldTaskbar", "menu ${menuStand()}")
                i?.getStringExtra("cucitura")?.let(::testCucitura)
                if (i?.getStringExtra("isola") == "stand") android.util.Log.i("Isola", "stand ${isola?.stand() ?: "{}"}")
                if (i?.getStringExtra("isola") == "stand") android.util.Log.i("Isola", "sees locked=${locked()} system=$systemInFront ($systemTitle) screen=$onScreen status=$statusVisible")
                // Emulator showcase only: a still of a Solco style as the home wallpaper. The permission is
                // added to the emulator's build alone (launch.yml), so on the phone this does nothing.
                if (i?.getStringExtra("wallpaper") == "set") bg.post {
                    runCatching {
                        val bmp = android.graphics.BitmapFactory.decodeFile(java.io.File(filesDir, "wall.png").path) ?: return@runCatching
                        android.app.WallpaperManager.getInstance(this@TaskbarService).setBitmap(bmp, null, true, android.app.WallpaperManager.FLAG_SYSTEM)
                        android.util.Log.i("FoldTaskbar", "showcase wallpaper set")
                    }.onFailure { android.util.Log.w("FoldTaskbar", "showcase wallpaper: $it") }
                }
            }
        }
    }
    // ---- Soglia (13 Dec 2026): Fold Motion's liquid takes the colour of the app it opens onto ----
    // The bar already follows the app in front, so it tells Fold Motion each time that changes, and
    // answers when Fold Motion starts and asks. Only the package name goes, and only to Fold Motion.

    private fun tellFoldMotion() {
        val pkg = onScreen.firstOrNull() ?: return
        runCatching {
            sendBroadcast(Intent("com.cerniera.FRONT_APP").setPackage("com.fergusonconsultancy.foldmotion")
                .putExtra("package", pkg).putExtra("home", atHome(pkg)))
        }
    }

    private val askReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context?, i: Intent?) { tellFoldMotion() }
    }

    private val coverEnded = Runnable { coveredUntil = 0L; main.removeCallbacks(applyNow); main.post(applyNow) }

    private fun covered() = SystemClock.uptimeMillis() < coveredUntil

    private fun entrance(host: BarHost) {
        val i = hosts.indexOf(host)
        val spot = spotFor(Prefs.shape(this), i.coerceAtLeast(0))
        val rise = dp(16).toFloat()
        // From the edge it rests against: up from the bottom, down from the top, in from a side
        val (dx, dy) = if (spot.vertical) (if (spot.fx < 0.5f) -rise else rise) to 0f
            else 0f to (if (spot.fy < 0.4f) -rise else rise)
        Tuning.cancel(host)
        host.alpha = 0f
        host.translationX = dx; host.translationY = dy
        host.scaleX = 0.97f; host.scaleY = 0.97f
        host.animate().alpha(1f).translationX(0f).translationY(0f).scaleX(1f).scaleY(1f)
            .setStartDelay(0).setDuration(ENTRANCE_MS)
            .setInterpolator(android.view.animation.PathInterpolator(0.25f, 0.1f, 0.25f, 1f)).start()
        capsules.getOrNull(i)?.enter(120, dx, dy)
    }

    private fun setBarOn(on: Boolean) {
        // Arriving after a fold: hold the bar back while Fold Motion's reveal covers the screen,
        // then make the entrance
        if (on && arriving && covered()) {
            barOn = true
            hosts.forEach { Tuning.cancel(it); it.animate().cancel(); it.visibility = View.GONE }
            return
        }
        // 2 Nov 2026: this line went missing on 25 Oct with the entrance above, so the bar only
        // ever switched itself back on when Fold Motion covered an unfold. Unlocking with the
        // phone open, or unfolding onto the lock screen, left it off, calls included, until
        // the next fold and unfold
        barOn = on
        entering = on && arriving
        if (entering) { arriving = false; showOnUnfold(); ditticoOnUnfold() }
        hosts.forEachIndexed { i, host ->
            val want = hostWanted(i)
            if (want && host.visibility != View.VISIBLE) place(i)
            showHost(host, want)
        }
        entering = false
        if (!on) { closePanels(); removeTicket(); liftUndo() } else if (undo != null && undoPlaque == null && !main.hasCallbacks(showUndo)) offerUndoSoon()
    }

    // ---- Live (3 Nov 2026): now playing, and status in full screen ---------------------------

    private lateinit var nowPlaying: NowPlaying
    /** Whether Android's status bar was listed in the last scan, and whether it ever has been. */
    @Volatile private var statusVisible = true
    @Volatile private var statusReadable = false
    @Volatile private var statusPx = 0
    /** Status shows only once the status bar has stayed hidden this long, so a passing gap never flashes it. */
    private var statusHiddenSince = 0L
    private var statusShowing = false
    private val statusRecheck = Runnable { main.removeCallbacks(applyNow); main.post(applyNow) }

    /** Starts following the music once Android allows it; called whenever that may have changed. */
    fun liveCheck() {
        if (!::nowPlaying.isInitialized) return
        // Lume's listening reads the music too, even with now playing off the bar
        // Buio in sala reads the playing state too, to know when a video is playing (5 Dec 2026)
        if ((Prefs.liveMusic(this) || Prefs.fluido(this) || Prefs.buio(this) || Prefs.cucitura(this) || Prefs.isola(this)) && MediaListener.granted(this)) nowPlaying.start() else nowPlaying.stop()
        // One UI can let the listener go to save battery; the bar is always running, so it asks back
        if (Prefs.spia(this) || Prefs.isola(this)) MediaListener.rebind(this)
    }

    // ---- Spia (16 Nov 2026): tell-tale lamps in the trim --------------------------------------

    private lateinit var meter: Meter
    private var hadLamps = false
    private var litCount = 0

    private fun spiaLamps(): List<Lit> = if (Prefs.spia(this)) Spia.lamps else emptyList()

    private val spiaChanged: () -> Unit = {
        val now = spiaLamps()
        if (now.isEmpty() && hadLamps) {
            // The last lamp went out: the cluster shrinks into the trim, then the bar closes up
            var left = capsules.size
            if (left == 0) { main.removeCallbacks(applyNow); main.post(applyNow) }
            capsules.forEach { c -> c.recedeLamps { if (--left == 0) { main.removeCallbacks(applyNow); main.post(applyNow) } } }
        } else {
            capsules.forEach { it.setLamps(now, statusShowing) }
            main.removeCallbacks(applyNow); main.post(applyNow)
        }
        if (now.size != litCount)
            EventLog.add(this, if (now.isEmpty()) "Spia: all lamps out" else "Spia: ${now.size} lit (${now.joinToString { it.kind.label.lowercase() }})")
        litCount = now.size
        hadLamps = now.isNotEmpty()
    }

    override fun onSpia(view: View) {
        closePanels()
        onBarTouched()
        val lamps = spiaLamps()
        if (lamps.isEmpty()) return
        val rows: List<Pair<CharSequence, () -> Unit>> = lamps.map { lit ->
            val s = android.text.SpannableStringBuilder()
            s.append("●  ")
            s.setSpan(android.text.style.ForegroundColorSpan(lit.kind.colour), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val whoStart = s.length
            s.append(lit.who)
            s.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), whoStart, s.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (lit.line.isNotBlank()) s.append("  ").append(lit.line)
            (s as CharSequence) to { closeMenu(); Spia.open(this, lit) }
        }
        val after = buildList<Pair<CharSequence, () -> Unit>> {
            if (Spia.listener != null) {
                lamps.forEach { lit -> add("Clear ${lit.who}" to { closeMenu(); Spia.clear(lit) }) }
                if (lamps.size > 1) add("Clear all" to { closeMenu(); Spia.clearAll(); EventLog.add(this@TaskbarService, "Spia: cleared all lamps") })
            }
            add("Spia settings" to {
                closeMenu()
                startActivity(Intent(this@TaskbarService, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            })
        }
        showMenu("Spia", rows, view, null, after)
    }

    private fun liveTrack(): Track? = if (::nowPlaying.isInitialized && Prefs.liveMusic(this)) nowPlaying.track else null

    /** Whether the bar should carry the time and battery now, with the status bar's absence held to [STATUS_HOLD_MS]. */
    private fun wantStatus(): Boolean {
        val hidden = Prefs.fullScreenStatus(this) && statusReadable && !statusVisible && !hubInFull() &&
            !atHome(onScreen.firstOrNull())
        val now = SystemClock.uptimeMillis()
        main.removeCallbacks(statusRecheck)
        val want = when {
            !hidden -> { statusHiddenSince = 0L; false }
            statusShowing -> true
            statusHiddenSince == 0L -> { statusHiddenSince = now; main.postDelayed(statusRecheck, STATUS_HOLD_MS); false }
            now - statusHiddenSince >= STATUS_HOLD_MS -> true
            else -> { main.postDelayed(statusRecheck, STATUS_HOLD_MS - (now - statusHiddenSince)); false }
        }
        if (want != statusShowing) {
            statusShowing = want
            EventLog.add(this, if (want) "Status bar hidden by ${onScreen.firstOrNull()}: time and battery on the bar" else "Status bar back: time and battery leave the bar")
        }
        return want
    }

    // ---- Buio in sala (5 Dec 2026): the house lights go down ----------------------------------
    // A video playing full screen had the bar sitting over the picture. Now, once the app in front
    // has hidden the status bar, fills the screen and has a media session playing, the bar sinks
    // into its line of trim and the trim dims, as a cinema's lights fade for the film. Pausing
    // brings it back at once. A swipe up where it sits (or any touch on the trim) wakes it, and it
    // sinks again after a few untouched seconds while the film plays on. A swipe that brings back
    // Android's own bars ends the dark too, until they hide again. Hide already keeps the bar out of
    // the picture, so the dark applies to Always, Recede and Trim.

    /** True while the lights are down. */
    private var buio = false
    /** When the conditions were first seen together, so a passing moment never dims the bar. */
    private var buioSince = 0L
    private val buioRecheck = Runnable { main.removeCallbacks(applyNow); main.post(applyNow) }

    private fun buioConditions(): Boolean = Prefs.buio(this) && !Prefs.autoHide(this) && filmPlaying()

    /** A video playing full screen in the app in front, right now. Read by Buio in sala and Cucitura. */
    private fun filmPlaying(): Boolean {
        if (!::nowPlaying.isInitialized) return false
        val front = onScreen.firstOrNull() ?: return false
        if (atHome(front) || hubInFull()) return false
        // The status bar is what says full screen; a split or a pop-up never hides it
        if (!statusReadable || statusVisible) return false
        val b = onScreenBounds[front] ?: return false
        val s = liveBounds()
        if (b.width() * 10 < s.width() * 9 || b.height() * 10 < s.height() * 9) return false
        return front in nowPlaying.playingPackages
    }

    // ---- Cucitura (18 Dec 2026): the crease turns the volume and scrubs ------------------------
    // Asked for on the main screen only, whenever media is playing (Cucitura.kt). Its strips exist
    // only while they can be used: not under a keyboard, a menu, the grid, Dittico's leaf or a drag.

    private var cucitura: Cucitura? = null
    /** Tests, debug builds only: a session of our own standing in for a player. */
    private var testSession: android.media.session.MediaSession? = null
    private var testFilm = false

    /** Main thread, from apply(), once the bar has been placed. */
    private fun checkCucitura() {
        val seam = cucitura ?: Cucitura(this, wm).also { c ->
            c.playing = { if (::nowPlaying.isInitialized) nowPlaying.playingController(onScreen.firstOrNull()) else null }
            c.recheck = { main.removeCallbacks(applyNow); main.post(applyNow) }
            cucitura = c
        }
        val free = Prefs.cucitura(this) && ::nowPlaying.isInitialized && isMainScreen() && !locked() && !systemInFront &&
            keyboardTop == null && !drawer.isOpen && menuWindow == null && ghost == null && !systemDragging
        val m = if (free) nowPlaying.playingController(onScreen.firstOrNull()) else null
        if (m == null) { seam.lay(null); return }
        val s = liveBounds()
        val upright = !creaseAcross()
        // Short of the shade's and the home gesture's edges upright, and of the back gesture's turned
        val side = dp(32)
        val from = if (upright) statusInset() + dp(12) else side
        val to = if (upright) s.height() - navInset() - dp(12) else s.width() - side
        val crease = if (upright) s.width() / 2 else s.height() / 2
        val reach = dp(18)
        // The bar, wherever it sits and whether or not it is in view, and its tab
        val mine = hosts.toList() + listOfNotNull(tab)
        val across = mine.mapNotNull { v ->
            val lp = v.layoutParams as? WindowManager.LayoutParams ?: return@mapNotNull null
            val (w, h) = if (v.width > 0) v.width to v.height else hostSize(v)
            val (a, b) = if (upright) lp.x to lp.x + w else lp.y to lp.y + h
            if (b < crease - reach || a > crease + reach) null
            else if (upright) (lp.y - dp(2))..(lp.y + h) else (lp.x - dp(2))..(lp.x + w)
        }
        val z = CucituraRules.zones(from, to, across, dp(96))
        // Up is more, so upright the volume is the lower third, where the thumb is; turned, the left
        val volume = if (upright) z.last else z.first
        val scrub = (if (upright) z.first else z.last).takeIf { m.packageName in nowPlaying.seekablePackages }
        if (volume == null && scrub == null) { seam.lay(null); return }
        seam.lay(Cucitura.Place(upright, crease, volume, scrub, filmPlaying() || testFilm, Rect(s)))
    }

    // ---- Isola (1 Jan 2027, a trial): the cover screen's island ---------------------------------
    // The bar never goes to the cover. What is under way there (a call, directions, music) is shown
    // round its camera instead (Isola.kt), from the two accesses this app already has.

    private var isola: Isola? = null
    private val isolaChanged: () -> Unit = { main.removeCallbacks(applyNow); main.post(applyNow) }
    /** Since when the cover has been the screen in use, so Fold Motion's close has it to itself first. */
    private var coverSince = 0L
    private fun leaveCover() { coverSince = 0L; isola?.drop() }

    private fun checkIsola() {
        if (!Prefs.isola(this) || displayIsMain()) { leaveCover(); return }
        // Mid-change a display can say nothing of its size: no reason to leave, and none to come
        if (!displayIsCover()) return
        val now = SystemClock.uptimeMillis()
        if (coverSince == 0L) coverSince = now
        if (now - coverSince < COVER_SETTLE_MS) { main.postDelayed(isolaSoon, COVER_SETTLE_MS - (now - coverSince) + 10); return }
        if (locked()) { if (isola?.here == true) android.util.Log.i("Isola", "pull back: locked"); isola?.drop(); return }
        val isle = isola ?: Isola(this, wm).also { s ->
            s.track = { if (::nowPlaying.isInitialized) nowPlaying.track else null }
            s.player = { if (::nowPlaying.isInitialized) nowPlaying.controller else null }
            s.openPlayer = { if (::nowPlaying.isInitialized) nowPlaying.open() }
            isola = s
        }
        val front = onScreen.firstOrNull()
        isle.look(ok = !systemInFront && front != null, front = front, fullScreen = statusReadable && !statusVisible && !atHome(front))
    }
    private val isolaSoon = Runnable { main.removeCallbacks(applyNow); main.post(applyNow) }

    /** Tests: "music" or "film" plays a silent session of our own, "stop" ends it. */
    private fun testCucitura(what: String) {
        testSession?.release(); testSession = null; testFilm = what == "film"
        if (what == "stop") return
        liveCheck()
        val state = { at: Long ->
            android.media.session.PlaybackState.Builder()
                .setActions(android.media.session.PlaybackState.ACTION_SEEK_TO or android.media.session.PlaybackState.ACTION_PAUSE)
                .setState(android.media.session.PlaybackState.STATE_PLAYING, at, 1f).build()
        }
        testSession = android.media.session.MediaSession(this, "cucitura-test").apply {
            setMetadata(android.media.MediaMetadata.Builder().putString(android.media.MediaMetadata.METADATA_KEY_TITLE, "Seam test")
                .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION, 3_120_000L).build())
            setCallback(object : android.media.session.MediaSession.Callback() {
                override fun onSeekTo(pos: Long) { android.util.Log.i("Cucitura", "player told to seek to $pos"); setPlaybackState(state(pos)) }
            }, main)
            setPlaybackState(state(754_000L)); isActive = true
        }
    }

    /** Main thread, from apply(). Dims after [BUIO_HOLD_MS]; lifts at once. */
    private fun checkBuio() {
        main.removeCallbacks(buioRecheck)
        val now = SystemClock.uptimeMillis()
        val want = when {
            !buioConditions() -> { buioSince = 0L; false }
            buio -> true
            buioSince == 0L -> { buioSince = now; main.postDelayed(buioRecheck, BUIO_HOLD_MS); false }
            now - buioSince >= BUIO_HOLD_MS -> true
            else -> { main.postDelayed(buioRecheck, BUIO_HOLD_MS - (now - buioSince)); false }
        }
        if (want == buio) return
        buio = want
        if (want) {
            EventLog.add(this, "Buio in sala: ${apps.entry(onScreen.first())?.label ?: onScreen.first()} is playing full screen, the bar sinks into its trim")
            returnFromRecede(gentle = false)
            // Sinks now, or once the grid, a menu or a drag has finished
            restIfTrim()
            tab?.animate()?.alpha(TAB_DARK)?.setStartDelay(0)?.setDuration(900)?.setInterpolator(Curves.CLOSE)?.start()
        } else {
            val why = when {
                !Prefs.buio(this) -> "switched off"
                onScreen.firstOrNull() !in nowPlaying.playingPackages -> "paused or stopped"
                statusVisible -> "the status bar is back"
                else -> "the video has left full screen"
            }
            EventLog.add(this, "Buio in sala ends ($why): the bar comes back")
            capsules.forEach { it.setDark(false) }
            tab?.animate()?.alpha(1f)?.setStartDelay(0)?.setDuration(220)?.setInterpolator(Curves.OPEN)?.start()
            // The lights come up: the bar returns as its presence has it (Trim rests again later)
            if ((Prefs.presence(this) == Presence.TRIM || moves.any { it.thin }) && !inFull()) scheduleRest()
            else { main.removeCallbacks(restNow); capsules.forEach { it.setResting(false) } }
        }
    }

    override fun onLive(view: View) {
        closePanels()
        onBarTouched()
        if (!nowPlaying.open()) EventLog.add(this, "Now playing: the player could not be opened")
    }

    override fun onLiveHeld(view: View) {
        closePanels()
        val t = nowPlaying.track ?: return
        val title = if (t.artist.isBlank()) t.title else "${t.title} · ${t.artist}"
        showMenu(title, listOf(
            (if (t.playing) "Pause" else "Play") to { closeMenu(); nowPlaying.toggle() },
            "Next" to { closeMenu(); nowPlaying.next() },
            "Previous" to { closeMenu(); nowPlaying.previous() },
            "Open ${apps.entry(t.pkg)?.label ?: "player"}" to { closeMenu(); nowPlaying.open() },
        ), view)
    }

    // ---- Fluido (18 Nov 2026): Senso reads the moment, Lume offers it ---------------------------

    /** The context engine, while Fluido is on. Public for the settings' debug view. */
    var senso: Senso? = null; private set
    /** Which hand is using the bar: -1 left, 1 right (the default: the outer end, beside Spia). */
    private var lumeHand = 1
    private var lumePendingHand: Int? = null
    private var lumeKey: String? = null
    private var touchingBar = false
    private var draggingBar = false

    private val sensoChanged: (Senso) -> Unit = { lumeChanged() }

    /** Starts or stops Senso with the Fluido switch. Off, the bar behaves as it did before Fluido. */
    fun fluidoCheck() {
        if (Prefs.fluido(this)) {
            // Now playing on the bar is the music's own light: Lume leaves listening to it
            val kinds = lumeKinds()
            if (senso != null && senso?.kinds != kinds) senso?.let { it.unwatch(sensoChanged); it.stop(); senso = null }
            if (senso == null) senso = Senso(this, "Fold Taskbar", kinds, injectable = true).also {
                it.homes(homes)
                it.watch(sensoChanged)
                it.start()
                EventLog.add(this, "Fluido on: Senso listening for ${kinds.joinToString { k -> k.label.lowercase() }}")
            }
            feedPlaying()
        } else senso?.let {
            it.unwatch(sensoChanged); it.stop(); senso = null
            EventLog.add(this, "Fluido off: Lume removed from the bar")
        }
        lumeChanged()
        main.removeCallbacks(applyNow); main.post(applyNow)
    }

    private fun feedPlaying() {
        val t = if (::nowPlaying.isInitialized) nowPlaying.track else null
        Lume.art = t?.art
        Lume.paused = t?.playing == false
        senso?.playing(t?.let { SensoPlaying(it.pkg, it.title, it.artist, it.playing, System.currentTimeMillis()) })
    }

    private val lumeRecede = Runnable {
        if (!Lume.offering) return@Runnable
        // A finger still on the bar keeps it; it recedes once the hand has left
        if (touchingBar) { scheduleLumeRecede(); return@Runnable }
        Lume.offering = false
        Lume.changed()
    }

    private fun scheduleLumeRecede() { main.removeCallbacks(lumeRecede); main.postDelayed(lumeRecede, Kit.RECEDE_MS) }

    /** Senso changed its mind (or Fluido was switched): Lume swells for a new moment, rests for none. */
    private fun lumeChanged() {
        val m = if (Prefs.fluido(this)) senso?.offered else null
        val key = m?.let { it.kind.id + "|" + it.why }
        val was = Lume.moment
        Lume.moment = m
        if (key == lumeKey) return
        lumeKey = key
        when {
            m == null -> {
                main.removeCallbacks(lumeRecede)
                Lume.offering = false
                if (was != null) EventLog.add(this, "Lume: at rest")
            }
            m.kind != was?.kind -> {
                // A new moment: it swells and offers, then recedes to a lit point
                Lume.offering = true
                scheduleLumeRecede()
                EventLog.add(this, "Lume: ${m.kind.label.lowercase()} (${m.percent}%) · ${m.why}")
            }
        }
        Lume.changed()
        applyPendingHand()
    }

    override fun onCapsuleTouch(down: Boolean, rawX: Float, rawY: Float) {
        touchingBar = down
        if (down) {
            val hand = if (rawX < screen().exactCenterX()) -1 else 1
            if (hand != lumeHand) lumePendingHand = hand
        }
        lumeQuiet()
        if (!down) { applyPendingHand(); if (Lume.offering) scheduleLumeRecede() }
    }

    /**
     * Concentrato: during a gesture on the bar (a slide, a drag, an app carried out), Lume steps
     * back to a point. A touch on Lume itself is not a gesture: the capsule leaves those out.
     */
    private fun lumeQuiet(drag: Boolean? = null) {
        drag?.let { draggingBar = it }
        val q = draggingBar || touchingBar
        if (q != Lume.quiet) { Lume.quiet = q; Lume.changed() }
    }

    /** Lume follows the hand, but never moves under a finger, nor while it is offering. */
    private fun applyPendingHand() {
        val h = lumePendingHand ?: return
        if (touchingBar || draggingBar || Lume.offering) return
        lumePendingHand = null
        if (h == lumeHand) return
        lumeHand = h
        main.removeCallbacks(applyNow); main.post(applyNow)
    }

    override fun onLume(view: View) {
        onBarTouched()
        val m = Lume.moment ?: return
        // A lit point first swells to show what it holds; the ring acts
        if (!Lume.offering) { Lume.offering = true; Lume.changed(); scheduleLumeRecede(); return }
        act(m)
    }

    /**
     * Hold: what the moment means, in plain words, and its one action. Nothing technical (how sure
     * Senso is lives in Settings → Fluido and the event log), and no "Not today" (a swipe does that).
     */
    override fun onLumeHeld(view: View) {
        closePanels()
        val m = Lume.moment ?: return
        showMenu(m.kind.label, listOf(
            m.why as CharSequence to { closeMenu(); act(m) },
            lumeVerb(m) as CharSequence to { closeMenu(); act(m) },
        ), view)
        EventLog.add(this, "Lume: held (${m.kind.label.lowercase()}; ${m.percent}% · ${m.reasons.joinToString(" · ")})")
    }

    /** The one thing a tap does, said as a button would say it. */
    private fun lumeVerb(m: Moment): String = when (m.kind) {
        Kind.RAIN_COMING -> "Open Cielo"
        Kind.LEAVING_SOON -> "Open in calendar"
        Kind.LISTENING -> if (Lume.paused) "Resume" else "Open the player"
        else -> "Open"
    }

    /** Listening is offered only while now playing is off the bar; on it, the thumbnail already says it. */
    private fun lumeKinds(): Set<Kind> = if (Prefs.liveMusic(this)) Lume.KINDS - Kind.LISTENING else Lume.KINDS

    override fun onLumeDismissed(view: View) { Lume.moment?.let { dismissLume(it) } }

    private fun dismissLume(m: Moment) {
        EventLog.add(this, "Lume: ${m.kind.label.lowercase()} put away for today")
        senso?.dismiss(m.kind)
    }

    /** Does the one thing the moment offers, then recedes. */
    private fun act(m: Moment) {
        val done = when (m.kind) {
            Kind.RAIN_COMING -> openCielo()
            Kind.LEAVING_SOON -> openEvent()
            Kind.LISTENING -> if (Lume.paused) { nowPlaying.toggle(); true } else nowPlaying.open()
            else -> false
        }
        EventLog.add(this, "Lume: ${m.kind.label.lowercase()} tapped" + if (done) "" else ", but nothing could be opened")
        main.removeCallbacks(lumeRecede)
        Lume.offering = false
        Lume.changed()
    }

    /** Cielo: the app sharing the rain, or failing that the installed app called Cielo. */
    private fun openCielo(): Boolean {
        val pkg = runCatching { packageManager.resolveContentProvider(Senso.RAIN.authority!!, 0)?.packageName }.getOrNull()
            ?: apps.all().firstOrNull { it.label.equals("Cielo", ignoreCase = true) }?.pkg
            ?: return false
        return openPackage(pkg)
    }

    /** The calendar, open at the event's time. */
    private fun openEvent(): Boolean {
        val start = senso?.signals?.event?.start ?: return false
        return runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("content://com.android.calendar/time/$start")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
    }

    private fun openPackage(pkg: String): Boolean {
        val i = packageManager.getLaunchIntentForPackage(pkg) ?: return false
        return runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    // ---- Show on unfold (2 Nov 2026) ----------------------------------------------------
    // Hide and Trim keep the bar out of full view, and after a night folded nobody remembers
    // where it was left. So every arrival (an unfold, or an unlock with the phone open) shows
    // where it lives, then lets it rest again. No timer: it happens every time.

    private val peeks = mutableListOf<PeekLight>()

    private fun showOnUnfold() {
        if (!Prefs.unfoldShowApplies(this) || hubInFull() || Prefs.collapsed(this) != null) return
        val mode = Prefs.unfoldShow(this)
        if (mode == UnfoldShow.OFF) return
        val hold = ENTRANCE_MS + UNFOLD_HOLD_MS
        val presence = Prefs.presence(this)
        if (mode == UnfoldShow.FULL) {
            if (presence == Presence.HIDE) {
                // Called up as if by a swipe, but held for the unfold's own time, whatever the
                // holding time is set to. A touch on the bar keeps it, as any call would
                revealed = true
                // The strips only call a hidden bar; over a shown one they would take its touches
                removeStrips()
                main.removeCallbacks(autoHideNow)
                main.postDelayed(autoHideNow, hold)
            } else {
                capsules.forEach { it.setResting(false) }
                main.removeCallbacks(restNow)
                main.postDelayed(restNow, hold)
            }
            EventLog.add(this, "Shown on unfold: full bar")
        } else {
            // Peek: the bar stays as it is; once it has its place, only the pill lights there
            main.postDelayed({ peek() }, 60)
            EventLog.add(this, "Shown on unfold: peek")
        }
    }

    // ---- Dittico (18 Nov 2026) ------------------------------------------------------------
    // The unfold is when you decide to work properly. If the app on screen is one half of a
    // saved pair, its partner waits as a ghost on the empty half: tap and the screen splits
    // (through SplitActivity, the route that works), ignore it and it sinks back after
    // DITTICO_WAIT_MS. Concentrato: a fast unfold means you want this one app big, so nothing is offered.

    private var openRate = 0f
    private var openAt = 0L
    private var ghost: View? = null
    private val ghostRecede = Runnable { dismissGhost(quick = true) }

    private fun ditticoOnUnfold() {
        if (!Prefs.dittico(this)) return
        val now = SystemClock.uptimeMillis()
        if (now - openAt < 4000 && openRate > FAST_OPEN_DEG_S) {
            EventLog.add(this, "Dittico: fast unfold (${openRate.toInt()}°/s), nothing offered")
            return
        }
        // Let the windows settle after the fold, then read what is on screen afresh
        main.postDelayed({
            bg.post {
                scanWindows()
                main.post { offerPartner() }
            }
        }, DITTICO_AFTER_MS)
    }

    private fun offerPartner() {
        if (!barOn || !isMainScreen() || locked()) return
        val front = onScreen.filter { it !in noRecents }
        val current = front.firstOrNull()
        if (current == null) { EventLog.add(this, "Dittico: no app on screen (home), nothing offered"); return }
        if (front.size > 1) { EventLog.add(this, "Dittico: already split, nothing offered"); return }
        val partner = Prefs.pairs(this).firstNotNullOfOrNull { (l, r) ->
            when (current) { l -> r; r -> l; else -> null }
        }?.takeIf { it != current }
        val mine = apps.entry(current)
        val theirs = partner?.let { apps.entry(it) }
        if (mine == null || theirs == null) {
            EventLog.add(this, "Dittico: ${mine?.label ?: current} has no saved partner")
            return
        }
        showGhost(mine, theirs)
    }

    private fun showGhost(mine: AppEntry, theirs: AppEntry) {
        dismissGhost(quick = true)
        val s = screen()
        // Upright, the crease runs down the middle and the leaf grows to its right; turned, it
        // runs across and the leaf drops below it
        val r = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).rotation
        val upright = r == android.view.Surface.ROTATION_0 || r == android.view.Surface.ROTATION_180
        lateinit var leaf: DitticoGhost
        leaf = DitticoGhost(this, Prefs.finish(this), apps.icon(theirs.pkg), theirs.label, "Beside ${mine.label}",
            upright, DITTICO_WAIT_MS,
            onAccept = {
                main.removeCallbacks(ghostRecede)
                EventLog.add(this, "Dittico: ${theirs.label} beside ${mine.label}")
                startSplit(mine.component, theirs.component)
                // The leaf finishes its flourish, then goes
                main.postDelayed({ if (ghost === leaf) { remove(leaf); ghost = null } }, 520)
            },
            onExpire = { dismissGhost() })
        leaf.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val x = if (upright) s.centerX() else s.centerX() - leaf.measuredWidth / 2
        val y = if (upright) s.centerY() - leaf.measuredHeight / 2 else s.centerY()
        add(leaf, params(Gravity.TOP or Gravity.START, x, y))
        ghost = leaf
        leaf.born()
        // A safety net: the leaf counts its own wait (and pauses it under a finger)
        main.removeCallbacks(ghostRecede)
        main.postDelayed(ghostRecede, DITTICO_WAIT_MS + 30_000)
        EventLog.add(this, "Dittico: offered ${theirs.label} beside ${mine.label}")
    }

    /** Tests only: the leaf as if Settings were in front and paired with Fold Taskbar. */
    fun previewDittico() = main.post {
        val mine = apps.entry("com.android.settings") ?: run { android.util.Log.i("Dittico", "no Settings entry"); return@post }
        val theirs = apps.entry(packageName) ?: run { android.util.Log.i("Dittico", "no own entry"); return@post }
        android.util.Log.i("Dittico", "preview: ${theirs.label} beside ${mine.label}")
        showGhost(mine, theirs)
    }

    private fun dismissGhost(quick: Boolean = false) {
        if (ghost != null) android.util.Log.i("Dittico", "leaf dismissed (quick=$quick) from ${Throwable().stackTrace.getOrNull(1)}")
        main.removeCallbacks(ghostRecede)
        val leaf = ghost as? DitticoGhost ?: run { remove(ghost); ghost = null; return }
        ghost = null
        if (quick || !leaf.isAttachedToWindow) { remove(leaf); return }
        leaf.recede { remove(leaf) }
    }

    private fun peek() {
        removePeeks()
        if (!barOn || !isMainScreen() || locked()) return
        val box = dp(PeekLight.PEEK_BOX_DP)
        hosts.indices.forEach { i ->
            val host = hosts[i]
            place(i)
            val lp = host.layoutParams as? WindowManager.LayoutParams ?: return@forEach
            host.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            val w = host.measuredWidth.takeIf { it > 0 } ?: host.width
            val h = host.measuredHeight.takeIf { it > 0 } ?: host.height
            if (w <= 0 || h <= 0) return@forEach
            val capsule = capsules.getOrNull(i)
            // On the active app's own pill when the capsule knows where it is; else the bar's middle
            val mark = capsule?.activeMark()
            val (cx, cy) = if (mark != null && capsule != null && capsule.width > 0)
                (lp.x + capsule.left + mark.centerX()) to (lp.y + capsule.top + mark.centerY())
            else (lp.x + w / 2f) to (lp.y + h / 2f)
            val (vertical, nearStart) = restingEdge(host)
            val tx = if (vertical) (if (nearStart) -1f else 1f) else 0f
            val ty = if (!vertical) (if (nearStart) -1f else 1f) else 0f
            val light = PeekLight(this, vertical, tx, ty)
            val p = params(Gravity.TOP or Gravity.START, (cx - box / 2f).toInt(), (cy - box / 2f).toInt(), w = box, h = box).apply {
                flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
            add(light, p)
            peeks += light
            light.play { remove(light); peeks.remove(light) }
        }
    }

    private fun removePeeks() { peeks.forEach { it.cancel(); remove(it) }; peeks.clear() }

    /** Whether the bar at [host] stands at a side, and whether it rests against the top or left edge. */
    private fun restingEdge(host: BarHost): Pair<Boolean, Boolean> {
        val spot = spotFor(Prefs.shape(this), hosts.indexOf(host).coerceAtLeast(0))
        return spot.vertical to (if (spot.vertical) spot.fx < 0.5f else spot.fy < 0.4f)
    }

    private fun showHost(host: BarHost, show: Boolean) {
        val shown = host.visibility == View.VISIBLE && host.tag != "leaving"
        if (show == shown) return
        host.animate().cancel()
        Tuning.cancel(host)
        val toward = morphTarget
        if (show) {
            host.tag = null
            host.visibility = View.VISIBLE
            // What was said to a window out of view may not have been heard
            host.post { giveTouches(hosts.indexOf(host), again = true) }
            if (entering) {
                entrance(host)
            } else if (toward != null) {
                // Expanding: the capsule grows back out of the tab
                val (tx, ty) = offsetTo(host, toward)
                host.translationX = tx * 0.7f; host.translationY = ty * 0.7f
                host.scaleX = 0.3f; host.scaleY = 0.3f; host.alpha = 0f
                host.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f).alpha(1f)
                    .setDuration(Curves.OPEN_MS).setInterpolator(Curves.OPEN).start()
            } else {
                // Advanced tuning (30 Oct 2026): from auto-hide, a recall or switching on, the bar
                // rises out of the edge it rests against on the tuned spring
                val (vertical, nearStart) = restingEdge(host)
                Tuning.show(host, vertical, nearStart)
            }
        } else {
            host.tag = "leaving"
            val end = Runnable {
                if (host.tag == "leaving") {
                    host.visibility = View.GONE
                    host.translationX = 0f; host.translationY = 0f; host.scaleX = 1f; host.scaleY = 1f
                }
            }
            if (toward != null) {
                // Collapsing: the capsule folds away into the tab
                val (tx, ty) = offsetTo(host, toward)
                host.animate().translationX(tx * 0.7f).translationY(ty * 0.7f).scaleX(0.3f).scaleY(0.3f).alpha(0f)
                    .setDuration(220).setInterpolator(Curves.CLOSE).withEndAction(end).start()
            } else {
                val (vertical, nearStart) = restingEdge(host)
                Tuning.hide(host, vertical, nearStart, end)
            }
        }
    }

    private fun offsetTo(host: View, target: Pair<Float, Float>): Pair<Float, Float> {
        val lp = host.layoutParams as WindowManager.LayoutParams
        return (target.first - (lp.x + host.width / 2f)) to (target.second - (lp.y + host.height / 2f))
    }

    private fun buildBar(shape: Shape, finish: Finish, iconDp: Int) {
        // The switch animation lives under the bar: the bar is the constant across apps, never
        // dimmed, blurred or covered while the next app arrives beneath it
        pour.ensure()
        val count = if (shape == Shape.PAIR) 2 else 1
        repeat(count) { i ->
            val capsule = Capsule(this, apps, finish, iconDp, this)
            capsule.vertical = spotFor(shape, i).vertical
            capsule.onRest = { giveTouches(capsules.indexOf(capsule)) }
            val host = BarHost(this, this).apply { visibility = View.GONE; addView(capsule) }
            // Keep each capsule centred on its spot as icons come and go
            host.addOnLayoutChangeListener { v, l, t, r, b, ol, ot, or_, ob ->
                val i = hosts.indexOf(v)
                if ((r - l != or_ - ol || b - t != ob - ot) && !(v as BarHost).dragging && i !in settling) { place(i); main.removeCallbacks(reseat); main.post(reseat) }
                if (r - l != or_ - ol || b - t != ob - ot) v.post { giveTouches(hosts.indexOf(v), again = true) }
            }
            // Watches touches outside it, for the infinite holding time
            add(host, params(Gravity.TOP or Gravity.START, 0, 0, watchOutside = true))
            host.setOnDragListener(dragEnd)
            capsules += capsule
            hosts += host
        }
        main.postDelayed(restNow, 1200)
        attachDrawer()
    }

    // ---- Where the bar sits -------------------------------------------------------

    private fun screen(): Rect = layoutBounds?.takeIf { hosts.isNotEmpty() } ?: liveBounds()

    /**
     * The main screen's size, read from the display itself (25 Oct 2026). This service's own
     * window metrics can lag an unfold by seconds; laying the bar out from them meant waiting,
     * or laying it out for the cover screen and then again for the main one.
     */
    private fun liveBounds(): Rect {
        val d = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val m = android.util.DisplayMetrics()
        @Suppress("DEPRECATION") d?.getRealMetrics(m)
        return if (m.widthPixels > 0) Rect(0, 0, m.widthPixels, m.heightPixels) else wm.currentWindowMetrics.bounds
    }
    private fun statusInset() =
        wm.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
    private fun navInset(): Int =
        wm.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom

    /** Size of a capsule's window, measured if it has not been laid out yet. */
    private fun hostSize(host: View): Pair<Int, Int> {
        if (host.width > 0 && host.height > 0) return host.width to host.height
        host.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        return host.measuredWidth to host.measuredHeight
    }

    /** The resting place along the bottom, just above the gesture area: the default. */
    private fun defaultSpot(shape: Shape, i: Int): Prefs.Spot {
        val s = screen()
        val hostH = dp(Prefs.iconDp(this) + LIGHT_STRIP_DP + 16 + 20)
        val cy = s.height() - navInset() - dp(6) + dp(10) - hostH / 2f
        val fx = if (shape == Shape.PAIR) (if (i == 0) 0.25f else 0.75f) else 0.5f
        return Prefs.Spot(fx, cy / s.height(), false)
    }

    private fun spotFor(shape: Shape, i: Int) = Prefs.spot(this, shape, i) ?: defaultSpot(shape, i)

    /** Where capsule [i]'s window sits on its saved spot, kept fully on screen. */
    private fun ownSeat(i: Int, host: View): Pair<Int, Int> {
        val s = screen()
        val spot = spotFor(Prefs.shape(this), i)
        val (w, h) = hostSize(host)
        val pad = dp(10)
        return (spot.fx * s.width() - w / 2f).toInt().coerceIn(-pad, s.width() - w + pad) to
            (spot.fy * s.height() - h / 2f).toInt().coerceIn(statusInset() - pad, s.height() - h + pad)
    }

    /** The same, moved along its edge as Cortesia asks. */
    private fun seat(i: Int, host: View): Pair<Int, Int> {
        val (x, y) = ownSeat(i, host)
        val along = moves.getOrNull(i)?.along ?: 0
        return if (spotFor(Prefs.shape(this), i).vertical) x to y + along else x + along to y
    }

    /** Puts capsule [i] on its saved spot, or beside it while Cortesia has it stand aside. */
    private fun place(i: Int) {
        val host = hosts.getOrNull(i) ?: return
        val lp = host.layoutParams as? WindowManager.LayoutParams ?: return
        val (_, h) = hostSize(host)
        val pad = dp(10)
        val (x, y0) = seat(i, host)
        var y = y0
        // Called back over a keyboard: it sits on the keyboard's top edge, not over the keys
        val kb = keyboardTop
        if (keyboardOverride && kb != null && y + h - pad > kb) y = (kb - h + pad).coerceAtLeast(statusInset() - pad)
        if (lp.x != x || lp.y != y) {
            lp.x = x; lp.y = y
            runCatching { wm.updateViewLayout(host, lp) }
        }
    }

    override fun onTouched() = onBarTouched()

    override fun onDragStart(host: BarHost) {
        lumeQuiet(drag = true)
        removeTicket(); liftUndo()
        closePanels()
        main.removeCallbacks(autoHideNow)
        // In the hand it is where the hand puts it
        hosts.indexOf(host).let { i -> strolls.remove(i)?.let { it.removeAllListeners(); it.cancel(); settling -= i }
            if (i in moves.indices) moves = moves.toMutableList().also { it[i] = CortesiaRules.Move() } }
        val lp = host.layoutParams as WindowManager.LayoutParams
        dragFrom = intArrayOf(lp.x, lp.y)
    }

    override fun onDrag(host: BarHost, dx: Float, dy: Float) {
        val lp = host.layoutParams as WindowManager.LayoutParams
        lp.x = dragFrom[0] + dx.toInt()
        lp.y = dragFrom[1] + dy.toInt()
        runCatching { wm.updateViewLayout(host, lp) }
    }

    /**
     * Where the bar settles when you let go. Near an edge it docks with a magnetic pull,
     * standing upright against the sides. Near the crease it centres on it. Thrown mostly
     * off the screen, it collapses into a tab on that edge.
     */
    override fun onDragEnd(host: BarHost) {
        lumeQuiet(drag = false)
        val i = hosts.indexOf(host)
        if (i < 0) return
        val shape = Prefs.shape(this)
        val s = screen()
        val lp = host.layoutParams as WindowManager.LayoutParams
        val pad = dp(10)
        val left = lp.x + pad; val top = lp.y + pad
        val right = lp.x + host.width - pad; val bottom = lp.y + host.height - pad
        val cw = right - left; val ch = bottom - top

        // Mostly off screen: collapse to a tab on that edge
        val visW = (minOf(right, s.width()) - maxOf(left, 0)).coerceAtLeast(0)
        val visH = (minOf(bottom, s.height()) - maxOf(top, 0)).coerceAtLeast(0)
        if (visW.toFloat() * visH < 0.55f * cw * ch) {
            val over = mapOf('L' to -left, 'R' to right - s.width(), 'T' to -top, 'B' to bottom - s.height())
            val edge = over.maxBy { it.value }.key
            val along = if (edge == 'L' || edge == 'R') (top + ch / 2f) / s.height() else (left + cw / 2f) / s.width()
            dock(i, host, edge, along)
            collapseTo(edge, along.coerceIn(0.08f, 0.92f))
            return
        }

        val m = dp(56)
        val dist = mapOf('L' to left, 'R' to s.width() - right, 'T' to top - statusInset(), 'B' to s.height() - navInset() - bottom)
        val near = dist.minBy { it.value }
        if (near.value <= m) {
            val along = if (near.key == 'L' || near.key == 'R') (top + ch / 2f) / s.height() else (left + cw / 2f) / s.width()
            dock(i, host, near.key, along)
        } else {
            // Floating freely: lies flat, and centres on the crease when close to it
            val capsule = capsules[i]
            capsule.vertical = false
            var cx = left + cw / 2f
            val cy = top + ch / 2f
            cx = creaseSnap(shape, i, cx)
            settle(i, host, cx / s.width(), cy / s.height(), vertical = false)
        }
    }

    /** Pins capsule [i] against [edge], [along] being its centre as a fraction along that edge. */
    private fun dock(i: Int, host: BarHost, edge: Char, along: Float) {
        val s = screen()
        val upright = edge == 'L' || edge == 'R'
        capsules[i].vertical = upright
        host.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val w = host.measuredWidth; val h = host.measuredHeight
        val pad = dp(10); val gap = dp(6)
        val cx = when (edge) {
            'L' -> gap - pad + w / 2f
            'R' -> s.width() - gap + pad - w / 2f
            else -> creaseSnap(Prefs.shape(this), i, along * s.width())
        }
        val cy = when (edge) {
            'T' -> statusInset() + gap - pad + h / 2f
            'B' -> s.height() - navInset() - gap + pad - h / 2f
            else -> (along * s.height()).coerceIn(statusInset() + h / 2f, s.height() - navInset() - h / 2f)
        }
        settle(i, host, cx / s.width(), cy / s.height(), upright)
    }

    private fun creaseAcross(): Boolean = runCatching {
        val r = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).rotation
        r == android.view.Surface.ROTATION_90 || r == android.view.Surface.ROTATION_270
    }.getOrDefault(false)

    /** On a flat bar, the crease is a magnet: centre on it, or on either half for the pair. */
    private fun creaseSnap(shape: Shape, i: Int, cx: Float): Float {
        // The crease runs down the inner screen held upright; on its side it runs across, and a
        // flat bar has no crease along it to centre on (29 Oct 2026)
        if (creaseAcross()) return cx
        val w = screen().width()
        val targets = if (shape == Shape.PAIR) listOf(w * 0.25f, w * 0.75f) else listOf(w * 0.5f)
        val pull = dp(28)
        return targets.firstOrNull { abs(it - cx) < pull } ?: cx
    }

    /** Saves the spot and glides the capsule there on the landing curve. */
    private fun settle(i: Int, host: BarHost, fx: Float, fy: Float, vertical: Boolean) {
        Prefs.setSpot(this, Prefs.shape(this), i, Prefs.Spot(fx, fy, vertical))
        glide(i, host, fx, fy)
        if (Prefs.autoHide(this) && revealed) scheduleAutoHide()
    }

    /** Glides capsule [i] to ([fx], [fy]) on the landing curve, saving nothing. */
    private fun glide(i: Int, host: BarHost, fx: Float, fy: Float) {
        val lp = host.layoutParams as WindowManager.LayoutParams
        val fromX = lp.x; val fromY = lp.y
        host.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val s = screen()
        val toX = (fx * s.width() - host.measuredWidth / 2f).toInt()
        val toY = (fy * s.height() - host.measuredHeight / 2f).toInt()
        settling += i
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240
            interpolator = Curves.OPEN
            addUpdateListener {
                val t = it.animatedFraction
                lp.x = (fromX + (toX - fromX) * t).toInt()
                lp.y = (fromY + (toY - fromY) * t).toInt()
                if (host.isAttachedToWindow) runCatching { wm.updateViewLayout(host, lp) }
            }
            doOnEnd { settling -= i; place(i); attachDrawer() }
            start()
        }
    }

    private fun ValueAnimator.doOnEnd(block: () -> Unit) = addListener(object : android.animation.AnimatorListenerAdapter() {
        override fun onAnimationEnd(animation: android.animation.Animator) = block()
    })

    // ---- Stallo (21 Dec 2026): a seat kept for one app --------------------------------------
    // Move the bar, collapse it or change In apps while an app is in front, and choose "Only in
    // this app": it goes back there every time that app comes forward, and to the usual place
    // everywhere else. Stallo.kt keeps the places; this follows the app in front and shows the offer.

    private var offerPkg: String? = null
    private val showOffer = Runnable { offerPkg?.let(::offerStall) }

    /**
     * Tells Stallo which app is in front (never the home screen or this app's settings) and, when
     * that changes whose place the bar should be in, takes it there.
     */
    private fun followFront() {
        val f = onScreen.firstOrNull()?.takeIf { it !in homes && it != packageName && it !in hidePackages }
        val arrived = f != Stallo.front
        if (arrived) {
            Stallo.front = f
            // Leaving the app ends its offer: the change stays everywhere, as it always did
            Stallo.expire()
            if (ticketFor != null && ticketFor != f) dismissTicket()
        }
        val now = Stallo.active(Stallo.store(this))
        if (now != stalled) {
            stalled = now
            restall(now, arrived)
        }
    }

    /** The bar takes up [pkg]'s own place (or the usual one, for null): its spots, its tab and its In apps choice. */
    private fun restall(pkg: String?, arrived: Boolean) {
        EventLog.add(this, if (pkg != null) "Stallo: ${apps.entry(pkg)?.label ?: pkg}'s own place" else "Stallo: the usual place")
        val shape = Prefs.shape(this)
        // Another place of its own: any stepping aside is worked out afresh from there
        forgetCourtesy()
        hosts.forEachIndexed { i, host ->
            val spot = spotFor(shape, i)
            capsules.getOrNull(i)?.let { if (it.vertical != spot.vertical) it.vertical = spot.vertical }
            if (host.dragging || i in settling) return@forEachIndexed
            if (barOn && host.visibility == View.VISIBLE && host.isAttachedToWindow) glide(i, host, spot.fx, spot.fy) else place(i)
        }
        // Going into or out of a tab grows out of it or folds into it, as a fling does
        tabCentre()?.let { morphTarget = it; main.postDelayed({ morphTarget = null }, 400) }
        // How it shows. Kept or given back in place (from the plaque or the menu), the bar
        // stays as it is in the hand; arriving in another app, it takes up that app's way
        listenForScrolls()
        if (arrived) { revealed = false; restIfTrim(); scheduleRest() }
    }

    /** The plaque beside the bar: "Only in <app>", for a few seconds after a change made in front of it. */
    private fun offerStall(pkg: String) {
        if (!Stallo.offering(pkg) || Stallo.front != pkg || !barOn || !isMainScreen()) return
        // One plaque at a time, and the one that can't be asked for again goes first
        if (undo != null) return
        val label = apps.entry(pkg)?.label?.toString() ?: return
        val t = ticket?.takeIf { ticketFor == pkg } ?: run {
            removeTicket()
            StalloTicket(this, Prefs.finish(this), listOfNotNull(apps.icon(pkg)), "Only in $label", "Kept for $label") { keepStall(pkg, label) }.also { v ->
                v.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
                v.alpha = 0f
                add(v, params(Gravity.TOP or Gravity.START, 0, 0))
                ticket = v; ticketFor = pkg
            }
        }
        val (dx, dy) = placeTicket(t)
        t.translationX = dx * dp(8); t.translationY = dy * dp(8)
        t.animate().alpha(1f).translationX(0f).translationY(0f).setDuration(Curves.OPEN_MS).setInterpolator(Curves.OPEN).start()
        t.run(StalloTicket.OFFER_MS) { Stallo.expire(); dismissTicket() }
    }

    /**
     * Sets the plaque beside the bar (or its tab), on the side towards the middle of the screen,
     * and returns the direction back towards the bar, for it to arrive from and leave towards.
     */
    private fun placeTicket(t: View, half: Int? = null): Pair<Float, Float> {
        val s = screen()
        val pad = dp(10)
        val a = Prefs.collapsed(this)?.let { tabRect(it.first, it.second) } ?: run {
            val r = Rect()
            // Both halves, or the one it is about: Undo stands by the half the finger was on
            (hosts.getOrNull(half ?: -1)?.let { listOf(it) } ?: hosts).forEach { h ->
                val lp = h.layoutParams as? WindowManager.LayoutParams ?: return@forEach
                val (w, hh) = hostSize(h)
                val one = Rect(lp.x + pad, lp.y + pad, lp.x + w - pad, lp.y + hh - pad)
                if (r.isEmpty) r.set(one) else r.union(one)
            }
            r
        }
        if (a.isEmpty) return 0f to 0f
        // With the grid open, beyond the grid: never over its search field
        drawer.area()?.let { a.union(it) }
        val tw = t.measuredWidth; val th = t.measuredHeight
        val gap = dp(12)
        val edge = mapOf('L' to a.left, 'R' to s.width() - a.right, 'T' to a.top, 'B' to s.height() - a.bottom).minBy { it.value }.key
        val (x, y) = when (edge) {
            'L' -> a.right + gap to a.centerY() - th / 2
            'R' -> a.left - gap - tw to a.centerY() - th / 2
            'T' -> a.centerX() - tw / 2 to a.bottom + gap
            else -> a.centerX() - tw / 2 to a.top - gap - th
        }
        val m = dp(8)
        val lp = t.layoutParams as? WindowManager.LayoutParams ?: return 0f to 0f
        lp.x = x.coerceIn(m, (s.width() - tw - m).coerceAtLeast(m))
        lp.y = y.coerceIn(statusInset() + m, (s.height() - navInset() - th - m).coerceAtLeast(statusInset() + m))
        runCatching { wm.updateViewLayout(t, lp) }
        return when (edge) { 'L' -> -1f to 0f; 'R' -> 1f to 0f; 'T' -> 0f to -1f; else -> 0f to 1f }
    }

    private fun keepStall(pkg: String, label: String) {
        Stallo.keep(Stallo.store(this), pkg)
        EventLog.add(this, "Stallo: kept for $label")
        main.postDelayed({ if (ticketFor == pkg) dismissTicket() }, StalloTicket.KEPT_MS)
        main.removeCallbacks(applyNow); main.post(applyNow)
    }

    /** The plaque leaves towards the bar. */
    private fun dismissTicket() {
        val t = ticket ?: return
        ticket = null; ticketFor = null
        seeOff(t)
    }

    private fun seeOff(t: StalloTicket) {
        t.stop()
        val lp = t.layoutParams as? WindowManager.LayoutParams
        val back = if (lp != null && isAttached(t)) placeTicketDirection(lp, t) else (0f to 0f)
        t.animate().alpha(0f).translationX(back.first * dp(6)).translationY(back.second * dp(6))
            .setDuration(Curves.CLOSE_MS).setInterpolator(Curves.CLOSE).withEndAction { remove(t) }.start()
    }

    private fun isAttached(v: View) = v.isAttachedToWindow

    /** Which way the bar lies from the plaque, read from where the plaque sits. */
    private fun placeTicketDirection(lp: WindowManager.LayoutParams, t: View): Pair<Float, Float> {
        val s = screen()
        val cx = lp.x + t.width / 2f; val cy = lp.y + t.height / 2f
        val d = mapOf('L' to cx, 'R' to s.width() - cx, 'T' to cy, 'B' to s.height() - cy).minBy { it.value }.key
        return when (d) { 'L' -> -1f to 0f; 'R' -> 1f to 0f; 'T' -> 0f to -1f; else -> 0f to 1f }
    }

    private fun removeTicket() {
        val t = ticket ?: return
        t.stop(); t.animate().cancel()
        remove(t)
        ticket = null; ticketFor = null
    }

    // ---- Undo (Job 30, 1 Jan 2027): what a hold menu takes off the bar can be put back --------------
    // The same plaque as Stallo's, beside the bar: what went, and Undo, for a few seconds. It outlasts a
    // turn of the phone or the bar stepping aside, with the time it had left.

    private class Undo(val icons: List<android.graphics.drawable.Drawable>, val said: String, val back: String,
                       val half: Int, val life: Long, val until: Long, val put: () -> Unit)
    private var undo: Undo? = null
    private var undoPlaque: StalloTicket? = null
    private val showUndo = Runnable { standUndo() }

    private fun offerUndo(pkgs: List<String>, said: String, back: String, half: Int, put: () -> Unit) {
        endUndo(); removeTicket()
        // As long as Stallo's offer, or longer for anyone who has asked Android for more time to read and reach
        val life = (getSystemService(ACCESSIBILITY_SERVICE) as? android.view.accessibility.AccessibilityManager)
            ?.getRecommendedTimeoutMillis(StalloTicket.OFFER_MS.toInt(), android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT or
                android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS)?.toLong() ?: StalloTicket.OFFER_MS
        undo = Undo(pkgs.mapNotNull { apps.icon(it) }, said, back, half, life, SystemClock.uptimeMillis() + OFFER_AFTER_MS + life, put)
        EventLog.add(this, said)
        offerUndoSoon()
    }

    private fun halfOf(key: String) = capsules.indexOfFirst { it.viewFor(key) != null }.coerceAtLeast(0)

    /** Once the bar has closed up over the gap, so the plaque stands by the bar as it now is. */
    private fun offerUndoSoon() { main.removeCallbacks(showUndo); main.postDelayed(showUndo, OFFER_AFTER_MS) }

    private fun standUndo() {
        val u = undo ?: return
        val left = u.until - SystemClock.uptimeMillis()
        if (left < 400) { endUndo(); return }
        if (!barOn || !isMainScreen() || undoPlaque != null) return
        lateinit var v: StalloTicket
        v = StalloTicket(this, Prefs.finish(this), u.icons, u.said, u.back, "Undo") {
            // Put back once, and from here the plaque only says so
            undo = null
            u.put()
            EventLog.add(this, "Undone: ${u.back}")
            main.postDelayed({ if (undoPlaque === v) leaveUndo() }, StalloTicket.KEPT_MS)
        }
        v.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        v.alpha = 0f
        add(v, params(Gravity.TOP or Gravity.START, 0, 0))
        undoPlaque = v
        val (dx, dy) = placeTicket(v, u.half)
        v.translationX = dx * dp(8); v.translationY = dy * dp(8)
        v.animate().alpha(1f).translationX(0f).translationY(0f).setDuration(Curves.OPEN_MS).setInterpolator(Curves.OPEN).start()
        v.run(left, (left.toFloat() / u.life).coerceAtMost(1f)) { undo = null; leaveUndo() }
    }

    /** The plaque leaves towards the bar. */
    private fun leaveUndo() { undoPlaque?.let { undoPlaque = null; seeOff(it) } }

    /** Taken off the screen with the bar; still owed while its time lasts. */
    private fun liftUndo() {
        main.removeCallbacks(showUndo)
        undoPlaque?.let { it.stop(); it.animate().cancel(); remove(it) }
        undoPlaque = null
    }

    private fun endUndo() { undo = null; liftUndo() }

    /** The menu's row for the app in front: keep the bar's place for it, or give it back. */
    private fun stalloRow(): Array<Pair<CharSequence, () -> Unit>> {
        val pkg = Stallo.front ?: return emptyArray()
        val label = apps.entry(pkg)?.label?.toString() ?: return emptyArray()
        val store = Stallo.store(this)
        return if (pkg in Stallo.apps(store)) arrayOf<Pair<CharSequence, () -> Unit>>("Back to usual place in $label" to {
            closeMenu()
            Stallo.release(store, pkg)
            EventLog.add(this, "Stallo: $label back to the usual place")
            main.removeCallbacks(applyNow); main.post(applyNow); Unit
        }) else arrayOf<Pair<CharSequence, () -> Unit>>("Only in $label" to {
            closeMenu()
            Stallo.keep(store, pkg)
            EventLog.add(this, "Stallo: kept for $label (from the menu)")
            main.removeCallbacks(applyNow); main.post(applyNow); Unit
        })
    }

    // ---- Cortesia (28 Dec 2026): the bar gives way to an app's buttons -----------------------------
    // When the bar's place lies over one of the app's buttons, that half slides along its edge to the
    // nearest clear stretch; with none in reach it shrinks to its line of trim, against the edge, and the
    // button beneath answers its own touches. Once the way is clear it goes home. Cortesia.kt reads where
    // the buttons are (never what they say), CortesiaRules.kt decides, and this seats the bar.
    //
    // It applies wherever the bar is in view over an app: Always, Recede and Trim. Not on the home screen,
    // where the bar belongs in full, nor with Hide, which keeps it out of the way already. Saved places
    // are never touched: a step aside is only ever an offset from them.

    /** What each half is doing now, by its place in [hosts]. */
    private var moves: List<CortesiaRules.Move> = emptyList()
    private var beneath: List<CortesiaRules.Button> = emptyList()
    private val strolls = HashMap<Int, ValueAnimator>()
    private var touchedAt = 0L
    private var lookedAt = 0L
    private var lookAskedAt = 0L
    private var lookGap = LOOK_GAP_MS
    private var lookScene = ""
    private var lookRound = 0
    private var clearSince = 0L
    /** The halves that have ever handed touches over: from then on their window's own have to be said each time it changes. */
    private val gaveTouches = HashMap<View, android.graphics.Region>()

    private fun cortesiaApplies(): Boolean {
        val front = onScreen.firstOrNull() ?: return false
        return Prefs.cortesia(this) && !Prefs.autoHide(this) && Prefs.collapsed(this) == null && !atHome(front) &&
            front !in hidePackages && !besideApp() && unsure < UNSURE_MOST && isMainScreen() && !locked()
    }

    /** Scans in a row that couldn't read what is in front. Remembered, it may be long gone: no step aside is kept on its account. */
    @Volatile private var unsure = 0
    private var homeSaidAt = 0L
    /** An app that home once spoke over and that stayed all the same: over it, only what is read is believed. */
    private var criedHome: String? = null
    /** The app that was in front as home said so. Until it speaks again, or another is read, it isn't believed to be there. */
    private var leftBehind: String? = null
    private fun wentHome() = homeSaidAt > 0L && onScreen.firstOrNull() == leftBehind && SystemClock.uptimeMillis() - homeSaidAt < HOME_SAID_MS
    /** Something in the app has changed since the last look was asked for. */
    private var stirred = false
    private val settled = Runnable { stirred = false; lookSoon() }

    /**
     * While the bar stands aside, or is a line, it makes sure of the screen every so often, as it does for a
     * keyboard. Android's word that an app has gone can be lost or late: the bar stayed a line on the home screen
     * for up to twenty seconds, its touches still the app's (28 Dec 2026).
     */
    private val asideWatch = object : Runnable {
        override fun run() {
            if (!barOn || moves.none { !it.still }) return
            scheduleScan()
            main.postDelayed(this, ASIDE_WATCH_MS)
        }
    }

    /** From apply(), whenever the bar has been laid out over what is on screen. */
    private fun beCourteous() {
        listenForScrolls()
        if (!cortesiaApplies()) { main.removeCallbacks(lookNow); lookAskedAt = 0L; clearSince = 0L; beneath = emptyList(); step(hosts.map { CortesiaRules.Move() }); return }
        val scene = "$onScreen|$onScreenBounds|$layoutKey|$buio"
        if (criedHome != null && criedHome != onScreen.firstOrNull()) criedHome = null
        if (homeSaidAt > 0L && !wentHome()) { if (onScreen.firstOrNull() == leftBehind) criedHome = leftBehind; homeSaidAt = 0L; leftBehind = null }
        if (scene != lookScene) { lookScene = scene; lookGap = LOOK_GAP_MS }
        lookSoon()
    }

    private val lookNow = Runnable { lookAround() }

    /** Asks for a look once the app has held still for [after], no closer together than [lookGap]. */
    private fun lookSoon(after: Long = LOOK_AFTER_MS, atOnce: Boolean = false) {
        if (!barOn || !cortesiaApplies()) return
        val now = SystemClock.uptimeMillis()
        // Just gone home, by its own word: the app remembered as in front no longer is
        if (wentHome()) { main.removeCallbacks(lookNow); main.postAtTime(lookNow, homeSaidAt + HOME_SAID_MS + after); return }
        if (lookAskedAt == 0L) lookAskedAt = now
        val still = if (now - lookAskedAt > LOOK_AT_LATEST_MS) now else now + after
        val due = if (atOnce) now + after else maxOf(still, lookedAt + lookGap)
        main.removeCallbacks(lookNow)
        main.postAtTime(lookNow, due)
    }

    /** Each half at its own place, never where it has stepped to. Null until the bar has been laid out. */
    private fun ownBars(): List<CortesiaRules.Bar>? {
        if (hosts.isEmpty() || hosts.any { it.width <= 0 || it.height <= 0 }) return null
        val s = screen(); val pad = dp(10); val rim = dp(6)
        val shape = Prefs.shape(this)
        return hosts.mapIndexed { i, h ->
            val (x, y) = ownSeat(i, h)
            val box = CortesiaRules.Box(x + pad, y + pad, x + h.width - pad, y + h.height - pad)
            if (spotFor(shape, i).vertical) CortesiaRules.Bar(box, true, statusInset() + rim, s.height() - navInset() - rim)
            else {
                // The hinge pair's halves keep to their own side of the crease
                val mid = s.width() / 2
                val own = shape == Shape.PAIR && !creaseAcross()
                CortesiaRules.Bar(box, false, if (own && box.l >= mid) mid + rim else rim, if (own && box.r <= mid) mid - rim else s.width() - rim)
            }
        }
    }

    private fun lookAround() {
        lookAskedAt = 0L
        // Under a keyboard or a panel the bar has its own manners; what it was doing holds until they go
        if (!barOn || !cortesiaApplies() || wentHome() || keyboardTop != null || systemInFront || covered()) return
        val bars = ownBars() ?: return
        val s = screen()
        // The whole stretch of each edge in use, and nothing beyond it
        val near = bars.map { if (it.upright) CortesiaRules.Box(it.box.l, 0, it.box.r, s.height()) else CortesiaRules.Box(0, it.box.t, s.width(), it.box.b) }
        val front = onScreen.firstOrNull()
        val round = ++lookRound
        val surface = dp(180)
        lookedAt = SystemClock.uptimeMillis()
        eyes.post {
            val seen = runCatching { Cortesia.look(windows, near, surface) }.getOrNull() ?: return@post
            main.post {
                if (round != lookRound || wentHome() || front != onScreen.firstOrNull() || keyboardTop != null) return@post
                // Cut short (an app still starting answers slowly), it may have missed the very button it stepped
                // aside for: never a reason to go home, and always one to look again, for a still page says nothing more
                if (!seen.whole) {
                    lookGap = (lookGap * 8 / 5).coerceAtMost(LOOK_GAP_MOST_MS)
                    lookSoon()
                    if (seen.buttons.isEmpty()) return@post
                }
                beneath = seen.buttons
                decide()
            }
        }
    }

    /** The bar changed length (an app joined it, a lamp lit): the same buttons, judged again. */
    private val reseat = Runnable { if (barOn && !wentHome() && cortesiaApplies() && beneath.isNotEmpty()) decide() }

    private fun handNear() = touchingBar || draggingBar || systemDragging || focused != null || drawer.isOpen || menuWindow != null ||
        hosts.any { it.dragging } || settling.isNotEmpty() || SystemClock.uptimeMillis() - touchedAt < HAND_NEAR_MS

    private fun decide() {
        val bars = ownBars() ?: return
        val was = hosts.indices.map { moves.getOrNull(it) ?: CortesiaRules.Move() }
        val z = CortesiaRules.Sizes(gap = dp(8), target = dp(48), reach = (maxOf(screen().width(), screen().height()) * 0.4f).toInt())
        // In the dark (Buio in sala) nothing may move across the film: the line alone, and the button its touches
        val want = CortesiaRules.plan(bars, beneath, was, z, slide = !buio)
        if (want == was) {
            clearSince = 0L
            lookGap = (lookGap * 8 / 5).coerceAtMost(LOOK_GAP_MOST_MS)
            // The same step, but the button under the line may have moved
            hosts.indices.forEach(::giveTouches)
            return
        }
        lookGap = LOOK_GAP_MS
        if (handNear()) { lookSoon(HAND_NEAR_MS / 2, atOnce = true); return }
        val now = SystemClock.uptimeMillis()
        if (want.indices.any { want[it].still && !was[it].still }) {
            if (clearSince == 0L) clearSince = now
            if (now - clearSince < HOME_AFTER_MS) { lookSoon(HOME_AFTER_MS - (now - clearSince) + 20, atOnce = true); return }
        }
        clearSince = 0L
        step(want)
    }

    /** Seats each half as asked: along its edge on the landing curve, into its line, or home. */
    private fun step(want: List<CortesiaRules.Move>) {
        val was = moves
        if (want == was) return
        moves = want
        main.removeCallbacks(asideWatch)
        if (want.any { !it.still }) main.postDelayed(asideWatch, ASIDE_WATCH_MS)
        want.forEachIndexed { i, m ->
            val before = was.getOrNull(i) ?: CortesiaRules.Move()
            if (m == before) return@forEachIndexed
            val host = hosts.getOrNull(i) ?: return@forEachIndexed
            val capsule = capsules.getOrNull(i) ?: return@forEachIndexed
            if (m.along != before.along) {
                if (host.visibility == View.VISIBLE && host.isAttachedToWindow && !host.dragging) stroll(i, host) else place(i)
            }
            if (m.thin != before.thin) {
                val (_, nearStart) = restingEdge(host)
                capsule.leanTo(if (!m.thin) 0f else if (nearStart) -1f else 1f)
                val trim = Prefs.presence(this) == Presence.TRIM || buio
                if (receded && host.visibility == View.VISIBLE && host.tag == null) {
                    host.animate().cancel()
                    val f = if (m.thin) 1f else 0.22f; val k = if (m.thin) 1f else 0.95f
                    host.animate().alpha(f).scaleX(k).scaleY(k).setStartDelay(0).setDuration(240).setInterpolator(Curves.OPEN).start()
                }
                if (m.thin) capsule.setResting(true) else if (!trim || inFull()) capsule.setResting(false)
                giveTouches(i)
            }
            val half = if (hosts.size < 2) "the bar" else if (i == 0) "the first half" else "the second half"
            EventLog.add(this, "Cortesia: $half " + when {
                m.thin -> "is its line, a button lies beneath and there is no room beside it"
                m.along != 0 -> "slides ${(kotlin.math.abs(m.along) / resources.displayMetrics.density).toInt()} dp clear of a button"
                else -> "goes home, the way is clear"
            })
        }
        sampleSoon(STROLL_MS + 60)
    }

    private fun stroll(i: Int, host: BarHost) {
        strolls.remove(i)?.let { it.removeAllListeners(); it.cancel() }
        val lp = host.layoutParams as? WindowManager.LayoutParams ?: return
        val fromX = lp.x; val fromY = lp.y
        val (toX, toY) = seat(i, host)
        settling += i
        strolls[i] = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = STROLL_MS
            interpolator = Curves.OPEN
            addUpdateListener {
                val t = it.animatedValue as Float
                lp.x = (fromX + (toX - fromX) * t).toInt()
                lp.y = (fromY + (toY - fromY) * t).toInt()
                if (host.isAttachedToWindow) runCatching { wm.updateViewLayout(host, lp) }
            }
            doOnEnd { strolls.remove(i); settling -= i; place(i); giveTouches(i) }
            start()
        }
    }

    /**
     * As a line over a button, the bar's window answers only where no button lies, and along the line itself
     * against the edge: every other touch goes to the app. Awake, all of it is the bar's again.
     */
    private fun giveTouches(i: Int, again: Boolean = false) {
        if (android.os.Build.VERSION.SDK_INT < 33) return
        val host = hosts.getOrNull(i) ?: return
        val capsule = capsules.getOrNull(i) ?: return
        val surface = host.rootSurfaceControl ?: return
        val lp = host.layoutParams as? WindowManager.LayoutParams ?: return
        if (moves.getOrNull(i)?.thin != true || !capsule.atRest || host.width <= 0) {
            // Given back in so many words, the whole window. "No region" (null) is not always passed on by Android,
            // and the bar was left deaf where a button had once been (28 Dec 2026, the search test's taps)
            if (host in gaveTouches && host.width > 0) tell(host, surface, android.graphics.Region(0, 0, host.width, host.height), again)
            return
        }
        val pad = dp(10); val into = dp(6)
        val w = host.width; val h = host.height
        val glass = CortesiaRules.Box(pad, pad, w - pad, h - pad)
        val (vertical, nearStart) = restingEdge(host)
        // As long as the line is drawn, from a little inside the glass out past its rim, where no button is
        val band = if (vertical) {
            val end = pad + (glass.h * 0.18f).toInt()
            if (nearStart) CortesiaRules.Box(0, end, pad + into, h - end) else CortesiaRules.Box(w - pad - into, end, w, h - end)
        } else {
            val end = pad + (glass.w * 0.18f).toInt()
            if (nearStart) CortesiaRules.Box(end, 0, w - end, pad + into) else CortesiaRules.Box(end, h - pad - into, w - end, h)
        }
        val local = beneath.map { b -> CortesiaRules.Button(CortesiaRules.Box(b.box.l - lp.x, b.box.t - lp.y, b.box.r - lp.x, b.box.b - lp.y)) }
        val region = android.graphics.Region()
        CortesiaRules.touchable(glass, band, local).forEach { region.op(it.l, it.t, it.r, it.b, android.graphics.Region.Op.UNION) }
        tell(host, surface, region, again)
    }

    /** Only when it differs from what was last said: each telling has Android go over every window on the screen. */
    private fun tell(host: View, surface: android.view.AttachedSurfaceControl, region: android.graphics.Region, again: Boolean) {
        if (!again && gaveTouches[host] == region) return
        runCatching { surface.setTouchableRegion(region) }.onSuccess { gaveTouches[host] = region }
    }

    /** Gone for a fold, a lock or a new layout: no step aside is carried over. */
    private fun forgetCourtesy() {
        main.removeCallbacks(lookNow); main.removeCallbacks(reseat)
        lookRound++
        lookAskedAt = 0L; lookedAt = 0L; clearSince = 0L; lookScene = ""; lookGap = LOOK_GAP_MS
        strolls.forEach { (i, a) -> a.removeAllListeners(); a.cancel(); settling -= i }
        strolls.clear()
        val was = moves
        moves = emptyList(); beneath = emptyList()
        was.forEachIndexed { i, m ->
            if (!m.thin) return@forEachIndexed
            capsules.getOrNull(i)?.let { it.leanTo(0f); if (Prefs.presence(this) != Presence.TRIM && !buio) it.setResting(false) }
            giveTouches(i)
        }
    }

    // ---- Collapsed to a tab -------------------------------------------------------

    private fun collapseTo(edge: Char, along: Float) {
        closePanels()
        val r = tabRect(edge, along)
        morphTarget = r.exactCenterX() to r.exactCenterY()
        Prefs.setCollapsed(this, edge to along)
        main.postDelayed({ morphTarget = null }, 400)
    }

    private fun expand() {
        val c = Prefs.collapsed(this) ?: return
        // Bring the bar back where the tab now is, if the tab was moved along its edge
        val shape = Prefs.shape(this)
        val count = if (shape == Shape.PAIR) 2 else 1
        val spots = (0 until count).map { spotFor(shape, it) }
        val upright = c.first == 'L' || c.first == 'R'
        val mean = spots.map { if (upright) it.fy else it.fx }.average().toFloat()
        val shift = c.second - mean
        spots.forEachIndexed { i, sp ->
            val moved = if (upright) sp.copy(fy = (sp.fy + shift).coerceIn(0.1f, 0.9f)) else sp.copy(fx = (sp.fx + shift).coerceIn(0.1f, 0.9f))
            Prefs.setSpot(this, shape, i, moved)
        }
        hosts.indices.forEach(::place)
        morphTarget = tabCentre()
        Prefs.setCollapsed(this, null)
        attachDrawer()
        main.postDelayed({ morphTarget = null }, 400)
    }

    private fun tabRect(edge: Char, along: Float): Rect {
        val s = screen()
        val upright = edge == 'L' || edge == 'R'
        // 48 dp deep to the finger (Job 7); the tab itself is drawn as before, against the edge
        val w = if (upright) dp(48) else dp(112)
        val h = if (upright) dp(112) else dp(48)
        val x = when (edge) {
            'L' -> 0
            'R' -> s.width() - w
            else -> (along * s.width() - w / 2f).toInt().coerceIn(0, s.width() - w)
        }
        val y = when (edge) {
            'T' -> statusInset()
            'B' -> s.height() - navInset() - h
            else -> (along * s.height() - h / 2f).toInt().coerceIn(statusInset(), s.height() - navInset() - h)
        }
        return Rect(x, y, x + w, y + h)
    }

    private fun tabCentre(): Pair<Float, Float>? {
        val c = Prefs.collapsed(this) ?: return null
        val r = tabRect(c.first, c.second)
        return r.exactCenterX() to r.exactCenterY()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showTab(c: Pair<Char, Float>) {
        val r = tabRect(c.first, c.second)
        tab?.let { t ->
            val lp = t.layoutParams as WindowManager.LayoutParams
            if (t.edge == c.first && abs(lp.x - r.left) <= 2 && abs(lp.y - r.top) <= 2) return
            removeTab()
        }
        val t = TabView(this).apply {
            edge = c.first
            contentDescription = "Show taskbar"
            alpha = 0f
            scaleX = 0.6f; scaleY = 0.6f
        }
        var downX = 0f; var downY = 0f; var moved = false
        var startX = 0; var startY = 0
        t.setOnTouchListener { v, e ->
            val lp = v.layoutParams as WindowManager.LayoutParams
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; moved = false; startX = lp.x; startY = lp.y
                    v.animate().scaleX(1.12f).scaleY(1.12f).setDuration(80).start()
                }
                MotionEvent.ACTION_MOVE -> {
                    val upright = c.first == 'L' || c.first == 'R'
                    val d = if (upright) e.rawY - downY else e.rawX - downX
                    if (abs(d) > dp(8)) moved = true
                    if (moved) {
                        // The tab slides along its edge
                        val s = screen()
                        if (upright) lp.y = (startY + d).toInt().coerceIn(statusInset(), s.height() - navInset() - v.height)
                        else lp.x = (startX + d).toInt().coerceIn(0, s.width() - v.width)
                        runCatching { wm.updateViewLayout(v, lp) }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                    val s = screen()
                    val upright = c.first == 'L' || c.first == 'R'
                    val transient = Prefs.collapsed(this) == null
                    if (moved && !transient) {
                        val along = if (upright) (lp.y + v.height / 2f) / s.height() else (lp.x + v.width / 2f) / s.width()
                        Prefs.setCollapsed(this, c.first to along)
                        sampleSoon(120)
                    } else if (!moved && e.actionMasked == MotionEvent.ACTION_UP) {
                        v.tick()
                        if (transient) {
                            keyboardOverride = true
                            EventLog.add(this, "Called back from beside the keyboard (tab)")
                            removeTab(); apply()
                        } else expand()
                    }
                }
            }
            true
        }
        add(t, params(Gravity.TOP or Gravity.START, r.left, r.top, w = r.width(), h = r.height()))
        tab = t
        t.animate().alpha(if (buio) TAB_DARK else 1f).scaleX(1f).scaleY(1f).setStartDelay(if (morphTarget != null) 140 else 0)
            .setDuration(Curves.OPEN_MS).setInterpolator(Curves.OPEN).start()
        sampleSoon(120)
    }

    private val KEYBOARD_TAB = 'R' to 0.4f

    private fun removeTab() {
        remove(tab); tab = null
    }

    // ---- Reading the screen behind the bar ------------------------------------------
    //
    // One screenshot serves three needs: the tone of smoked glass behind each capsule, the
    // tone of the collapsed tab, and Zoom's picture of the app you are in. Only small
    // regions are read; the screenshot is thrown away at once, and only Zoom's reduced
    // picture is kept, in memory. It runs after anything changes on screen and every two
    // seconds while there is something to adapt, so scrolling a page re-tunes the glass.

    private var lastShot = 0L
    private var ticking = false
    private var lastFront: String? = null
    private var frontSince = 0L
    private val snapshotAt = HashMap<String, Long>()
    private var loggedShotFailure = false

    private val sampleOnce = Runnable { sampleNow() }
    private val sampleTick = object : Runnable {
        override fun run() {
            if (!needsSampling()) { ticking = false; return }
            sampleNow()
            main.postDelayed(this, SAMPLE_EVERY_MS)
        }
    }

    /** Something changed on screen: read it again shortly, and keep reading while needed. */
    private fun sampleSoon(delay: Long = 350) {
        val front = onScreen.firstOrNull()
        if (front != lastFront) { lastFront = front; frontSince = SystemClock.uptimeMillis() }
        main.removeCallbacks(sampleOnce)
        main.postDelayed(sampleOnce, delay)
        if (!ticking && needsSampling()) { ticking = true; main.postDelayed(sampleTick, SAMPLE_EVERY_MS) }
    }

    private fun adaptiveGlass() = Prefs.finish(this).adaptive

    private fun needsSampling(): Boolean {
        if (folding || !::wm.isInitialized || !isMainScreen()) return false
        val barShowing = hosts.any { it.visibility == View.VISIBLE && it.tag != "leaving" }
        return (barShowing && adaptiveGlass()) || tab != null || snapshotWanted() != null
    }

    /** The app to picture for Zoom: alone on screen for a moment, not pictured recently. */
    private fun snapshotWanted(): String? {
        if (Prefs.motion(this).look == null) return null
        val front = onScreen.singleOrNull()?.takeIf { it !in noRecents && it != packageName } ?: return null
        val now = SystemClock.uptimeMillis()
        if (now - frontSince < 900) return null
        return if (now - (snapshotAt[front] ?: 0L) > 15_000) front else null
    }

    private fun sampleNow() {
        if (!needsSampling()) return
        val now = SystemClock.uptimeMillis()
        if (now - lastShot < 450) return
        lastShot = now

        // Decide what to read while the bar's layout is known, on this thread
        val pad = dp(10)
        val capsuleRects = if (adaptiveGlass()) hosts.mapIndexedNotNull { i, h ->
            val lp = h.layoutParams as? WindowManager.LayoutParams ?: return@mapIndexedNotNull null
            if (h.visibility != View.VISIBLE) null
            else i to Rect(lp.x + pad, lp.y + pad, lp.x + h.width - pad, lp.y + h.height - pad)
        } else emptyList()
        val tabR = Prefs.collapsed(this)?.takeIf { tab != null }?.let { tabRect(it.first, it.second) }
        val wanted = snapshotWanted()
        // 24 Oct 2026: a full-screen shot pictures the bar too, wherever it was at the time, so
        // a switch could show the bar in an old place inside the arriving app. On Android 14 and
        // later the app is pictured on its own, from its window alone, with nothing of ours in it.
        if (wanted != null && android.os.Build.VERSION.SDK_INT >= 34 && pictureWindow(wanted)) return
        val snapPkg = if (android.os.Build.VERSION.SDK_INT >= 34) null else wanted
        val ring = dp(28)
        val step = dp(4).coerceAtLeast(1)

        runCatching {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val hb = result.hardwareBuffer
                    bg.post {
                        runCatching {
                            val full = Bitmap.wrapHardwareBuffer(hb, result.colorSpace) ?: return@runCatching
                            val soft = full.copy(Bitmap.Config.ARGB_8888, false)
                            full.recycle()
                            val tones = capsuleRects.map { (i, r) -> i to zonesAround(soft, r, ring, step) }
                            val tabTone = tabR?.let { averageAround(soft, it, ring, step) }
                            snapPkg?.let { pkg -> storePicture(pkg, soft, null) }
                            soft.recycle()
                            main.post {
                                tones.forEach { (i, z) -> capsules.getOrNull(i)?.adaptTo(z) }
                                tabTone?.let { (_, lum) -> tab?.setBackdropLight(lum > 0.5f) }
                            }
                        }
                        hb.close()
                    }
                }

                override fun onFailure(errorCode: Int) {
                    if (!loggedShotFailure) EventLog.add(this@TaskbarService, "Screen reading refused (code $errorCode): glass and tab keep their default tones")
                    loggedShotFailure = true
                }
            })
        }.onFailure {
            if (!loggedShotFailure) EventLog.add(this, "Screen reading unavailable (${it.javaClass.simpleName}): turn Fold Taskbar off and on in Accessibility to grant it")
            loggedShotFailure = true
        }
    }

    /**
     * Pictures survive a restart (25 Oct 2026): kept as small JPEGs in the app's private cache,
     * which no other app can read and which Android clears on uninstall. Without this, every
     * update or reboot left the bar with no pictures, and the first switch to each app had
     * nothing to show. Blank (secure) screens are never kept, as before.
     */
    private fun snapshotFile(pkg: String) = java.io.File(java.io.File(cacheDir, "switch").apply { mkdirs() }, "$pkg.jpg")

    /**
     * 25 Oct 2026: pictures were kept 540 pixels wide and stretched across a screen four times
     * that, so every switch looked soft until the live app took over. Now they are kept at three
     * quarters of the screen's own resolution, as hardware bitmaps (they live in graphics memory
     * and draw on the first frame with no upload, so sharpness costs the motion nothing), with
     * a small soft copy made here, once, for Fuoco. Runs on the worker thread; [full] is not kept.
     */
    private fun storePicture(pkg: String, full: Bitmap, bounds: Rect?) {
        runCatching {
            val w = (full.width * 0.75f).toInt().coerceAtLeast(1)
            val h = (full.height * 0.75f).toInt().coerceAtLeast(1)
            val sharp = Bitmap.createScaledBitmap(full, w, h, true)
            // A private screen (banking, passwords) comes back black: never keep those
            if (isBlank(sharp)) { if (sharp !== full) sharp.recycle(); return }
            keepSnapshot(pkg, sharp, bounds)
            val hw = sharp.copy(Bitmap.Config.HARDWARE, false) ?: sharp
            val soft = softCopy(sharp)
            if (hw !== sharp && sharp !== full) sharp.recycle()
            main.post {
                snapshots[pkg] = hw
                soft?.let { softs[pkg] = it }
                if (bounds != null) snapshotBounds[pkg] = bounds else snapshotBounds.remove(pkg)
                snapshotAt[pkg] = SystemClock.uptimeMillis()
            }
        }
    }

    /** A soft copy of [b]: shrunk hard and drawn back up with filtering, as a hardware bitmap. */
    private fun softCopy(b: Bitmap): Bitmap? = runCatching {
        val small = Bitmap.createScaledBitmap(b, (b.width / 14).coerceAtLeast(2), (b.height / 14).coerceAtLeast(2), true)
        val back = Bitmap.createScaledBitmap(small, (b.width / 3).coerceAtLeast(2), (b.height / 3).coerceAtLeast(2), true)
        small.recycle()
        back.copy(Bitmap.Config.HARDWARE, false)?.also { back.recycle() } ?: back
    }.getOrNull()

    /** Loads the kept pictures once at start, off the main thread, so no switch waits on a decode. */
    private fun preloadPictures() {
        bg.post {
            val files = java.io.File(cacheDir, "switch").listFiles()?.sortedByDescending { it.lastModified() }?.take(8) ?: return@post
            val prefs = getSharedPreferences("switch_pictures", MODE_PRIVATE)
            for (f in files.reversed()) runCatching {
                val pkg = f.name.removeSuffix(".jpg")
                val sw = android.graphics.BitmapFactory.decodeFile(f.path) ?: return@runCatching
                val hw = sw.copy(Bitmap.Config.HARDWARE, false) ?: sw
                val soft = softCopy(sw)
                if (hw !== sw) sw.recycle()
                val bounds = prefs.getString(pkg, null)?.let { Rect.unflattenFromString(it) }
                main.post {
                    if (pkg !in snapshots) { snapshots[pkg] = hw; soft?.let { softs[pkg] = it }; bounds?.let { snapshotBounds[pkg] = it } }
                }
            }
        }
    }

    private fun keepSnapshot(pkg: String, bmp: Bitmap, bounds: Rect?) {
        runCatching {
            snapshotFile(pkg).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            getSharedPreferences("switch_pictures", MODE_PRIVATE).edit()
                .putString(pkg, bounds?.flattenToString()).apply()
        }
    }

    private fun loadSnapshot(pkg: String): Bitmap? = runCatching {
        val f = snapshotFile(pkg)
        if (!f.exists()) return null
        val b = android.graphics.BitmapFactory.decodeFile(f.path) ?: return null
        snapshots[pkg] = b
        getSharedPreferences("switch_pictures", MODE_PRIVATE).getString(pkg, null)?.let { Rect.unflattenFromString(it) }?.let { snapshotBounds[pkg] = it }
        b
    }.getOrNull()

    /** Pictures [pkg] from its own window (Android 14 and later), so nothing of the bar is in it. */
    private fun pictureWindow(pkg: String): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 34) return false
        val win = runCatching { windows }.getOrDefault(emptyList()).firstOrNull { w ->
            w.type == AccessibilityWindowInfo.TYPE_APPLICATION && runCatching { w.root?.packageName?.toString() }.getOrNull() == pkg
        } ?: return false
        val bounds = Rect().also { win.getBoundsInScreen(it) }
        return runCatching {
            takeScreenshotOfWindow(win.id, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val hb = result.hardwareBuffer
                    bg.post {
                        runCatching {
                            val full = Bitmap.wrapHardwareBuffer(hb, result.colorSpace) ?: return@runCatching
                            // A hardware bitmap cannot be drawn in software: copy it first, then reduce
                            val soft = full.copy(Bitmap.Config.ARGB_8888, false)
                            full.recycle()
                            storePicture(pkg, soft, bounds)
                            soft.recycle()
                        }
                        hb.close()
                    }
                }
                override fun onFailure(errorCode: Int) = Unit
            })
            true
        }.getOrDefault(false)
    }

    /**
     * The colour behind each stretch of a capsule: the capsule is cut into [ZONES] equal
     * slices along its length, and for each slice the screen just beyond its two long
     * edges is averaged. So each part of the bar answers to what is right next to it.
     */
    private fun zonesAround(b: Bitmap, r: Rect, ring: Int, step: Int): List<Pair<Int, Float>?> {
        val upright = r.height() > r.width()
        return (0 until ZONES).map { z ->
            val slice = if (upright) {
                val t = r.top + r.height() * z / ZONES; val btm = r.top + r.height() * (z + 1) / ZONES
                Rect(r.left - ring, t, r.right + ring, btm)
            } else {
                val l = r.left + r.width() * z / ZONES; val rt = r.left + r.width() * (z + 1) / ZONES
                Rect(l, r.top - ring, rt, r.bottom + ring)
            }
            averageIn(b, slice, r, step)
        }
    }

    private fun averageIn(b: Bitmap, area: Rect, skip: Rect, step: Int): Pair<Int, Float>? {
        if (!area.intersect(0, 0, b.width, b.height)) return null
        var rs = 0L; var gs = 0L; var bs = 0L; var n = 0
        var y = area.top
        while (y < area.bottom) {
            var x = area.left
            while (x < area.right) {
                if (!skip.contains(x, y)) {
                    val p = b.getPixel(x, y)
                    rs += (p shr 16) and 255; gs += (p shr 8) and 255; bs += p and 255; n++
                }
                x += step
            }
            y += step
        }
        if (n == 0) return null
        val rr = (rs / n).toInt(); val gg = (gs / n).toInt(); val bb = (bs / n).toInt()
        return ((rr shl 16) or (gg shl 8) or bb) to (0.2126f * rr + 0.7152f * gg + 0.0722f * bb) / 255f
    }

    /** Average colour and brightness of the band around [r], not including [r] itself. */
    private fun averageAround(b: Bitmap, r: Rect, ring: Int, step: Int): Pair<Int, Float>? {
        val area = Rect(r.left - ring, r.top - ring, r.right + ring, r.bottom + ring)
        if (!area.intersect(0, 0, b.width, b.height)) return null
        var rs = 0L; var gs = 0L; var bs = 0L; var n = 0
        var y = area.top
        while (y < area.bottom) {
            var x = area.left
            while (x < area.right) {
                if (!r.contains(x, y)) {
                    val p = b.getPixel(x, y)
                    rs += (p shr 16) and 255; gs += (p shr 8) and 255; bs += p and 255; n++
                }
                x += step
            }
            y += step
        }
        if (n == 0) return null
        val rr = (rs / n).toInt(); val gg = (gs / n).toInt(); val bb = (bs / n).toInt()
        val lum = (0.2126f * rr + 0.7152f * gg + 0.0722f * bb) / 255f
        return ((rr shl 16) or (gg shl 8) or bb) to lum
    }

    private fun isBlank(b: Bitmap): Boolean {
        var sum = 0L
        var n = 0
        var y = 0
        while (y < b.height) {
            var x = 0
            while (x < b.width) {
                val p = b.getPixel(x, y)
                sum += ((p shr 16) and 255) + ((p shr 8) and 255) + (p and 255)
                n++
                x += 24
            }
            y += 24
        }
        return n == 0 || sum / (n * 3) < 6
    }

    // ---- Auto-hide ----------------------------------------------------------------

    private val autoHideNow = Runnable {
        if (drawer.isOpen || menuWindow != null || hosts.any { it.dragging }) { scheduleAutoHide(); return@Runnable }
        revealed = false
        apply()
    }

    private fun scheduleAutoHide() {
        main.removeCallbacks(autoHideNow)
        // Advanced tuning: the holding time. Infinite keeps the bar until a touch lands outside it
        val hold = Tuning.holdMs(this) ?: return
        if (Prefs.autoHide(this)) main.postDelayed(autoHideNow, hold)
    }

    /** A touch landed outside the bar. With an infinite holding time, that is what hides it. */
    override fun onOutside() {
        // Every capsule hears a touch outside itself, including a touch on the other capsule of a
        // pair. So the touch is judged a moment later: if it landed on the bar after all, it is
        // a use of the bar, not a tap elsewhere.
        val at = SystemClock.uptimeMillis()
        main.removeCallbacks(outsideNow)
        outsideAt = at
        main.postDelayed(outsideNow, 60)
    }

    private var outsideAt = 0L
    private val outsideNow = Runnable {
        if (usedAt >= outsideAt - 20) return@Runnable
        // Recede: a tap elsewhere sends the bar back, once its time in full is over
        if (Prefs.presence(this) == Presence.RECEDE && Prefs.recedeOnTap(this)) recede(byTap = true)
        // Auto-hide with an infinite holding time: a tap elsewhere is what hides it
        if (!Prefs.autoHide(this) || !revealed || Tuning.holdMs(this) != null) return@Runnable
        if (drawer.isOpen || menuWindow != null || hosts.any { it.dragging }) return@Runnable
        revealed = false
        apply()
    }

    // Advanced tuning: the reaction delay, held once per swipe however many moves it reports
    private var revealQueued = false
    private var revealFrom: View? = null
    private val revealQueuedNow = Runnable { revealQueued = false; if (!revealed) { revealFrom?.tick(); reveal() }; revealFrom = null }
    private fun revealSoon(from: View) {
        if (revealed || revealQueued) return
        revealFrom = from
        val d = Tuning.delayMs(this)
        if (d <= 0) { revealQueuedNow.run(); return }
        revealQueued = true
        main.postDelayed(revealQueuedNow, d)
    }

    private fun reveal() {
        removePeeks()
        revealed = true
        apply()
        scheduleAutoHide()
    }

    /** Any touch on the bar keeps it up for a few more seconds. */
    private fun onBarTouched() {
        markUsed()
        removePeeks()
        touchedAt = SystemClock.uptimeMillis()
        returnFromRecede(gentle = false)
        if (Prefs.autoHide(this) && revealed) scheduleAutoHide()
        scheduleRest()
    }

    /** Invisible strips over each hidden capsule's footprint. Swipe or tap one to bring the bar back. */
    @SuppressLint("ClickableViewAccessibility")
    private fun showStrips() {
        // 30 Oct 2026, calling the bar back was hit and miss. Three causes, all fixed here:
        // the strips were laid where the capsule's window last was, which after a rebuild while
        // hidden was the corner of the screen; once made they never moved with the bar; and each
        // covered only the icons, so a swipe begun a little below them missed. Now each capsule
        // is placed first, the strips are rebuilt whenever their place changes, and each reaches
        // from just past the bar to the edge it rests against, stopping short of the system's
        // own gesture areas so home and back still work.
        val s = screen()
        val boxes = hosts.indices.mapNotNull { i ->
            val host = hosts[i]
            place(i)
            val lp = host.layoutParams as? WindowManager.LayoutParams ?: return@mapNotNull null
            host.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            val w = host.measuredWidth.takeIf { it > 0 } ?: host.width
            val h = host.measuredHeight.takeIf { it > 0 } ?: host.height
            if (w <= 0 || h <= 0) return@mapNotNull null
            val pad = dp(10)
            val r = Rect(lp.x + pad, lp.y + pad, lp.x + w - pad, lp.y + h - pad)
            val (vertical, nearStart) = restingEdge(host)
            val reach = dp(20); val inward = dp(24); val edgeSafe = dp(24)
            if (!vertical) {
                r.left -= reach; r.right += reach
                if (nearStart) { r.top = statusInset(); r.bottom += inward } else { r.top -= inward; r.bottom = s.height() - navInset() }
            } else {
                r.top -= reach; r.bottom += reach
                if (nearStart) { r.left = edgeSafe; r.right += inward } else { r.left -= inward; r.right = s.width() - edgeSafe }
            }
            r.intersect(0, statusInset(), s.width(), s.height() - navInset())
            r.takeIf { it.width() > 0 && it.height() > 0 }
        }
        val key = boxes.joinToString("|") { it.flattenToString() }
        if (key == stripKey && stripWindows.isNotEmpty()) return
        removeStrips()
        stripKey = key
        boxes.forEach { r ->
            val strip = View(this).apply {
                contentDescription = "Show taskbar"
                var downX = 0f; var downY = 0f
                setOnTouchListener { _, e ->
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY }
                        // Advanced tuning: call sensitivity sets how far the swipe must travel
                        MotionEvent.ACTION_MOVE -> if (abs(downY - e.rawY) + abs(downX - e.rawX) > dp(Tuning.callThresholdDp(this@TaskbarService))) revealSoon(this)
                        MotionEvent.ACTION_UP -> revealSoon(this)
                    }
                    true
                }
            }
            add(strip, params(Gravity.TOP or Gravity.START, r.left, r.top, w = r.width(), h = r.height()))
            stripWindows += strip
        }
    }

    private var stripKey = ""

    private fun removeStrips() { stripWindows.forEach(::remove); stripWindows.clear(); stripKey = "" }

    // ---- Contents -----------------------------------------------------------------

    /** An app taken off the recents while it was in front. */
    private var letGo: String? = null

    private fun recordRecents() {
        val hidden = HomeStore.hidden(this)
        val eligible = { p: String -> p !in noRecents && p != packageName && p !in hidden && p !in Prefs.pinned(this) && apps.isLaunchable(p) }
        val front = onScreen.firstOrNull() ?: return
        // Taken off the recents while in front (Job 30): it stays off until he has been elsewhere. Noted afresh at
        // every look, it used to be back before the menu had closed
        if (front == letGo) return
        letGo = null
        if (front in noRecents || front == packageName || front in hidden || !apps.isLaunchable(front)) return
        Prefs.pushRecent(this, front)
        if (front !in Prefs.pinned(this)) Prefs.trayAdd(this, front, Prefs.recentCount(this), eligible)
    }

    /**
     * Pictures the screen being left: every app window on screen (never the bar or the grid),
     * composed at half size in their stacking order. Calls [done] once, on the main thread,
     * within 140ms at most; with no picture (older Android, or refused) it passes nulls.
     */
    private var backdropSoft: Bitmap? = null

    private fun captureLeaving(done: (Bitmap?, Rect?) -> Unit) {
        var finished = false
        fun finish(b: Bitmap?, r: Rect?) { if (finished) { b?.recycle(); return }; finished = true; done(b, r) }
        val area = Rect(screen())
        if (android.os.Build.VERSION.SDK_INT < 34) { finish(null, null); return }
        val wins = runCatching { windows }.getOrDefault(emptyList())
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedBy { it.layer }
        if (wins.isEmpty()) { finish(null, null); return }
        main.postDelayed({ finish(null, null) }, 140)
        val shots = arrayOfNulls<Pair<Bitmap, Rect>>(wins.size)
        var pending = wins.size
        val scale = 0.75f
        fun compose() {
            bg.post {
                val out = runCatching {
                    val b = Bitmap.createBitmap((area.width() * scale).toInt().coerceAtLeast(1), (area.height() * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                    val c = android.graphics.Canvas(b)
                    c.drawColor(android.graphics.Color.BLACK)
                    val p = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
                    for (s in shots) {
                        val (bmp, r) = s ?: continue
                        val dst = android.graphics.RectF((r.left - area.left) * scale, (r.top - area.top) * scale, (r.right - area.left) * scale, (r.bottom - area.top) * scale)
                        c.drawBitmap(bmp, null, dst, p)
                        bmp.recycle()
                    }
                    b
                }.getOrNull()
                val soft = out?.let { softCopy(it) }
                val hw = out?.let { o -> o.copy(Bitmap.Config.HARDWARE, false)?.also { o.recycle() } ?: o }
                main.post { if (hw != null) { backdropSoft = soft; finish(hw, area) } else { soft?.recycle(); finish(null, null) } }
            }
        }
        wins.forEachIndexed { i, w ->
            val r = Rect().also { w.getBoundsInScreen(it) }
            val ok = runCatching {
                takeScreenshotOfWindow(w.id, mainExecutor, object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        val hb = result.hardwareBuffer
                        // Copied off the main thread: a full-screen copy would cost the motion a frame
                        bg.post {
                            val soft = runCatching {
                                Bitmap.wrapHardwareBuffer(hb, result.colorSpace)?.let { hw ->
                                    val half = Bitmap.createScaledBitmap(hw.copy(Bitmap.Config.ARGB_8888, false), (hw.width * scale).toInt().coerceAtLeast(1), (hw.height * scale).toInt().coerceAtLeast(1), true)
                                    hw.recycle(); half
                                }
                            }.getOrNull()
                            hb.close()
                            main.post { shots[i] = soft?.let { it to r }; if (--pending == 0) compose() }
                        }
                    }
                    override fun onFailure(errorCode: Int) { if (--pending == 0) compose() }
                })
            }.isSuccess
            if (!ok && --pending == 0) compose()
        }
    }

    /**
     * The picture hands over only once the app has really drawn its screen: a window with
     * content, not the splash a cold start shows first. Checked each frame, for up to 700ms.
     */
    private fun handOverWhenDrawn(pkg: String, since: Long) {
        val ready = runCatching { windows }.getOrDefault(emptyList()).any { w ->
            w.type == AccessibilityWindowInfo.TYPE_APPLICATION && runCatching {
                val root = w.root
                root?.packageName?.toString() == pkg && root.childCount > 0
            }.getOrDefault(false)
        }
        if (ready || SystemClock.uptimeMillis() - since > 700) { pour.arrived(); return }
        main.postDelayed({ handOverWhenDrawn(pkg, since) }, 16)
    }

    private fun reportOpenTime() {
        val p = pendingOpen ?: return
        if (onScreen.firstOrNull() == p) {
            if (::pour.isInitialized) handOverWhenDrawn(p, SystemClock.uptimeMillis())
            val ms = SystemClock.uptimeMillis() - pendingOpenAt
            EventLog.add(this, "Opened ${apps.entry(p)?.label ?: p} in ${ms}ms")
            pendingOpen = null
        } else if (SystemClock.uptimeMillis() - pendingOpenAt > 4000) {
            EventLog.add(this, "Tap on ${apps.entry(p)?.label ?: p}: app did not come forward within 4s")
            pendingOpen = null
        }
    }

    private fun slotGroups(shape: Shape, iconDp: Int, screenW: Int): List<List<Slot>> {
        val maxSlots = maxSlots(screenW, iconDp, shape)
        val pinned = Prefs.pinned(this).filter { apps.isLaunchable(it) }
        val pairs = Prefs.pairs(this).filter { (l, r) -> apps.isLaunchable(l) && apps.isLaunchable(r) }
            .map { (l, r) -> Slot.AppPair(l, r) }
        val tray = Prefs.tray(this)
            .filter { it !in pinned && it !in noRecents && apps.isLaunchable(it) }
            .take(Prefs.recentCount(this))
        // Live sits at the bar's outer end, as the Duo's column sits at the screen's edge
        // Spia's lamps sit with them, at the end nearest the clock (16 Nov 2026)
        val live = listOfNotNull(Slot.Spia.takeIf { spiaLamps().isNotEmpty() }, Slot.Live.takeIf { liveTrack() != null }, Slot.Status.takeIf { wantStatus() })
        // Lume (18 Nov 2026) sits in the trim at the end nearest the hand: beside the grid button
        // for the left hand, at the outer end for the right
        val lumeL = if (Prefs.fluido(this) && lumeHand < 0) listOf<Slot>(Slot.Lume) else emptyList()
        val lumeR = if (Prefs.fluido(this) && lumeHand >= 0) listOf<Slot>(Slot.Lume) else emptyList()
        return when (shape) {
            Shape.PAIR -> listOf(
                listOf(Slot.AllApps) + lumeL + (pinned.map { Slot.App(it) } + pairs).take((maxSlots - 1 - lumeL.size).coerceAtLeast(0)),
                // The second capsule gets its own handle at its outer end, mirroring the grid
                // button, so in split screen each half of the bar can sit over its own app
                tray.take((maxSlots - 1 - live.size - lumeR.size).coerceAtLeast(1)).map { Slot.App(it) } +
                    (if (live.isNotEmpty()) listOf(Slot.Divider) + live else emptyList()) + lumeR + Slot.Grip,
            )
            Shape.CAPSULE -> {
                val lumes = lumeL.size + lumeR.size
                val p = pinned.take((maxSlots - 1) / 2 + 1)
                val r = tray.take((maxSlots - 1 - p.size - pairs.size - live.size - lumes).coerceAtLeast(1))
                val pr = pairs.take((maxSlots - 1 - p.size).coerceAtLeast(0))
                listOf(
                    listOf(Slot.AllApps) + lumeL + p.map { Slot.App(it) } + pr +
                        (if (p.isNotEmpty() && r.isNotEmpty()) listOf(Slot.Divider) else emptyList()) +
                        r.map { Slot.App(it) } +
                        (if (live.isNotEmpty()) listOf(Slot.Divider) + live else emptyList()) + lumeR
                )
            }
        }
    }

    /** How many icons fit in one capsule without crossing the crease or the screen edge. */
    private fun maxSlots(screenW: Int, iconDp: Int, shape: Shape): Int {
        val room = if (shape == Shape.PAIR) screenW / 2 - dp(40) else (screenW * 0.9f).toInt()
        val per = dp(iconDp) + dp(iconDp * 0.28f)
        return ((room - dp(iconDp * 0.64f)) / per).coerceAtLeast(3)
    }

    private fun shadowHost(child: View): FrameLayout = FrameLayout(this).apply {
        clipChildren = false
        clipToPadding = false
        val p = dp(10)
        setPadding(p, p, p, p)
        addView(child)
    }

    private fun params(gravity: Int, x: Int, y: Int, w: Int = WindowManager.LayoutParams.WRAP_CONTENT,
                       h: Int = WindowManager.LayoutParams.WRAP_CONTENT, watchOutside: Boolean = false) =
        WindowManager.LayoutParams(
            w, h,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                (if (watchOutside) WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH else 0),
            PixelFormat.TRANSLUCENT,
        ).apply {
            this.gravity = gravity
            this.x = x
            this.y = y
            // Measure from the physical screen edge; we add the system bars ourselves
            setFitInsetsTypes(0)
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }

    private fun add(v: View, p: WindowManager.LayoutParams) {
        runCatching { wm.addView(v, p) }.onFailure { EventLog.add(this, "Could not draw: ${it.javaClass.simpleName}") }
    }

    private fun remove(v: View?) { if (v != null) runCatching { wm.removeView(v) } }

    private fun removeBar() {
        removeStrips()
        // Laid out again, by a turn above all: the plaque too, beside the bar's new place, with the time it had left
        liftUndo()
        forgetCourtesy()
        if (::drawer.isInitialized) drawer.detach()
        if (::pour.isInitialized) pour.detach()
        hosts.forEach(::remove); hosts.clear(); capsules.clear(); gaveTouches.clear()
    }

    private var heldSearch: AppDrawer.Held? = null
    private val resumeSearch = Runnable {
        val h = heldSearch ?: return@Runnable
        heldSearch = null
        if (!barOn || drawer.isOpen) return@Runnable
        attachDrawer(); readDrawerBackdrop(); drawer.open(null, h.heading); drawer.resume(h)
    }

    private fun closePanels() { closeMenu(); if (::drawer.isInitialized) drawer.close() }

    // ---- Actions ------------------------------------------------------------------

    override fun onApp(pkg: String, view: View) = launch(pkg, view)

    private fun launch(pkg: String, source: View? = null) {
        if (onScreen.size == 1 && onScreen.first() == pkg) { closePanels(); return }
        pendingOpen = pkg
        pendingOpenAt = SystemClock.uptimeMillis()
        markUsed()
        val pic = snapshots[pkg]
        val motion = Prefs.motion(this)
        val look = motion.look
        // The bar's motion goes up first, on this frame, so the quietly launched app appears
        // underneath it and is never seen arriving on its own
        val across = hosts.firstOrNull { it.visibility == View.VISIBLE && it.width > 0 }?.let { it.width >= it.height } ?: true
        val drawn = look != null && source != null && source.isAttachedToWindow && isMainScreen() &&
            runCatching { pour.play(source, screen(), pic, apps.icon(pkg), look = look, concentrato = Prefs.concentrato(this), land = snapshotBounds[pkg], barAcross = across, softPicture = softs[pkg]) }
                .onFailure { EventLog.add(this, "Pour motion failed: ${it.javaClass.simpleName}") }.isSuccess
        // The screen being left is pictured first and held under the motion; only then does the
        // new app launch beneath it, so it is never glimpsed early (see Pour.setBackdrop)
        // Opened from the grid: the grid is not part of that picture, so as the picture fades in
        // over 90ms the grid fades away with it, then is put away at once with no hidden drain
        val fromGrid = drawn && ::drawer.isInitialized && drawer.isOpen
        if (drawn) captureLeaving { shot, area ->
            pour.setBackdrop(shot, area, backdropSoft); backdropSoft = null; apps.openQuiet(pkg)
            if (fromGrid) main.postDelayed({ drawer.close(animated = false) }, 110)
        }
        else apps.open(pkg, source, pic)
        if (fromGrid) closeMenu() else closePanels()
        if (Prefs.autoHide(this) && revealed) {
            main.removeCallbacks(autoHideNow)
            main.postDelayed(autoHideNow, 600)
        }
    }

    override fun onAppHeld(pkg: String, view: View) = openMenu(pkg, view)

    override fun onAllAppsHeld(view: View) {
        closePanels()
        (view as? GlyphView)?.animateOpen(0f, Curves.CLOSE_MS, Curves.CLOSE)
        // The menu and settings say the same thing (1 Nov 2026): the In apps choice here is the
        // In apps choice in settings, same words, same order, the current one marked
        val presences = Presence.entries
        val pairRow = splitPair()?.let { (l, r) ->
            listOf("Save ${apps.entry(l)?.label} + ${apps.entry(r)?.label} as a pair" to {
                closeMenu(); Prefs.addPair(this, l, r)
                EventLog.add(this, "Pair saved from the screen: ${apps.entry(l)?.label} + ${apps.entry(r)?.label}")
            })
        } ?: emptyList()
        showMenu("Taskbar", pairRow, view, MenuChoice("In apps", presences.map { it.label }, presences.indexOf(Prefs.presence(this))) {
            closeMenu(); revealed = false; Prefs.setPresence(this, presences[it])
            EventLog.add(this, "In apps set from the bar's menu: ${presences[it].label}")
        }, listOf(
            "Collapse to a tab" to {
                closeMenu()
                hosts.firstOrNull()?.let { host ->
                    val lp = host.layoutParams as WindowManager.LayoutParams
                    val s = screen()
                    val cx = lp.x + host.width / 2f; val cy = lp.y + host.height / 2f
                    val d = mapOf('L' to cx, 'R' to s.width() - cx, 'T' to cy, 'B' to s.height() - cy)
                    val edge = d.minBy { it.value }.key
                    val along = if (edge == 'L' || edge == 'R') cy / s.height() else cx / s.width()
                    collapseTo(edge, along.coerceIn(0.08f, 0.92f))
                }
            },
            // Stallo (21 Dec 2026): the app in front can keep the bar's place and In apps choice for
            // itself, or give them back. The same words as Taskbar settings' Only in this app list
            *stalloRow(),
            // Show on unfold: the same choice, in the same words, as in Taskbar settings. Shown
            // only where it applies, and the menu opens again on the new value
            *(if (Prefs.unfoldShowApplies(this)) arrayOf("Show on unfold: ${Prefs.unfoldShow(this).label}" to {
                val all = UnfoldShow.entries
                Prefs.setUnfoldShow(this, all[(all.indexOf(Prefs.unfoldShow(this)) + 1) % all.size])
                closeMenu()
                onAllAppsHeld(view)
            }) else emptyArray()),
            "Taskbar settings" to {
                closeMenu()
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            },
        ))
    }

    /** The two apps currently sharing the screen, left first, if there are two. */
    private fun splitPair(): Pair<String, String>? {
        val two = onScreen.filter { it !in noRecents && apps.isLaunchable(it) }.take(2)
        if (two.size < 2) return null
        val (a, b) = two.sortedBy { onScreenLeft[it] ?: 0 }
        return a to b
    }

    override fun onAllApps(view: View) {
        closeMenu()
        // On Atrio the four squares open its own page of all apps (Job 52)
        HomeActivity.up?.takeIf { it.front && !drawer.isOpen && pairingFirst == null }?.let { it.toggleTray(); onBarTouched(); return }
        pairingFirst = null
        if (drawer.isOpen) drawer.close() else { attachDrawer(); readDrawerBackdrop(); drawer.open(view as? GlyphView) }
        onBarTouched()
    }

    /** Reads the screen the grid is about to open over, so its glass can take that colour. */
    private fun readDrawerBackdrop() {
        if (!Prefs.finish(this).adaptive) return
        runCatching {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val hb = result.hardwareBuffer
                    bg.post {
                        runCatching {
                            val full = Bitmap.wrapHardwareBuffer(hb, result.colorSpace) ?: return@runCatching
                            val soft = full.copy(Bitmap.Config.ARGB_8888, false)
                            full.recycle()
                            val tone = averageIn(soft, Rect(0, 0, soft.width, soft.height), Rect(), dp(12).coerceAtLeast(1))
                            soft.recycle()
                            if (tone != null) main.post { drawer.setBackdrop(tone.first, tone.second) }
                        }
                        hb.close()
                    }
                }
                override fun onFailure(errorCode: Int) = Unit
            })
        }
    }

    /**
     * Opens [pkg] beside the app on screen, through [SplitActivity]: Android only splits
     * the screen for a request from a full-screen app.
     */
    private fun splitWith(pkg: String) {
        closePanels()
        val label = apps.entry(pkg)?.label ?: pkg
        val target = apps.entry(pkg)?.component ?: return
        val current = onScreen.firstOrNull()
        if (current == null || current in noRecents || current == pkg) {
            EventLog.add(this, "Split: needs another app on screen to sit beside; opened $label instead")
            apps.open(pkg)
            return
        }
        // Already split: the new app replaces the other half, so nothing to hand back
        val left = if (onScreen.count { it !in noRecents } >= 2) null else apps.entry(current)?.component
        startSplit(left, target)
    }

    /** Opens a saved pair: [left] on the left half, [right] on the right. */
    /**
     * Opens a pair. One UI only builds a true split from a drag, so a tap opens the first
     * app and invites the drag that brings in the second; dragging the pair itself does
     * both in one movement (see [onAppDragStart]).
     */
    private fun openPair(left: String, right: String, from: View? = null) {
        closePanels()
        if (onScreen.firstOrNull() != left) apps.open(left)
        val key = Slot.AppPair(left, right).key
        val anchor = from?.takeIf { it.isAttachedToWindow } ?: capsules.firstNotNullOfOrNull { it.viewFor(key) }
        main.postDelayed({
            hint("Drag the pair to either half to add ${apps.entry(right)?.label ?: "the other app"}", anchor)
        }, 450)
    }

    // ---- Hints --------------------------------------------------------------------

    private var hintWindow: View? = null
    private val hideHint = Runnable { dismissHint() }

    /**
     * A short line of guidance beside the bar, pointing at [anchor], which pulses twice so
     * your eye finds it. It never takes a touch and leaves by itself.
     */
    private fun hint(text: String, anchor: View?) {
        dismissHint()
        val finish = Prefs.finish(this)
        val label = android.widget.TextView(this).apply {
            this.text = text
            textSize = 14f
            setTextColor(finish.ink)
            background = surface(this@TaskbarService, finish, 999f)
            setPadding(dp(18), dp(10), dp(18), dp(10))
            elevation = dp(6).toFloat()
            alpha = 0f
            translationY = dp(6).toFloat()
        }
        val host = shadowHost(label)
        host.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val s = screen()
        val loc = IntArray(2)
        val ax: Int; val ay: Int; val ah: Int
        if (anchor != null && anchor.isAttachedToWindow) {
            anchor.getLocationOnScreen(loc); ax = loc[0] + anchor.width / 2; ay = loc[1]; ah = anchor.height
        } else {
            ax = s.width() / 2; ay = s.height() - navInset() - dp(80); ah = 0
        }
        val x = (ax - host.measuredWidth / 2).coerceIn(0, maxOf(0, s.width() - host.measuredWidth))
        val above = ay - host.measuredHeight - dp(6)
        val y = if (above >= statusInset()) above else ay + ah + dp(6)
        val p = params(Gravity.TOP or Gravity.START, x, y).apply {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        add(host, p)
        hintWindow = host
        label.animate().alpha(1f).translationY(0f).setDuration(Curves.OPEN_MS).setInterpolator(Curves.OPEN).start()
        anchor?.let { a ->
            fun pulse(times: Int) {
                if (times == 0 || !a.isAttachedToWindow) return
                a.animate().scaleX(1.16f).scaleY(1.16f).setDuration(180).setInterpolator(Curves.OPEN).withEndAction {
                    a.animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(Curves.OPEN).withEndAction { pulse(times - 1) }.start()
                }.start()
            }
            pulse(2)
        }
        main.removeCallbacks(hideHint)
        main.postDelayed(hideHint, 3600)
    }

    private fun dismissHint() {
        main.removeCallbacks(hideHint)
        val h = hintWindow ?: return
        hintWindow = null
        h.animate().alpha(0f).setDuration(160).withEndAction { remove(h) }.start()
    }

    /**
     * Splits the screen between [first] (left or top) and [second] (right or bottom).
     *
     * One UI keeps the real controls for split screen to itself. Three routes might still
     * produce a true split; the split-screen test in settings tries each and keeps the one
     * that works. If none does, the fallback is a pop-up filling the second half, which is
     * reported honestly as a pop-up, never as a split.
     */
    private var lastSplitAt = 0L

    private fun startSplit(first: android.content.ComponentName?, second: android.content.ComponentName) {
        // One drop, one attempt: a second request while the first is underway trips both up
        val now = SystemClock.uptimeMillis()
        if (now - lastSplitAt < 2500) return
        lastSplitAt = now
        val method = if (first == null) 1 else Prefs.handover(this).coerceIn(0, POPUP_FALLBACK)
        attemptSplit(method, first, second)
        if (first == null || method == POPUP_FALLBACK) return
        judgeSplit(first.packageName, second.packageName, 2800) { ok, names ->
            if (ok) EventLog.add(this, "True split (${SPLIT_METHODS[method]}): $names")
            else EventLog.add(this, "No split (${SPLIT_METHODS[method]}; on screen: $names). Run the split-screen test in settings")
        }
    }

    /** Carries out one route. */
    private fun attemptSplit(method: Int, first: android.content.ComponentName?, second: android.content.ComponentName) {
        val s = screen()
        when (method) {
            0 -> {
                // The app on screen is docked by Samsung; the other comes into the free half
                val f = first ?: return
                if (onScreen.firstOrNull() != f.packageName) apps.open(f.packageName)
                main.postDelayed({
                    val ok = performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
                    EventLog.add(this, "Samsung split shortcut ${if (ok) "accepted" else "refused"}")
                    main.postDelayed({
                        bg.post {
                            scanWindows()
                            val names = onScreen.joinToString(" + ") { apps.entry(it)?.label ?: it }
                            main.post {
                                EventLog.add(this, "After the shortcut, on screen: $names")
                                apps.open(second.packageName)
                            }
                        }
                    }, 900)
                }, 900)
            }
            1, 2 -> runCatching {
                startActivity(SplitActivity.intent(this, first, second, if (method == 1) 1 else 0, picker = first == null))
            }.onFailure { EventLog.add(this, "Split: could not start (${it.javaClass.simpleName})") }
            else -> {
                val f = first ?: return
                if (onScreen.firstOrNull() != f.packageName) apps.open(f.packageName)
                val portrait = s.height() > s.width() * 1.15f
                val g = dp(4)
                val half = if (portrait) Rect(0, s.height() / 2 + g, s.width(), s.height() - navInset())
                else Rect(s.width() / 2 + g, statusInset(), s.width(), s.height() - navInset())
                main.postDelayed({ apps.openPopupAt(second.packageName, half) }, 500)
                EventLog.add(this, "Pop-up in the half: ${apps.entry(second.packageName)?.label} over ${apps.entry(f.packageName)?.label}")
            }
        }
    }

    /**
     * A true split, not just two apps visible: both windows are on screen, each takes a
     * real share of it, and they do not overlap (a pop-up overlaps the app beneath it).
     */
    private fun judgeSplit(a: String, b: String, after: Long, verdict: (Boolean, String) -> Unit) {
        main.postDelayed({
            bg.post {
                scanWindows()
                val seen = onScreen
                val boxes = onScreenBounds
                main.post {
                    val names = seen.joinToString(" + ") { apps.entry(it)?.label ?: it }
                    val ra = boxes[a]; val rb = boxes[b]
                    val s = screen()
                    val area = s.width().toLong() * s.height()
                    fun share(r: Rect) = r.width().toLong() * r.height() > area * 0.3
                    val overlap = if (ra != null && rb != null) Rect(ra).let { it.intersect(rb) && it.width().toLong() * it.height() > area * 0.05 } else true
                    verdict(ra != null && rb != null && share(ra) && share(rb) && !overlap, names)
                }
            }
        }, after)
    }

    /**
     * The split-screen test. With two of your recent apps, tries each route that could
     * give a true split, returning home between tries, and records a plain verdict for
     * each. The first route that works is kept; if none does, the pop-up fallback is kept
     * and the log says so.
     */
    fun runSplitTest() {
        val pick = (Prefs.tray(this) + Prefs.pinned(this) + Prefs.recents(this))
            .distinct().filter { it != packageName && it !in noRecents && apps.isLaunchable(it) }.take(2)
        if (pick.size < 2) { EventLog.add(this, "Split test: open two apps first so there are two to test with"); return }
        val (a, b) = pick
        val ca = apps.entry(a)?.component ?: return
        val cb = apps.entry(b)?.component ?: return
        EventLog.add(this, "Split test starting with ${apps.entry(a)?.label} + ${apps.entry(b)?.label}. Please don't touch the phone for about 30 seconds")
        val results = arrayOfNulls<Boolean>(3)
        fun step(m: Int) {
            if (m > 2) {
                val winner = results.indexOfFirst { it == true }
                if (winner >= 0) {
                    Prefs.setHandover(this, winner)
                    EventLog.add(this, "Split test result: ${SPLIT_METHODS[winner]} gives a true split. Using it from now on")
                } else {
                    Prefs.setHandover(this, POPUP_FALLBACK)
                    EventLog.add(this, "Split test result: One UI allowed no true split by any route. Using pop-up in the half")
                }
                performGlobalAction(GLOBAL_ACTION_HOME)
                return
            }
            // Start each try from a clean screen with the first app full screen
            performGlobalAction(GLOBAL_ACTION_HOME)
            main.postDelayed({
                apps.open(a)
                main.postDelayed({
                    EventLog.add(this, "Split test ${m + 1} of 3: ${SPLIT_METHODS[m]}")
                    attemptSplit(m, ca, cb)
                    judgeSplit(a, b, if (m == 0) 4200 else 3200) { ok, names ->
                        results[m] = ok
                        EventLog.add(this, "Split test ${m + 1}: ${if (ok) "TRUE SPLIT" else "no split"} (on screen: $names)")
                        step(m + 1)
                    }
                }, 1500)
            }, 900)
        }
        step(0)
    }

    // ---- Dragging an app out of the bar --------------------------------------------

    override fun appAt(host: BarHost, x: Float, y: Float): String? =
        capsules.getOrNull(hosts.indexOf(host))?.appAt(x, y)?.first

    override fun isHandle(host: BarHost, x: Float, y: Float): Boolean =
        capsules.getOrNull(hosts.indexOf(host))?.isHandle(x, y) == true

    override fun onAppDragStart(host: BarHost, pkg: String, x: Float, y: Float) {
        lumeQuiet(drag = true)
        dismissHint()
        focusOn(capsules.getOrNull(hosts.indexOf(host)), pkg)
        if (pkg.startsWith("pair:")) {
            // Dragging a pair: the first app opens now, the second rides the drag into a half
            val (left, right) = pkg.removePrefix("pair:").split('|').let { it[0] to it[1] }
            if (onScreen.firstOrNull() != left) apps.open(left)
            if (systemDrag(host, right)) return
            beginDrag(right, x, y)
            return
        }
        if (systemDrag(host, pkg)) return
        beginDrag(pkg, x, y)
    }

    override fun onGridDragStart(pkg: String, x: Float, y: Float) {
        val src = drawer.dragSource
        if (src != null && systemDrag(src, pkg)) { drawer.close(animated = false); focusOn(null, pkg); return }
        focusOn(null, pkg)
        beginDrag(pkg, x, y)
    }

    // ---- Bellezza Necessaria: membrane, Concentrato, Trim --------------------------------

    private var focusAnim: ValueAnimator? = null
    private var focused: String? = null
    private val unfocusLater = Runnable { unfocus() }

    /**
     * An app has been lifted out of the bar or grid. Membrane: its neighbours yield towards the
     * gap. Concentrato: everything else on the bar steps back until the drag ends.
     */
    private fun focusOn(capsule: Capsule?, pkg: String) {
        if (Prefs.membrane(this)) capsule?.yieldTo(pkg)
        if (!Prefs.concentrato(this)) return
        focused = pkg
        animateFocus(1f)
        // Android carries system drags; its end is heard by the bar's drag listener, with a backstop
        main.removeCallbacks(unfocusLater)
        main.postDelayed(unfocusLater, 9000)
    }

    private fun unfocus() {
        main.removeCallbacks(unfocusLater)
        // Whatever happened during the drag, every icon comes back exactly to rest
        main.postDelayed({ capsules.forEach { it.settleAll() } }, 360)
        if (focused == null) return
        animateFocus(0f)
    }

    private fun animateFocus(to: Float) {
        focusAnim?.cancel()
        val key = focused
        focusAnim = ValueAnimator.ofFloat(if (to > 0f) 0f else 1f, to).apply {
            duration = if (to > 0f) 200 else 320
            addUpdateListener { a -> capsules.forEach { it.purge(key, a.animatedValue as Float) } }
            doOnEnd { if (to == 0f) focused = null }
            start()
        }
    }

    /** Hears Android's own drag ending (system drags), to bring the bar back into focus. */
    private val dragEnd = View.OnDragListener { _, e ->
        when (e.action) {
            android.view.DragEvent.ACTION_DRAG_STARTED -> true
            android.view.DragEvent.ACTION_DRAG_ENDED -> { unfocus(); true }
            // Let go over the bar: nothing opens
            android.view.DragEvent.ACTION_DROP -> false
            else -> true
        }
    }

    private val restNow = Runnable { restIfTrim() }

    /** Presence: Trim. Rests every capsule as trim unless something of the bar is open. */
    private fun restIfTrim() {
        main.removeCallbacks(restNow)
        val trim = Prefs.presence(this) == Presence.TRIM || buio
        if ((!trim && moves.none { it.thin }) || inFull()) { capsules.forEach { it.setResting(false); it.setDark(false) }; return }
        if ((::drawer.isInitialized && drawer.isOpen) || menuWindow != null || focused != null || hosts.any { it.dragging }) {
            main.postDelayed(restNow, 1500); return
        }
        capsules.forEachIndexed { i, c -> c.setResting(trim || moves.getOrNull(i)?.thin == true); c.setDark(buio) }
    }

    private fun scheduleRest() {
        main.removeCallbacks(restNow)
        if (Prefs.presence(this) == Presence.TRIM || buio || moves.any { it.thin }) main.postDelayed(restNow, 3200)
    }

    override fun isResting(host: BarHost) = capsules.getOrNull(hosts.indexOf(host))?.resting == true

    override fun onWake(host: BarHost, x: Float, y: Float) {
        onCapsuleTouch(true, x, y)
        capsules.getOrNull(hosts.indexOf(host))?.let { it.setResting(false, x, y); it.setDark(false) }
        scheduleRest()
    }

    override fun onScrub(host: BarHost, x: Float, y: Float) {
        capsules.getOrNull(hosts.indexOf(host))?.magnify(x, y)
        scheduleRest()
    }

    override fun onScrubEnd(host: BarHost, x: Float, y: Float, slid: Boolean) {
        onCapsuleTouch(false, x, y)
        val capsule = capsules.getOrNull(hosts.indexOf(host)) ?: return
        capsule.unmagnify()
        if (slid) {
            // Slid along the trim and lifted on an app: open it, as a tap would
            capsule.appAt(x, y)?.let { (key, v) ->
                if (key.startsWith("pair:")) key.removePrefix("pair:").split('|').let { openPair(it[0], it[1], v) }
                else launch(key, v)
            }
        }
        scheduleRest()
    }

    /** True while Android, not the bar, is carrying a dragged app. */
    private var systemDragging = false

    /**
     * Samsung's taskbar and Google's launcher do not open a dragged app themselves: they
     * hand Android an "app" drag, and Android's own split-screen drop zones take over and
     * open a true split where you let go. This tries the same. If One UI refuses it from
     * an app that is not the launcher, the bar says so once, switches the experiment off,
     * and uses its own guide instead.
     */
    private fun systemDrag(from: View, pkg: String): Boolean {
        if (!Prefs.systemDrag(this)) return false
        val e = apps.entry(pkg) ?: return false
        val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(e.component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = android.app.PendingIntent.getActivity(this, pkg.hashCode(), launch,
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        val data = Intent()
            .putExtra("android.intent.extra.PENDING_INTENT", pi)
            .putExtra(Intent.EXTRA_USER, android.os.Process.myUserHandle())
            .putExtra(Intent.EXTRA_PACKAGE_NAME, pkg)
        val clip = android.content.ClipData(
            android.content.ClipDescription(e.label, arrayOf("application/vnd.android.activity")),
            android.content.ClipData.Item(data),
        )
        val icon = apps.icon(pkg)
        val size = dp(64)
        val shadow = object : View.DragShadowBuilder(from) {
            override fun onProvideShadowMetrics(outShadowSize: android.graphics.Point, outShadowTouchPoint: android.graphics.Point) {
                outShadowSize.set(size, size); outShadowTouchPoint.set(size / 2, size / 2)
            }
            override fun onDrawShadow(canvas: android.graphics.Canvas) {
                icon?.let { it.setBounds(0, 0, size, size); it.draw(canvas) }
            }
        }
        var flags = View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_OPAQUE
        if (android.os.Build.VERSION.SDK_INT >= 34) flags = flags or View.DRAG_FLAG_START_INTENT_SENDER_ON_UNHANDLED_DRAG
        val started = runCatching { from.startDragAndDrop(clip, shadow, null, flags) }
        val ok = started.getOrDefault(false)
        if (!ok) {
            Prefs.setSystemDrag(this, false)
            EventLog.add(this, "Android's split drop zones: refused (${started.exceptionOrNull()?.javaClass?.simpleName ?: "not started"}). Using the bar's own guide")
            return false
        }
        systemDragging = true
        closeMenu()
        // Hear how the drag ended, wherever it was dropped
        from.setOnDragListener { _, ev ->
            if (ev.action == android.view.DragEvent.ACTION_DRAG_ENDED) {
                // Hand the bar back its own listener (24 Oct 2026: clearing it left the bar deaf to
                // every later drag), and bring every icon back to rest straight away
                from.setOnDragListener(if (from is BarHost) dragEnd else null)
                systemDragging = false
                unfocus()
                val handled = ev.result
                main.postDelayed({
                    bg.post {
                        scanWindows()
                        val names = onScreen.joinToString(" + ") { apps.entry(it)?.label ?: it }
                        main.post { EventLog.add(this, "System drag ended (${if (handled) "Android opened it" else "not taken"}); on screen: $names") }
                    }
                }, 1500)
            }
            // Let go over the bar: nothing opens
            ev.action != android.view.DragEvent.ACTION_DROP
        }
        EventLog.add(this, "Android's split drop zones: drag handed over for ${e.label}")
        return true
    }
    override fun onGridDrag(x: Float, y: Float) = onAppDrag(x, y)
    override fun onGridDragEnd(x: Float, y: Float, cancelled: Boolean) = onAppDragEnd(x, y, cancelled)

    /** An app has left the bar or the grid under your finger; show where it can land. */
    private fun beginDrag(pkg: String, x: Float, y: Float) {
        closeMenu()
        main.removeCallbacks(autoHideNow)
        dragFromCurrent = onScreen.firstOrNull { it !in noRecents }
        // Letting go back over the bar cancels
        val cancel = android.graphics.RectF()
        hosts.filter { it.visibility == View.VISIBLE }.forEach { h ->
            val lp = h.layoutParams as WindowManager.LayoutParams
            val r = android.graphics.RectF(lp.x.toFloat(), lp.y.toFloat(), (lp.x + h.width).toFloat(), (lp.y + h.height).toFloat())
            if (cancel.isEmpty) cancel.set(r) else cancel.union(r)
        }
        guide.start(apps.icon(pkg), x, y, cancel)
        draggedApp = pkg
    }

    private var draggedApp: String? = null

    override fun onAppDrag(x: Float, y: Float) { if (!systemDragging) guide.move(x, y) }

    /** Left or right: split with the app on screen. Middle: a pop-up where you let go. */
    override fun onAppDragEnd(x: Float, y: Float, cancelled: Boolean) {
        lumeQuiet(drag = false)
        if (!systemDragging) unfocus()
        if (systemDragging) {
            // Android carries it from here; its drop zones decide what opens where
            systemDragging = false
            return
        }
        val pkg = draggedApp
        draggedApp = null
        val zone = if (cancelled) Drop.NONE else guide.zone
        val point = guide.dropPoint()
        guide.end()
        if (pkg == null) return
        val dragged = apps.entry(pkg)?.component ?: return
        val other = splitPair()?.let { (l, r) -> if (zone == Drop.LEFT || zone == Drop.TOP) r else l }?.takeIf { it != pkg }
            ?: dragFromCurrent?.takeIf { it != pkg }
        val otherComp = other?.let { apps.entry(it)?.component }
        when (zone) {
            // Left or top: the dragged app comes first. Right or bottom: second.
            Drop.LEFT, Drop.TOP -> if (otherComp != null) startSplit(dragged, otherComp) else startSplit(null, dragged)
            Drop.RIGHT, Drop.BOTTOM -> if (otherComp != null) startSplit(otherComp, dragged) else startSplit(null, dragged)
            Drop.POPUP -> {
                val (px, py) = point ?: (screen().exactCenterX() to screen().exactCenterY())
                apps.openPopup(pkg, screen(), px.toInt(), py.toInt())
            }
            Drop.NONE -> Unit
        }
        if (Prefs.autoHide(this) && revealed) scheduleAutoHide()
    }

    override fun onPair(left: String, right: String, view: View) = openPair(left, right, view)

    override fun onPairHeld(left: String, right: String, view: View) {
        closePanels()
        val name = "${apps.entry(left)?.label} + ${apps.entry(right)?.label}"
        showMenu(name, listOf(
            "Open pair" to { openPair(left, right) },
            "Swap sides" to { closeMenu(); Prefs.removePair(this, left, right); Prefs.addPair(this, right, left) },
        ), view, after = listOf("Remove pair" to {
            closeMenu()
            val at = Prefs.pairs(this).indexOf(left to right); val half = halfOf(Slot.AppPair(left, right).key)
            Prefs.removePair(this, left, right)
            offerUndo(listOf(left, right), "Pair removed", "Pair is back", half) { Prefs.restorePair(this, left, right, at) }
        }))
    }

    /** A tap in the grid opens the app, or completes a pair when one is being made. */
    private fun fromGrid(pkg: String, view: View) {
        val first = pairingFirst
        pairingFirst = null
        if (first == null) { launch(pkg, view); return }
        if (first == pkg) { closePanels(); return }
        Prefs.addPair(this, first, pkg)
        EventLog.add(this, "Pair saved: ${apps.entry(first)?.label} + ${apps.entry(pkg)?.label}")
        openPair(first, pkg)
    }

    /**
     * Opens [pkg] as a pop-up and then checks what One UI actually did. Asking for a window mode
     * is a request, not a guarantee: an app that refuses resizing, or One UI declining the mode,
     * opens it full screen instead. The check reads the app's real window after it settles and,
     * if it covers the screen, says so plainly in the log and offers the reliable route.
     */
    private fun openPopupChecked(pkg: String) {
        val screen = liveBounds()
        if (!apps.openPopup(pkg, screen)) { hint("${apps.entry(pkg)?.label ?: "This app"} couldn't open as a pop-up", null); return }
        main.postDelayed({
            val win = runCatching { windows }.getOrDefault(emptyList()).firstOrNull { w ->
                w.type == AccessibilityWindowInfo.TYPE_APPLICATION && runCatching { w.root?.packageName?.toString() }.getOrNull() == pkg
            } ?: return@postDelayed
            val r = Rect().also { win.getBoundsInScreen(it) }
            val label = apps.entry(pkg)?.label ?: pkg
            val full = r.width() >= screen.width() * 0.95f && r.height() >= screen.height() * 0.9f
            EventLog.add(this, "Pop-up $label: landed ${r.width()}x${r.height()}${if (full) ", full screen (One UI declined)" else ""}")
            if (full) hint("$label won't open as a pop-up. Drag it from the bar to the centre instead", null)
        }, 900)
    }

    // ---- Open above the bar (Job 29, 31 Dec 2026): a trial ------------------------------------------
    // Only Android's own bar may keep a strip of the screen for itself, so ours lies over apps. Here the app
    // gives way: a window that stops just short of the bar. One UI has the last word on where it lands, so
    // that is read back and written in the log, for the trial to be judged by.

    /** The app last opened this way. While its window stays clear of the bar, the bar stays in full. */
    @Volatile private var abovePkg: String? = null
    private var wasBeside = false

    /** The bar's glass at its own place, as it will stand, laid out yet or not. */
    private fun glass(): List<CortesiaRules.Box> = hosts.mapIndexed { i, h ->
        val (x, y) = ownSeat(i, h); val (w, ht) = hostSize(h); val pad = dp(10)
        CortesiaRules.Box(x + pad, y + pad, x + w - pad, y + ht - pad)
    }

    private fun aboveSeat(): AboveRules.Seat? {
        val s = liveBounds()
        if (hosts.isEmpty()) return null
        return AboveRules.seat(CortesiaRules.Box(0, statusInset(), s.width(), s.height() - navInset()), glass(), dp(6))
    }

    private fun besideApp(): Boolean {
        val pkg = abovePkg ?: return false
        if (onScreen.firstOrNull() != pkg || hosts.isEmpty()) return false
        val b = onScreenBounds[pkg] ?: return false
        return AboveRules.clear(CortesiaRules.Box(b.left, b.top, b.right, b.bottom), glass())
    }

    private fun openAbove(pkg: String) {
        closePanels()
        val label = apps.entry(pkg)?.label ?: pkg
        val seat = aboveSeat()
        if (seat == null) { hint("Move the bar nearer an edge first, to make room for $label", null); return }
        // Home first: what shows beneath the bar is then the home screen, not a strip of the last app
        val fromHome = atHome(onScreen.firstOrNull())
        if (!fromHome) performGlobalAction(GLOBAL_ACTION_HOME)
        main.postDelayed({
            abovePkg = pkg; markUsed()
            val b = seat.box
            if (!apps.openPopupAt(pkg, Rect(b.l, b.t, b.r, b.b))) {
                abovePkg = null
                EventLog.add(this, "Above the bar: $label couldn't be opened")
                hint("$label couldn't open beside the bar", null)
            } else main.postDelayed({ checkAbove(pkg, label, b) }, ABOVE_LOOK_MS)
        }, if (fromHome) 0L else ABOVE_HOME_MS)
    }

    /**
     * Where it really landed. A window mode is a request: One UI, or the app, may open it full screen all the same.
     * Before Android 16 an app already open becomes a window but keeps a size of Android's own choosing, however
     * often it is asked; later ones lay it out afresh. Asked once more all the same, in case it was still arriving.
     */
    private fun checkAbove(pkg: String, label: String, asked: CortesiaRules.Box, look: Int = 1, again: Boolean = false) { bg.post {
        val win = runCatching { windows }.getOrDefault(emptyList()).firstOrNull { w ->
            w.type == AccessibilityWindowInfo.TYPE_APPLICATION && runCatching { w.root?.packageName?.toString() }.getOrNull() == pkg
        }
        val r = Rect().also { win?.getBoundsInScreen(it) }
        main.post {
            if (abovePkg != pkg) return@post
            val landed = win != null && AboveRules.near(CortesiaRules.Box(r.left, r.top, r.right, r.bottom), asked, dp(12))
            if (!landed && look < (if (win == null) ABOVE_LOOKS * 2 else ABOVE_LOOKS)) {
                if (win != null && !again) apps.openPopupAt(pkg, Rect(asked.l, asked.t, asked.r, asked.b))
                main.postDelayed({ checkAbove(pkg, label, asked, look + 1, again || win != null) }, ABOVE_LOOK_MS)
                return@post
            }
            val want = "${asked.l},${asked.t} to ${asked.r},${asked.b}"
            if (win == null) { EventLog.add(this, "Above the bar: $label asked for $want, not seen"); return@post }
            val clear = AboveRules.clear(CortesiaRules.Box(r.left, r.top, r.right, r.bottom), glass())
            EventLog.add(this, "Above the bar: $label asked for $want${if (again) " twice" else ""}, landed ${r.left},${r.top} to ${r.right},${r.bottom}${if (clear) ", clear of the bar" else ", under the bar"}")
            if (!clear) hint("$label opened under the bar all the same", null)
            scheduleScan()
        }
    } }

    private fun openMenu(pkg: String, anchor: View) {
        val label = apps.entry(pkg)?.label ?: pkg
        val pinned = Prefs.pinned(this)
        val isPinned = pkg in pinned
        val rows = buildList<Pair<String, () -> Unit>> {
            add("Open in split screen" to {
                closeMenu()
                // A true split only comes from a drag, so show where to drag from
                val inGrid = drawer.isOpen
                val label = apps.entry(pkg)?.label ?: "this app"
                hint(
                    if (inGrid) "Hold $label, then drag it to either half" else "Drag $label out of the bar to either half",
                    if (inGrid) anchor else capsules.firstNotNullOfOrNull { it.viewFor(pkg) } ?: anchor,
                )
            })
            add("Open as pop-up" to { closePanels(); openPopupChecked(pkg) })
            // In the words of where the bar is: above it, below it or beside it
            add((aboveSeat()?.side ?: AboveRules.Side.ABOVE).words to { openAbove(pkg) })
            add("Pair with another app" to {
                closeMenu()
                pairingFirst = pkg
                drawer.open(null, "Pair ${apps.entry(pkg)?.label ?: "this app"} with…")
            })
            if (!isPinned) add("Pin to taskbar" to {
                closeMenu()
                Prefs.togglePin(this@TaskbarService, pkg)
                Prefs.trayRemove(this@TaskbarService, pkg)
            })
            if (isPinned && pinned.indexOf(pkg) > 0) add("Move left" to { closeMenu(); Prefs.movePin(this@TaskbarService, pkg, -1) })
            if (isPinned && pinned.indexOf(pkg) < pinned.lastIndex) add("Move right" to { closeMenu(); Prefs.movePin(this@TaskbarService, pkg, 1) })
        }
        // What takes the app off the bar stands apart, below a line, and can be undone (Job 30)
        val off = buildList<Pair<String, () -> Unit>> {
            if (isPinned) add("Unpin from taskbar" to {
                closeMenu()
                val at = Prefs.pinned(this@TaskbarService).indexOf(pkg); val half = halfOf(pkg)
                if (at >= 0) Prefs.togglePin(this@TaskbarService, pkg)
                offerUndo(listOf(pkg), "$label unpinned", "$label is back", half) { Prefs.restorePin(this@TaskbarService, pkg, at) }
            }) else if (pkg in Prefs.tray(this@TaskbarService)) add("Remove from recents" to {
                closeMenu()
                val at = Prefs.recents(this@TaskbarService).indexOf(pkg); val half = halfOf(pkg)
                val seats = Prefs.tray(this@TaskbarService)
                if (onScreen.firstOrNull() == pkg) letGo = pkg
                Prefs.forgetRecent(this@TaskbarService, pkg)
                offerUndo(listOf(pkg), "$label removed", "$label is back", half) { letGo = null; Prefs.restoreRecent(this@TaskbarService, pkg, at, seats) }
            })
        }
        showMenu(label, rows, anchor, after = off)
    }

    private fun showMenu(title: String, rows: List<Pair<CharSequence, () -> Unit>>, anchor: View,
                         choice: MenuChoice? = null, after: List<Pair<CharSequence, () -> Unit>> = emptyList()) {
        closeMenu()
        val menu = ActionMenu(this, Prefs.finish(this), title, rows, choice, after)
        val host = outsideCloses(shadowHost(menu)) { closeMenu() }
        host.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val loc = IntArray(2).also { anchor.getLocationOnScreen(it) }
        val screen = screen()
        val x = (loc[0] + anchor.width / 2 - host.measuredWidth / 2).coerceIn(0, maxOf(0, screen.width() - host.measuredWidth))
        // Above the icon when there is room, otherwise below it (a bar docked at the top)
        val above = loc[1] - host.measuredHeight - dp(4)
        val y = if (above >= statusInset()) above else loc[1] + anchor.height + dp(4)
        add(host, params(Gravity.TOP or Gravity.START, x, y, watchOutside = true))
        menuWindow = host
    }

    private fun closeMenu() { remove(menuWindow); menuWindow = null }

    private fun menuStand(): String {
        fun box(v: View): String { val l = IntArray(2); v.getLocationOnScreen(l); return "[${l[0]},${l[1]},${l[0] + v.width},${l[1] + v.height}]" }
        val rows = mutableListOf<String>()
        fun walk(v: View) { when {
            v is android.widget.TextView -> rows += "[\"${v.text}\",${box(v)}]"
            v is android.view.ViewGroup -> for (i in 0 until v.childCount) walk(v.getChildAt(i))
            v.height in 1..dp(2) -> rows += "[\"-\",${box(v)}]"
        } }
        menuWindow?.let(::walk)
        return "{\"rows\":[${rows.joinToString(",")}],\"undo\":${undoPlaque?.let { "[\"${it.contentDescription}\",${box(it)}]" } ?: "null"}," +
            "\"icons\":{${(Prefs.pinned(this) + Prefs.pairs(this).map { Slot.AppPair(it.first, it.second).key } + Prefs.tray(this)).distinct()
                .mapNotNull { k -> capsules.firstNotNullOfOrNull { it.viewFor(k) }?.let { v -> "\"$k\":${box(v)}" } }.joinToString(",")}}," +
            "\"pinned\":[${Prefs.pinned(this).joinToString(",") { "\"$it\"" }}],\"pairs\":[${Prefs.pairs(this).joinToString(",") { "\"${it.first}|${it.second}\"" }}],\"tray\":[${Prefs.tray(this).joinToString(",") { "\"$it\"" }}]}"
    }

    /** Loads apps and icons in the background so the grid is complete before the first tap. */
    private fun warmApps(rebuildList: Boolean) {
        bg.post {
            if (rebuildList) apps.forget()
            apps.preload()
            val summary = apps.iconSummary()
            main.post {
                drawer.refreshApps()
                HomeActivity.up?.packagesChanged()
                if (summary != lastIconSummary) {
                    // A pack arrived or left: redraw the bar with the new icons
                    if (lastIconSummary != null) { layoutKey = ""; main.removeCallbacks(applyNow); main.post(applyNow) }
                    lastIconSummary = summary
                    EventLog.add(this, "Icons: $summary")
                }
            }
        }
    }

    /**
     * Attaches the grid's windows beside wherever the grid button's capsule sits, opening
     * towards the most room: above or below a lying bar, left or right of a standing one.
     * The panel lines up with the button along the bar, kept clear of the screen's edges.
     */
    private fun attachDrawer() {
        if (!::drawer.isInitialized) return
        // The bar first, by the same reading of the screen (27 Dec 2026): as it turns, Android can keep room at the foot
        // for a taskbar of its own and then give it back. The bar kept the first reading and the grid took the
        // second, so one lay over the other and a touch on the search field opened the app above it
        hosts.indices.forEach { i -> if (i !in settling && (hosts[i] as? BarHost)?.dragging != true) place(i) }
        val s = screen()
        val spot = spotFor(Prefs.shape(this), 0)
        val host = hosts.firstOrNull()
        val (bw, bh) = host?.let { hostSize(it) } ?: (dp(Prefs.iconDp(this) + 42) to dp(Prefs.iconDp(this) + 42))
        // Where the bar stands, a step aside included (Cortesia)
        val aside = moves.firstOrNull()?.along ?: 0
        val cx = spot.fx * s.width() + (if (spot.vertical) 0 else aside)
        // Called back over a keyboard the bar sits on the keys, not on its own spot: the grid goes by where it is
        val raised = if (keyboardOverride && keyboardTop != null) (host?.layoutParams as? WindowManager.LayoutParams)?.y else null
        val cy = raised?.let { it + bh / 2f } ?: (spot.fy * s.height() + (if (spot.vertical) aside else 0))
        val bar = android.graphics.RectF(cx - bw / 2f, cy - bh / 2f, cx + bw / 2f, cy + bh / 2f)
        val gap = dp(2).toFloat()   // the capsule's window already carries ~10 dp of clear space
        val margin = dp(12)
        val top = statusInset() + margin
        val bottom = s.height() - navInset() - margin
        val roomAbove = bar.top - gap - top
        val roomBelow = bottom - (bar.bottom + gap)
        val roomLeft = bar.left - gap - margin
        val roomRight = s.width() - margin - (bar.right + gap)
        val side = if (spot.vertical) {
            if (roomRight >= roomLeft) AppDrawer.Side.LEFT else AppDrawer.Side.RIGHT
        } else {
            if (roomAbove >= roomBelow) AppDrawer.Side.BOTTOM else AppDrawer.Side.TOP
        }
        val free = when (side) {
            AppDrawer.Side.BOTTOM, AppDrawer.Side.TOP -> {
                val w = minOf((s.width() * 0.8f).toInt(), dp(760))
                val room = if (side == AppDrawer.Side.BOTTOM) roomAbove else roomBelow
                // The search field's own height comes on top, so the grid shows the rows it always has
                val h = minOf((s.height() * 0.6f).toInt() + dp(SearchField.HEIGHT_DP + 22), room.toInt()).coerceAtLeast(dp(240))
                val l = (cx - w / 2f).toInt().coerceIn(margin, (s.width() - w - margin).coerceAtLeast(margin))
                val t = if (side == AppDrawer.Side.BOTTOM) (bar.top - gap - h).toInt() else (bar.bottom + gap).toInt()
                Rect(l, t, l + w, t + h)
            }
            else -> {
                val room = if (side == AppDrawer.Side.LEFT) roomRight else roomLeft
                val w = minOf(room.toInt(), dp(760), (s.width() * 0.8f).toInt()).coerceAtLeast(dp(300))
                val h = minOf((s.height() * 0.78f).toInt(), bottom - top).coerceAtLeast(dp(240))
                val t = (cy - h / 2f).toInt().coerceIn(top, (bottom - h).coerceAtLeast(top))
                val l = if (side == AppDrawer.Side.LEFT) (bar.right + gap).toInt() else (bar.left - gap - w).toInt()
                Rect(l, t, l + w, t + h)
            }
        }
        // Flush with the bar (25 Oct 2026): the grid's edges meet the capsule's ends, widened
        // evenly about the bar only when the bar is too short to hold a useful grid
        val lat = capsules.firstOrNull()?.lattice()
        val rect = if (lat == null) free else when (side) {
            AppDrawer.Side.BOTTOM, AppDrawer.Side.TOP -> {
                val minW = dp(460); val maxW = s.width() - 2 * margin
                var l = lat.bar.left; var r = lat.bar.right
                // Wide enough that the grid's outer columns stand under the bar's first and last icons
                lat.columns(dp(84).toFloat())?.let { (_, first, spacing) ->
                    l = minOf(l, (first - spacing / 2f).toInt()); r = maxOf(r, (lat.last + spacing / 2f).toInt())
                }
                if (r - l < minW) { val c = (l + r) / 2; l = c - minW / 2; r = c + minW / 2 }
                if (r - l > maxW) { l = margin; r = s.width() - margin }
                if (l < margin) { r += margin - l; l = margin }
                if (r > s.width() - margin) { l -= r - (s.width() - margin); r = s.width() - margin }
                Rect(l, free.top, r, free.bottom)
            }
            else -> {
                val minH = dp(380 + SearchField.HEIGHT_DP + 22)
                var t = lat.bar.top; var b = lat.bar.bottom
                if (b - t < minH) { val c = (t + b) / 2; t = c - minH / 2; b = c + minH / 2 }
                if (t < top) { b += top - t; t = top }
                if (b > bottom) { t -= b - bottom; b = bottom }
                Rect(free.left, t.coerceAtLeast(top), free.right, b)
            }
        }
        val rebuilt = drawer.attach(Prefs.finish(this), rect, side, lat, roof = top)
        // The pour sits above the grid, so an app opened from the grid swells over it, and
        // under the bar, which is lifted back above both
        if (rebuilt) {
            pour.detach()
            pour.ensure()
            hosts.forEach { h ->
                val lp = h.layoutParams as? WindowManager.LayoutParams ?: return@forEach
                runCatching { wm.removeViewImmediate(h); wm.addView(h, lp) }
                // A new window under it: what was said to the old one went with it
                if (h in gaveTouches) h.post { giveTouches(hosts.indexOf(h), again = true) }
            }
        } else pour.ensure()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun outsideCloses(v: View, close: () -> Unit): View = v.apply {
        setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_OUTSIDE) close()
            false
        }
    }

    companion object {
        /** How long a change of screen shape or insets must hold before the bar moves for it. */
        const val SETTLE_MS = 320L
        /** Stallo's offer waits for the bar to land (its settle takes 240ms) before it appears beside it. */
        const val OFFER_AFTER_MS = 280L
        /** Open above the bar: the home screen given time to arrive, and the window to land before it is read. */
        private const val ABOVE_HOME_MS = 420L
        private const val ABOVE_LOOK_MS = 900L
        private const val ABOVE_LOOKS = 4
        /** How long after the last scroll a receded bar waits before returning. */
        const val RECEDE_HOLD_MS = 700L
        /** How long the cover has to itself after a fold, before Isola comes to it. */
        const val COVER_SETTLE_MS = 700L
        /** While the bar is hidden on the unfolded, unlocked main screen, how often it looks again. */
        const val WATCH_MS = 350L
        const val KEYBOARD_LOOKS = 4
        const val KEYBOARD_LOOK_MS = 280L
        /** While the bar stands aside for a keyboard, how often it makes sure the keyboard is still there. */
        const val KEYBOARD_WATCH_MS = 1000L
        const val KEYBOARD_DOUBTS = 10
        /** Below this the phone is as good as shut, and the bar leaves. */
        const val SHUT_DEG = 30f

        /** Spiegato: when the phone was folded, kept in case the bar is restarted meanwhile. */
        const val FOLDED_SINCE = "folded_since"
        /** From the open, unlocked main screen to telling Nodo, so its knot arrives on a settled screen. */
        const val UNFOLDED_AFTER_MS = 900L
        /** Above it, even a fast close is a change of posture, not a close. */
        const val CLOSING_BELOW_DEG = 120f
        const val CLOSING_RATE_DEG_S = 160f
        /** However Recede is set, a newly arrived app's own opening scrolls never send the bar back. */
        const val RECEDE_SETTLE_MS = 1500L
        /** The bar's entrance after an unfold: long and gentle. */
        const val ENTRANCE_MS = 560L
        /** Dittico: an unfold faster than this (the Kit's fast fold) offers nothing. */
        const val FAST_OPEN_DEG_S = 320f
        /** Dittico: how long after the entrance to read what is on screen. */
        const val DITTICO_AFTER_MS = 450L
        /** Dittico: how long the partner waits. Longer than the Kit's 3.2 s recede, which Mechack
         *  found too brief on the Fold (18 Nov): the eye is still settling on the opened screen. */
        const val DITTICO_WAIT_MS = 6000L
        /** Show on unfold, full bar: how long the bar stays once its entrance is over. */
        const val UNFOLD_HOLD_MS = 3000L
        /** How long the status bar must stay hidden before the bar carries the time. */
        const val STATUS_HOLD_MS = 600L
        /** Buio in sala: a video must hold full screen and playing this long before the lights go down. */
        const val BUIO_HOLD_MS = 1200L
        /** Buio in sala: the collapsed tab dims with the trim, still findable. */
        const val TAB_DARK = 0.35f
        /** Longest the bar waits for Fold Motion to say its reveal is over. */
        const val COVER_FAILSAFE_MS = 2200L
        /** Cortesia: how long the app must hold still before it is looked at, and after a scroll. */
        const val LOOK_AFTER_MS = 260L
        const val LOOK_SCROLLED_MS = 420L
        /** An app that never holds still is looked at anyway after this. */
        const val LOOK_AT_LATEST_MS = 900L
        /** Between looks: short after a change, stretching to the longer while each finds the same. */
        const val LOOK_GAP_MS = 400L
        const val LOOK_GAP_MOST_MS = 2500L
        /** The way must stay clear this long before the bar goes home, so a button that hides on a scroll never has it swaying. */
        const val HOME_AFTER_MS = 900L
        /** The bar never moves this soon after a touch on it: the next tap is already on its way. */
        const val HAND_NEAR_MS = 1300L
        const val STROLL_MS = 360L
        /** While it stands aside, how often it makes sure the app is still there. */
        const val ASIDE_WATCH_MS = 900L
        /** Scans in a row that can't read what is in front before a step aside is given up. */
        const val UNSURE_MOST = 2
        /** After the home screen has said it is there, the longest the app remembered as in front is doubted: Android's list can run seconds behind. */
        const val HOME_SAID_MS = 6000L

        @Volatile var running = false
        @Volatile var instance: TaskbarService? = null
        private const val SAMPLE_EVERY_MS = 2000L
        val SPLIT_METHODS = listOf("Samsung split shortcut", "fresh window", "relaunch", "pop-up in the half")
        const val POPUP_FALLBACK = 3
    }
}
