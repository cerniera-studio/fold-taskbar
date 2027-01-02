package com.fergusonconsultancy.foldtaskbar

import com.cerniera.kit.*
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Fold Taskbar's settings, rebuilt to Bellezza Necessaria (23 Oct 2026). Setup appears only
 * while the taskbar is off. Then how the bar rests and looks, how apps arrive, how it behaves,
 * with how to use it, folded, right under the title, with the design notes inside it.
 */
class MainActivity : Activity() {

    private lateinit var screen: Screen
    private lateinit var setupNote: android.widget.TextView
    private lateinit var setup: LinearLayout
    private lateinit var iconsRow: Row
    private lateinit var accessRow: Row
    private lateinit var accessEnd: TextView
    private lateinit var batteryOptions: View
    private lateinit var spiaRows: List<View>
    private lateinit var peopleRow: Row
    private lateinit var workRow: Row
    private lateinit var arrivingRow: Row
    private lateinit var riservaSection: View
    private lateinit var fluidoCard: View
    private lateinit var fluidoRows: List<View>
    private lateinit var calendarEnd: TextView
    private lateinit var rainRow: Row
    private lateinit var listenEnd: TextView
    private lateinit var sensoFold: Fold
    private lateinit var presenceDetail: TextView
    private lateinit var presencePicker: Segmented
    private lateinit var recedeOptions: LinearLayout
    private lateinit var hideOptions: LinearLayout
    private lateinit var unfoldOptions: LinearLayout
    /** Stallo (21 Dec 2026): the apps that keep their own place. */
    private lateinit var stalloCard: Card
    private lateinit var unfoldDetail: TextView

    /** A slider of whole numbers with the line explaining it, as one row of a card. */
    private fun tuned(label: String, min: Int, max: Int, value: Int, designed: Int, save: (android.content.Context, Int) -> Unit,
                      note: String, format: (Int) -> String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(Slider(this@MainActivity, label, min.toFloat(), max.toFloat(), value.toFloat(), designed.toFloat(), step = 1f, format = { format(kotlin.math.round(it).toInt()) }) {
            save(this@MainActivity, kotlin.math.round(it).toInt())
        })
        addView(text(note, 13f, Kit.MUTED).apply { setPadding(px(18), 0, px(18), px(14)) })
    }
    private lateinit var logText: TextView
    private lateinit var buioRow: Row
    private lateinit var cucituraRow: Row
    private lateinit var isolaRow: Row
    private lateinit var versionText: TextView
    private lateinit var homeRow: Row
    private lateinit var homeEnd: TextView
    private lateinit var backRow: Row

    /** Offered to Android only now, and then Android asks him. It looks up its home apps a moment after one is added. */
    private fun tryAtrio() {
        if (HomeStore.isHome(this)) { startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return }
        HomeStore.starting(this, 0); HomeStore.offer(this, true); EventLog.add(this, "Atrio offered to Android as a home app")
        screen.root.postDelayed({
            val roles = getSystemService(android.app.role.RoleManager::class.java)
            runCatching { startActivityForResult(roles.createRequestRoleIntent(android.app.role.RoleManager.ROLE_HOME), HOME_REQUEST) }
                .onFailure { runCatching { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) } }
        }, 600)
    }
    private fun lookAtAtrio() {
        HomeStore.starting(this, 0); HomeStore.offer(this, true)
        screen.root.postDelayed({ runCatching { startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }, 400)
    }
    private fun paintHome() { if (!::homeRow.isInitialized) return
        val on = HomeStore.isHome(this)
        homeRow.subView.text = if (on) "It is your home screen now. Hold any empty part of it for its own menu"
            else "A home screen made of the family: your widgets with one large place, your icons, all apps in categories, and this bar beneath. Android asks before it changes anything, and Smart Launcher stays installed"
        homeRow.subView.visibility = View.VISIBLE
        homeEnd.text = if (on) "Go to it  ›" else "Try it  ›"; backRow.visibility = if (on) View.VISIBLE else View.GONE
    }
    @Deprecated("Deprecated in Java") override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request == HOME_REQUEST) { paintHome(); EventLog.add(this, "Atrio as the home app: ${if (HomeStore.isHome(this)) "yes" else "not chosen"}"); TaskbarService.instance?.homeMoved()
            if (HomeStore.isHome(this)) startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** Tests: show Dittico's leaf over whatever was in front (the emulator cannot fold). */
    private fun previewDittico(i: Intent?): Boolean {
        if (i?.getStringExtra("open") != "dittico") return false
        android.util.Log.i("Dittico", "preview asked; service ${if (TaskbarService.instance == null) "not running" else "running"}")
        TaskbarService.instance?.previewDittico()
        finish(); overridePendingTransition(0, 0)
        return true
    }


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Stallo.front = null
        Crash.install(this, "Fold Taskbar")
        if (Crash.show(this, "Fold Taskbar")) return
        // Tests: show Dittico's leaf over whatever was in front (the emulator cannot fold)
        if (previewDittico(intent)) return
        // Tests: "lume=on" switches Lume on, as the Fluido switch would (it is off by default)
        intent?.getStringExtra("lume")?.let { Prefs.setFluido(this, it == "on") }
        // Tests: "music=off" takes now playing off the bar, so Lume may offer listening (26 Nov 2026)
        intent?.getStringExtra("music")?.let { Prefs.setLiveMusic(this, it == "on") }
        // Tests: "cortesia=off" leaves the bar over an app's buttons (28 Dec 2026)
        intent?.getStringExtra("cortesia")?.let { Prefs.setCortesia(this, it == "on") }
        // Tests: "spia=preview" lights one lamp of each kind (debug builds only), "spia=off" puts them out
        intent?.getStringExtra("spia")?.let { Spia.preview(this, it == "preview") }
        // Tests, debug builds only (4 Dec 2026): "shape=CAPSULE" or "PAIR", and "pinned=a,b,c" for the studio site's pictures
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            intent?.getStringExtra("shape")?.let { n -> Shape.entries.find { it.name == n }?.let { Prefs.setShape(this, it) } }
            intent?.getStringExtra("presence")?.let { n -> Presence.entries.find { it.name == n }?.let { Prefs.setPresence(this, it) } }
            intent?.getStringExtra("pairs")?.let { v -> Prefs.pairs(this).forEach { Prefs.removePair(this, it.first, it.second) }
                v.split(',').map { it.split('|') }.filter { it.size == 2 }.forEach { Prefs.addPair(this, it[0], it[1]) } }
            // Atrio (Job 52): offered to Android without the asking, which the emulator's shell then answers itself
            if (intent?.getStringExtra("atrio") == "offer") { HomeStore.starting(this, 0); HomeStore.offer(this, true) }
            intent?.getStringExtra("pinned")?.let { Prefs.setPinnedForTest(this, it.split(',').filter { p -> p.isNotBlank() }) }
        }
        window.statusBarColor = Kit.GROUND
        window.navigationBarColor = Kit.GROUND
        screen = Screen(this, "Fold Taskbar", "Galaxy Z Fold 8 Ultra", lead = Tier.LOOK)

        // ---- Setup, only while the taskbar is off
        setup = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val steps = Card(this)
        steps.row(Row(this, "1  Turn on Fold Taskbar", "Accessibility settings, Installed apps, Fold Taskbar", endValue("Open  ›", Kit.CHAMPAGNE)) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        steps.row(Row(this, "2  If it says restricted", "App info, the menu in the corner, Allow restricted settings. Then step 1 again.", endValue("Open  ›", Kit.CHAMPAGNE)) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        })
        screen.order.at("Switch it on", Tier.ACCESS)
        setup.addView(eyebrow("Switch it on"))
        setupNote = text("", 13.5f, Kit.MUTED).apply { setPadding(px(4), 0, 0, px(10)) }
        setup.addView(setupNote)
        setup.addView(steps)
        screen.add(setup)

        // ---- The guide, up front (30 Nov 2026): it was the last thing on the page, below the
        // diagnostics, so the bar's gestures were never found. Now a single folded row under the
        // title, before Look. It has no heading of its own, so it adds no length and keeps the
        // settings order (Look still leads every section).
        // 30 Nov 2026, later: the design notes and the bar's own notes from the doctrine card join the
        // guide, after its basics, in this one row. The doctrine itself now lives on the site only.
        screen.add(notesCard("Using the bar", "Taps, drags, handles, docking, and how it behaves", GUIDE + DESIGN_NOTES + DOCTRINE_NOTES), px(4))

        // ---- Look leads (30 Nov 2026): how the bar looks and moves is what most people come to change
        screen.section("Look", Tier.LOOK)
        screen.add(labelled("Shape", Segmented(this, Shape.entries.map { it.label }, Shape.entries.indexOf(Prefs.shape(this))) {
            Prefs.setShape(this, Shape.entries[it])
        }))
        screen.add(labelled("Profile", Segmented(this, Profile.entries.map { it.label }, Profile.entries.indexOf(Prefs.profile(this))) {
            Prefs.setProfile(this, Profile.entries[it])
        }), px(18))
        screen.add(finishPicker(), px(18))
        val sizes = Prefs.ICON_SIZES
        screen.add(labelled("Icon size", Segmented(this, listOf("Small", "Medium", "Large").take(sizes.size), sizes.indexOf(Prefs.iconDp(this)).coerceAtLeast(0)) {
            Prefs.setIconDp(this, sizes[it])
        }), px(18))
        val counts = Prefs.RECENT_COUNTS
        screen.add(labelled("Recent apps", Segmented(this, counts.map { "$it" }, counts.indexOf(Prefs.recentCount(this)).coerceAtLeast(0)) {
            Prefs.setRecentCount(this, counts[it])
        }), px(18))
        iconsRow = Row(this, "Icons", "", endValue("Change  ›", Kit.CHAMPAGNE)) {
            val options = listOf<String?>(null) + IconPack.installed(this).map { it.first }
            val now = options.indexOf(Prefs.iconPack(this)).coerceAtLeast(0)
            Prefs.setIconPack(this, options[(now + 1) % options.size])
            refresh()
        }
        screen.add(Card(this).apply { row(iconsRow) }, px(18))

        // ---- Motion
        screen.section("App switching", Tier.LOOK)
        val motions = Motion.entries
        screen.add(ChoiceList(this, motions.map { m ->
            val name = m.label.substringBefore(":")
            val detail = m.label.substringAfter(": ", "").replaceFirstChar { it.uppercase() }.ifBlank { "Android's own animation" }
            Triple(name, detail, motionSwatch(m))
        }, motions.indexOf(Prefs.motion(this))) { Prefs.setMotion(this, motions[it]); refresh() })


        // ---- Atrio (Job 52, 2 Jan 2027): the home screen, a trial. Android itself asks before any app becomes the home
        screen.section("Home screen", Tier.APP)
        homeEnd = endValue("", Kit.CHAMPAGNE)
        homeRow = Row(this, "Atrio, a trial", "", homeEnd) { tryAtrio() }
        backRow = Row(this, "Go back to your usual home screen", "Opens Android's list of home apps. Choose Smart Launcher there and everything is as it was", endValue("Open  ›", Kit.CHAMPAGNE)) {
            runCatching { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
        }
        screen.add(Card(this).apply {
            row(homeRow)
            row(Row(this@MainActivity, "Look without switching", "Opens Atrio once. Your home gesture still goes to the home app you have", endValue("Look  ›", Kit.CHAMPAGNE)) { lookAtAtrio() })
            row(backRow)
        })

        // ---- How the bar rests. One choice for apps, the same words as the bar's own menu
        // (1 Nov 2026), then the home screen's exception beneath it
        screen.section("Showing the bar", Tier.APP)
        screen.add(text("In apps", 14f, Kit.MUTED, 450).apply { setPadding(px(4), 0, 0, px(8)) })
        val presences = Presence.entries
        presenceDetail = text("", 13.5f, Kit.MUTED).apply { tag = SECONDARY; setPadding(px(4), px(10), 0, 0) }
        presencePicker = Segmented(this, presences.map { it.label }, presences.indexOf(Prefs.presence(this))) {
            Prefs.setPresence(this, presences[it]); paintPresence()
        }
        screen.add(presencePicker)
        screen.add(presenceDetail)
        // Show on unfold (2 Nov 2026), for the two presences that take the bar out of full view.
        // The bar's own menu offers the same choice in the same words
        unfoldOptions = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val all = UnfoldShow.entries
            addView(labelled("Show on unfold", Segmented(this@MainActivity, all.map { it.label }, all.indexOf(Prefs.unfoldShow(this@MainActivity))) {
                Prefs.setUnfoldShow(this@MainActivity, all[it]); paintPresence()
            }), LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(18) })
            unfoldDetail = text("", 13.5f, Kit.MUTED).apply { tag = SECONDARY; setPadding(px(4), px(10), 0, 0) }
            addView(unfoldDetail)
        }
        screen.add(unfoldOptions)
        // Recede's own settings, shown only while it is chosen (30 Oct 2026)
        recedeOptions = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(labelled("Recede after", Segmented(this@MainActivity, Prefs.RECEDE_AFTER_LABELS, Prefs.recedeAfter(this@MainActivity)) {
                Prefs.setRecedeAfter(this@MainActivity, it); paintPresence()
            }), LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(18) })
            addView(Card(this@MainActivity).apply {
                row(Row(this@MainActivity, "Tap elsewhere to recede", "Also fade back when you tap outside the bar",
                    Toggle(this@MainActivity, Prefs.recedeOnTap(this@MainActivity)) { Prefs.setRecedeOnTap(this@MainActivity, it); paintPresence() }))
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(12) })
        }
        screen.add(recedeOptions)
        // Hide's own settings: what was Auto-hide and its tuning, together (30 Oct 2026)
        hideOptions = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(Card(this@MainActivity).apply {
                row(tuned("Holding time", 0, Tuning.HOLDS.size - 1, Tuning.hold(this@MainActivity), Tuning.HOLD_DEFAULT, Tuning::setHold,
                    "How long the bar stays once called. Infinite keeps it until you touch anywhere outside it.") { Tuning.holdLabel(it) })
                row(tuned("Reaction delay", 0, 300, Tuning.delay(this@MainActivity), Tuning.DELAY_DEFAULT, Tuning::setDelay,
                    "How long the bar waits before appearing once you swipe where it sits. A little delay forgives a swipe meant for the app.") { "$it ms" })
                row(tuned("Call sensitivity", 1, 6, Tuning.sensitivity(this@MainActivity), Tuning.SENSITIVITY_DEFAULT, Tuning::setSensitivity,
                    "How far a swipe must travel to call the bar. Low leaves the gesture to the app; high calls the bar at the lightest touch.") {
                    when (it) { 1 -> "1  ·  favours the app"; 6 -> "6  ·  favours the bar"; else -> "$it" }
                })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(18) })
        }
        screen.add(hideOptions)
        screen.add(text("On the home screen", 14f, Kit.MUTED, 450).apply { setPadding(px(4), px(22), 0, px(8)) })
        screen.add(Card(this).apply {
            row(Row(this@MainActivity, "Always in full", "Off, the home screen follows the In apps choice",
                Toggle(this@MainActivity, Prefs.homeInFull(this@MainActivity)) { Prefs.setHomeInFull(this@MainActivity, it) }))
        }, px(0))
        // Stallo (21 Dec 2026): the apps that keep their own place, in the bar menu's words
        screen.add(text("Only in this app", 14f, Kit.MUTED, 450).apply { setPadding(px(4), px(22), 0, px(8)) })
        stalloCard = Card(this)
        screen.add(stalloCard, px(0))
        // Cortesia (28 Dec 2026): the bar gives way to an app's own buttons
        screen.add(text("Over an app's buttons", 14f, Kit.MUTED, 450).apply { setPadding(px(4), px(22), 0, px(8)) })
        screen.add(Card(this).apply {
            row(Row(this@MainActivity, "Cortesia", CORTESIA_SUB,
                Toggle(this@MainActivity, Prefs.cortesia(this@MainActivity)) { Prefs.setCortesia(this@MainActivity, it) }))
        }, px(0))
        // Buio in sala (5 Dec 2026): the bar's presence while a video plays full screen
        screen.add(text("During a full-screen video", 14f, Kit.MUTED, 450).apply { setPadding(px(4), px(22), 0, px(8)) })
        screen.add(Card(this).apply {
            buioRow = Row(this@MainActivity, "Buio in sala", BUIO_SUB,
                Toggle(this@MainActivity, Prefs.buio(this@MainActivity)) { Prefs.setBuio(this@MainActivity, it); refresh() })
            row(buioRow)
        }, px(0))
        paintPresence()

        // ---- Live (3 Nov 2026): two ideas from the iPhone Duo's status column, where a need puts them
        screen.section("Live", Tier.APP)
        accessEnd = endValue("")
        accessRow = Row(this, "Notification access", "", accessEnd) {
            if (!MediaListener.granted(this)) MediaListener.ask(this)
        }
        screen.add(Card(this).apply {
            row(Row(this@MainActivity, "Now playing", "The music that is playing sits at the bar's outer end: its artwork, with a waveform that moves while it plays. Tap to open the player; hold for play, pause and skip",
                Toggle(this@MainActivity, Prefs.liveMusic(this@MainActivity)) { Prefs.setLiveMusic(this@MainActivity, it); refresh() }))
            cucituraRow = Row(this@MainActivity, "Cucitura", CUCITURA_SUB,
                Toggle(this@MainActivity, Prefs.cucitura(this@MainActivity)) { Prefs.setCucitura(this@MainActivity, it); refresh() })
            row(cucituraRow)
            isolaRow = Row(this@MainActivity, "Isola", ISOLA_SUB,
                Toggle(this@MainActivity, Prefs.isola(this@MainActivity)) { Prefs.setIsola(this@MainActivity, it); refresh() })
            row(isolaRow)
            row(accessRow)
            row(Row(this@MainActivity, "Time and battery in full screen", "When an app hides the status bar for a video, a game or reading, the bar carries the time and the battery until the status bar returns. Never shown alongside it",
                Toggle(this@MainActivity, Prefs.fullScreenStatus(this@MainActivity)) { Prefs.setFullScreenStatus(this@MainActivity, it); refresh() }))
        })
        // The battery's style, shown only while the bar may carry it (3 Nov 2026)
        val styles = BatteryStyle.entries
        batteryOptions = labelled("Battery", ChoiceList(this, styles.map { st ->
            Triple(st.label, st.detail, batterySwatch(st))
        }, styles.indexOf(Prefs.batteryStyle(this))) { Prefs.setBatteryStyle(this, styles[it]) })
        screen.add(batteryOptions, px(18))

        // ---- Calling it back (29 Oct 2026)
        screen.section("Calling the bar back", Tier.APP)
        screen.add(Card(this).apply {
            row(Row(this@MainActivity, "Quick Settings tile", "Lit when the bar is running. Tap it and the bar comes back from its tab, from Hide or from receding; dim, it takes you to switch the bar back on", endValue("Add  ›", Kit.CHAMPAGNE)) {
                addTile()
            })
            row(Row(this@MainActivity, "Accessibility button", "Assign Android's accessibility button or gesture to Fold Taskbar and it calls the bar back from anywhere", endValue("Set up  ›", Kit.CHAMPAGNE)) {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            })
        })

        // ---- Behaviour
        screen.section("Behaviour", Tier.APP)
        screen.add(Card(this).apply {
            row(Row(this@MainActivity, "Membrane", "Lift an app out and its neighbours yield towards the gap",
                Toggle(this@MainActivity, Prefs.membrane(this@MainActivity)) { Prefs.setMembrane(this@MainActivity, it) }))
            row(Row(this@MainActivity, "Concentrato", "The faster you drag or fling, the more everything else falls away",
                Toggle(this@MainActivity, Prefs.concentrato(this@MainActivity)) { Prefs.setConcentrato(this@MainActivity, it) }))
            row(Row(this@MainActivity, "One UI split screen", "Dragging an app hands it to One UI's own drop zones",
                Toggle(this@MainActivity, Prefs.systemDrag(this@MainActivity)) { Prefs.setSystemDrag(this@MainActivity, it) }))
            row(Row(this@MainActivity, "Advanced tuning", "The bar's show and hide animation, and the spring it settles on", endValue("Open  ›", Kit.CHAMPAGNE)) {
                startActivity(Intent(this@MainActivity, TuningActivity::class.java))
            })
            row(Row(this@MainActivity, "Put the bar back at the bottom", null, endValue("Reset", Kit.CHAMPAGNE)) {
                Prefs.resetSpots(this@MainActivity); refresh()
            })
        })

        // ---- Dittico (18 Nov 2026): a slow unfold offers the other half of a saved pair
        screen.section("Dittico", Tier.FAMILY)
        screen.add(Card(this).apply {
            row(Row(this@MainActivity, "Dittico", "Unfold slowly while in an app you have paired, and its partner opens out of the crease and waits six seconds, its lamps counting down (a finger on it holds them). Tap it to split the screen; leave it and it sinks back. A fast unfold offers nothing. To save a pair, split the screen between two apps and hold the grid button",
                Toggle(this@MainActivity, Prefs.dittico(this@MainActivity)) { Prefs.setDittico(this@MainActivity, it) }))
        })

        // ---- Spia (16 Nov 2026): a car's tell-tale lamps in the bar's trim
        screen.section("Spia", Tier.FAMILY)
        peopleRow = Row(this, "People", "", endValue("Edit  ›", Kit.CHAMPAGNE)) { editPeople() }
        workRow = Row(this, "Work apps", "", endValue("Choose  ›", Kit.CHAMPAGNE)) { chooseApps(Lamp.WORK) }
        arrivingRow = Row(this, "Arriving apps", "", endValue("Choose  ›", Kit.CHAMPAGNE)) { chooseApps(Lamp.ARRIVING) }
        val familyRow = Row(this, "Cerniera apps", Lamp.FAMILY.detail,
            Toggle(this, Prefs.spiaFamily(this)) { Prefs.setSpiaFamily(this, it) })
        spiaRows = listOf(lampKey(), peopleRow, workRow, arrivingRow, familyRow)
        screen.add(Card(this).apply {
            row(Row(this@MainActivity, "Spia", "Small coloured lamps at the bar's outer end, one for each person or kind of thing you choose. Each stays lit until its notification is dealt with. Tap the lamps for their lines; open one, or clear it",
                Toggle(this@MainActivity, Prefs.spia(this@MainActivity)) { Prefs.setSpia(this@MainActivity, it); refresh() }))
            spiaRows.forEach { row(it) }
        })

        // ---- Fluido (18 Nov 2026): Lume, the light in the trim that offers what the moment calls for
        screen.section("Fluido", Tier.FAMILY)
        calendarEnd = endValue("")
        listenEnd = endValue("")
        val leavingRow = Row(this, "Leaving soon", "Your next event with a place, from 45 minutes before Partenza's leave-by: the drive in today's traffic, worked out in Fold Widgets (Settings → Partenza). Without an estimate, 45 minutes before the event. Tap Lume to open it in your calendar. Calls and links are left out", calendarEnd) {
            if (!calendarAllowed()) requestPermissions(arrayOf(android.Manifest.permission.READ_CALENDAR), CALENDAR_REQUEST)
        }
        rainRow = Row(this, "Rain coming", "", null)
        val listeningRow = Row(this, "Listening", "Only while now playing is off the bar (on it, the thumbnail is the music's light). Music starting, or headphones going in with a track paused. Tap Lume to open the player, or to resume", listenEnd) {
            if (!MediaListener.granted(this)) MediaListener.ask(this)
        }
        fluidoRows = listOf(leavingRow, rainRow, listeningRow)
        fluidoCard = Card(this).apply {
            row(Row(this@MainActivity, "Lume", "A small champagne light in the bar's trim, at the end nearest your hand. When the moment calls for it, it swells and offers one thing, then recedes. Tap it to act, hold it for what it means, swipe it off the bar for nothing more about that today. Off, the bar is as it was",
                Toggle(this@MainActivity, Prefs.fluido(this@MainActivity)) { Prefs.setFluido(this@MainActivity, it); refresh() }))
            fluidoRows.forEach { row(it) }
        }
        screen.add(fluidoCard)

        // ---- Riserva (16 Nov 2026): only once the Riserva app is installed
        riservaSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(eyebrow("Riserva"))
            addView(Card(this@MainActivity).apply {
                row(Row(this@MainActivity, "Read the battery for Riserva", "Riserva works out hours left on each screen from how you use them. The bar is always running, so it notes which screen is on, which app is in front and the charge left, and hands each reading to Riserva. Nothing goes anywhere else",
                    Toggle(this@MainActivity, Prefs.riservaMeter(this@MainActivity)) { Prefs.setRiservaMeter(this@MainActivity, it) }))
            })
        }
        screen.add(riservaSection, px(18))

        // ---- Diagnostics: technical, so it sits above the notes (29 Nov 2026)
        screen.section("Diagnostics", Tier.TECHNICAL)
        val diag = Fold(this, "Event log", "For Claude when something misbehaves")
        versionText = text("", 12.5f, Kit.MUTED).apply { typeface = Typeface.MONOSPACE }
        logText = text("", 12f, Kit.MUTED).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true) }
        diag.body.addView(versionText)
        diag.body.addView(logText, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(12) })
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(primary("Clear log", filled = false) { EventLog.clear(this); refresh() }, LinearLayout.LayoutParams(0, -2, 1f))
        buttons.addView(primary("Split test", filled = false) {
            val svc = TaskbarService.instance
            if (svc == null) { EventLog.add(this, "Split test: switch the taskbar on first"); refresh() } else svc.runSplitTest()
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = px(10) })
        diag.body.addView(buttons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(16) })
        screen.add(diag)
        // What Senso sees: a live readout from building Lume, nothing to change, so it lives
        // here rather than under Fluido (30 Nov 2026)
        sensoFold = Fold(this, "What Senso sees", "The moments, their confidence and every signal, live")
        screen.add(sensoFold, px(12))



        setContentView(screen.root)
        record()
        openFrom(intent)
    }

    /** Debug builds only: the settings' size and scroll position, for the windows test. */
    private fun record() {
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return
        val root = screen.root
        fun write() {
            val col = (root as? android.view.ViewGroup)?.getChildAt(0)
            runCatching { java.io.File(filesDir, "layout.json").writeText(
                "{\"view\": [${root.width}, ${root.height}], \"column\": ${col?.width ?: -1}, \"scroll\": ${root.scrollY}}") }
        }
        root.viewTreeObserver.addOnGlobalLayoutListener { write() }
        // Also on scrolling, so the test knows the page really moved before it turns the phone
        root.viewTreeObserver.addOnScrollChangedListener { write() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Dittico's preview (tests) or Fluido's settings (Lume's menu)
        intent.getStringExtra("lume")?.let { Prefs.setFluido(this, it == "on"); refresh() }
        intent.getStringExtra("music")?.let { Prefs.setLiveMusic(this, it == "on"); refresh() }
        intent.getStringExtra("cortesia")?.let { Prefs.setCortesia(this, it == "on"); refresh() }
        intent.getStringExtra("spia")?.let { Spia.preview(this, it == "preview") }
        if (!previewDittico(intent)) openFrom(intent)
    }

    /**
     * "open=fluido" (from Lume's menu, or a test): scrolls to Fluido. "open=senso" (tests): unfolds
     * what Senso sees, which lives under Diagnostics since 30 Nov 2026, and scrolls to it.
     */
    private fun openFrom(i: Intent?) {
        val open = i?.getStringExtra("open")
        if ((open != "fluido" && open != "senso") || !::sensoFold.isInitialized) return
        refresh()
        screen.root.post {
            if (open == "senso" && sensoFold.body.visibility != View.VISIBLE) sensoFold.getChildAt(0).performClick()
            val target = if (open == "senso") sensoFold else fluidoCard
            screen.root.postDelayed({ screen.root.smoothScrollTo(0, (target.top - px(56)).coerceAtLeast(0)) }, 300)
        }
    }

    private fun calendarAllowed() = checkSelfPermission(android.Manifest.permission.READ_CALENDAR) == android.content.pm.PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == CALENDAR_REQUEST) TaskbarService.instance?.senso?.readCalendar()
        refresh()
    }

    /** Fluido's rows and the live debug view, from the running bar's Senso. */
    private fun refreshFluido() {
        val on = Prefs.fluido(this)
        fluidoRows.forEach { it.visibility = if (on) View.VISIBLE else View.GONE }
        val cal = calendarAllowed()
        calendarEnd.text = if (cal) "Allowed" else "Allow  ›"
        calendarEnd.setTextColor(if (cal) Kit.GOOD else Kit.CHAMPAGNE)
        val access = MediaListener.granted(this)
        listenEnd.text = if (access) "Allowed" else "Allow  ›"
        listenEnd.setTextColor(if (access) Kit.GOOD else Kit.CHAMPAGNE)
        val sharing = runCatching { packageManager.resolveContentProvider(Senso.RAIN.authority!!, 0) != null }.getOrDefault(false)
        rainRow.setSub(if (sharing) "Cielo's next rain within two hours, surer the sooner and likelier it is. Tap Lume to open Cielo"
            else "Waits for Cielo to share its forecast with the family. Until then Lume never mentions rain")
        val senso = TaskbarService.instance?.senso
        sensoFold.visibility = if (on) View.VISIBLE else View.GONE
        val shown = (sensoFold.body.getChildAt(0) as? SensoView)
        if (senso != null && shown?.tag !== senso) {
            sensoFold.body.removeAllViews()
            sensoFold.body.addView(SensoView(this, senso).also { it.tag = senso })
        } else if (senso == null && shown != null || senso == null && sensoFold.body.childCount == 0) {
            sensoFold.body.removeAllViews()
            sensoFold.body.addView(text("Switch the bar on, with Lume, to see what Senso sees.", 13.5f, Kit.MUTED).apply { setPadding(0, px(4), 0, px(4)) })
        }
    }

    /**
     * Folding, unfolding or turning the phone re-lays the page out in place (the manifest keeps the
     * activity), so your place on the page stays. 30 Nov 2026: rebuilding on every size change let
     * a system taskbar that resizes the window and this page set each other off, on the emulator.
     */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::screen.isInitialized) refresh()
    }

    override fun onResume() {
        super.onResume()
        // Settings always show the usual place, even in the moment before the bar sees them in front
        Stallo.front = null
        if (!::screen.isInitialized) return
        refresh()
        paintPresence()
        paintStallo()
    }

    /**
     * Stallo's list: each app with its own place, and the way back to the usual place. The same
     * words as the bar's menu ("Only in …", "Back to usual place"), so the two never disagree.
     */
    private fun paintStallo() {
        stalloCard.removeAllViews()
        val store = Stallo.store(this)
        val kept = Stallo.apps(store)
        if (kept.isEmpty()) {
            stalloCard.row(Row(this, "No app has its own place", STALLO_SUB, null))
            return
        }
        kept.forEach { pkg ->
            val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
            stalloCard.row(Row(this, label, "Has its own place and its own In apps choice", endValue("Back to usual place", Kit.CHAMPAGNE)) {
                Stallo.release(store, pkg)
                EventLog.add(this, "Stallo: $label back to the usual place (from settings)")
                paintStallo()
            })
        }
    }

    private fun paintPresence() {
        presenceDetail.text = when (Prefs.presence(this)) {
            Presence.ALWAYS -> "Always there in full. It steps aside only for the keyboard."
            Presence.HIDE -> "Out of sight until you swipe up or tap where it sits. It leaves again after the holding time."
            Presence.TRIM -> "A fine line of trim. Touch it and the icons rise around your finger."
            Presence.RECEDE -> "Fades to a faint line while you scroll and returns when you stop. Faint, it still opens apps."
        }
        // The bar's menu can change the choice while this screen is open behind it
        presencePicker.select(Presence.entries.indexOf(Prefs.presence(this)))
        recedeOptions.visibility = if (Prefs.presence(this) == Presence.RECEDE) View.VISIBLE else View.GONE
        hideOptions.visibility = if (Prefs.presence(this) == Presence.HIDE) View.VISIBLE else View.GONE
        unfoldOptions.visibility = if (Prefs.unfoldShowApplies(this)) View.VISIBLE else View.GONE
        val rests = if (Prefs.presence(this) == Presence.TRIM) "rests as trim again" else "hides again"
        unfoldDetail.text = when (Prefs.unfoldShow(this)) {
            UnfoldShow.FULL -> "Every time you unfold or unlock the phone open, the bar rises where you left it, stays for 3 seconds, then $rests. Touch it and it stays while you use it."
            UnfoldShow.PEEK -> "Every time you unfold or unlock the phone open, only the active-app light glows where the bar sits, for about 2 seconds. The bar itself stays out of the way."
            UnfoldShow.OFF -> "Unfolding leaves the bar as it was. You find it where you left it."
        }
    }

    private fun refresh() {
        paintHome()
        val enabled = serviceEnabled()
        when {
            enabled && TaskbarService.running -> screen.status.set("On", Kit.GOOD)
            enabled -> screen.status.set("Stopped", Kit.WARN)
            else -> screen.status.set("Off", Kit.MUTED)
        }
        // Switched on but not running: Android has stopped it (after a force stop, or an error).
        // The same two steps bring it back, so the setup card returns with a plain explanation
        val stopped = enabled && !TaskbarService.running
        setup.visibility = if (enabled && !stopped) View.GONE else View.VISIBLE
        setupNote.text = if (stopped) "Android has stopped the bar (force stopping the app does this). Open Accessibility, switch Fold Taskbar off, then on again." else "Fold Taskbar runs as an accessibility service, so Android asks you to switch it on once."
        // Permissions show their state and only ask when something is missing
        val access = MediaListener.granted(this)
        // Shown only while it is missing (the settings order's Access rule): granted, there is nothing to do
        accessRow.visibility = if ((Prefs.liveMusic(this) || Prefs.spia(this) || Prefs.buio(this) || Prefs.cucitura(this) || Prefs.isola(this)) && !access) View.VISIBLE else View.GONE
        batteryOptions.visibility = if (Prefs.fullScreenStatus(this)) View.VISIBLE else View.GONE
        accessRow.setSub(if (access) "Android lets the bar see which music is playing and light Spia's lamps and Isola. Both are worked out in memory; nothing is kept or sent" else "Now playing, Cucitura, Isola, Spia and Buio in sala need Android's notification access. Lamps and Isola are worked out in memory; nothing is kept or sent")
        spiaRows.forEach { it.visibility = if (Prefs.spia(this)) View.VISIBLE else View.GONE }
        val people = Prefs.spiaPeople(this)
        peopleRow.setSub(if (people.isEmpty()) "No one yet. Add the people whose messages should light a rosso lamp" else people.joinToString(", "))
        workRow.setSub(appsSummary(Lamp.WORK))
        arrivingRow.setSub(appsSummary(Lamp.ARRIVING))
        riservaSection.visibility = if (runCatching { packageManager.getPackageInfo(Meter.RISERVA, 0) }.isSuccess) View.VISIBLE else View.GONE
        buioRow.setSub(if (Prefs.buio(this) && !access) "$BUIO_SUB. Needs notification access, under Live below, to know a video is playing" else BUIO_SUB)
        cucituraRow.setSub(if (Prefs.cucitura(this) && !access) "$CUCITURA_SUB. Needs notification access, below, to know something is playing" else CUCITURA_SUB)
        isolaRow.setSub(if (Prefs.isola(this) && !access) "$ISOLA_SUB. Needs notification access, below" else ISOLA_SUB)
        accessEnd.text = if (access) "Allowed" else "Allow  ›"
        accessEnd.setTextColor(if (access) Kit.GOOD else Kit.CHAMPAGNE)
        TaskbarService.instance?.liveCheck()
        refreshFluido()
        val pack = Prefs.iconPack(this)
        val packs = IconPack.installed(this)
        iconsRow.setSub(when {
            pack != null -> packs.firstOrNull { it.first == pack }?.second ?: pack
            packs.isEmpty() && IconPack.studioInstalled(this) -> "The phone's own. Export your Icon Pack Studio pack first (see Guide)."
            else -> "The phone's own"
        })
        versionText.text = "Version " + runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrDefault("?") +
            "  ·  " + Prefs.motion(this).name.lowercase() + ", " + Prefs.finish(this).name.lowercase() + ", " + Prefs.presence(this).name.lowercase()
        logText.text = EventLog.read(this).ifBlank { "Nothing logged yet." }
    }

    /** Asks Android to add the Taskbar tile to Quick Settings (Android 13 and later), else explains where it is. */
    private fun addTile() {
        val component = ComponentName(this, TaskbarTile::class.java)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            runCatching {
                getSystemService(android.app.StatusBarManager::class.java).requestAddTileService(component, "Taskbar",
                    android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_tile_taskbar), mainExecutor) { result ->
                    EventLog.add(this, "Quick Settings tile: " + when (result) {
                        android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "added"
                        android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "already there"
                        else -> "not added"
                    })
                    refresh()
                }
            }.onFailure { EventLog.add(this, "Quick Settings tile: add it by editing Quick Settings and dragging in Taskbar") }
        } else EventLog.add(this, "Quick Settings tile: add it by editing Quick Settings and dragging in Taskbar")
    }

    private fun serviceEnabled(): Boolean {
        val mine = ComponentName(this, TaskbarService::class.java).flattenToString()
        val list = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        return list.split(':').any { it.equals(mine, ignoreCase = true) }
    }

    // ---- Spia's choices ---------------------------------------------------------------------

    /** The four lamps and what each means, drawn as they sit on the bar. */
    private fun lampKey(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(18), px(12), px(18), px(12))
        Lamp.entries.forEach { lamp ->
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, px(4), 0, px(4))
                addView(View(this@MainActivity).apply { background = rounded(lamp.colour, px(5).toFloat()) }, LinearLayout.LayoutParams(px(10), px(10)).apply { marginStart = px(3); marginEnd = px(17) })
                addView(text(lamp.label, 14.5f, Kit.INK, 500), LinearLayout.LayoutParams(px(84), -2))
                addView(text(lamp.detail, 13f, Kit.MUTED), LinearLayout.LayoutParams(0, -2, 1f))
            })
        }
    }

    private fun appsSummary(kind: Lamp): String {
        val chosen = Prefs.spiaApps(this, kind)
        val names = chosen.mapNotNull { pkg -> runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrNull() }.sorted()
        return if (names.isEmpty()) "None installed yet" else names.joinToString(", ")
    }

    /** People: one name a line, matched against message senders and, failing that, the title. */
    private fun editPeople() {
        val fields = mutableListOf<android.widget.EditText>()
        Sheet.show(this, "People", onClose = { refresh() }, action = "Save" to { sheet ->
            Prefs.setSpiaPeople(this, fields.map { it.text.toString() })
            sheet.dismiss()
        }) { sheet ->
            sheet.body.addView(text("A message from anyone named here lights a rosso lamp of their own. Use the name as it appears in the notification, for example as saved in Contacts or Teams.", 13.5f, Kit.MUTED).apply { setPadding(0, 0, 0, px(12)) })
            val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            fun addField(v: String) {
                val f = field("A name", v)
                fields += f
                list.addView(f, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(8) })
            }
            Prefs.spiaPeople(this).forEach(::addField)
            addField("")
            sheet.body.addView(list)
            sheet.body.addView(primary("Add another", filled = false) { addField(""); fields.last().requestFocus() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6) })
        }
    }

    /** Which apps light a kind's lamp: every app with a launcher icon, chosen ones first. */
    private fun chooseApps(kind: Lamp) {
        val chosen = Prefs.spiaApps(this, kind).toMutableSet()
        Sheet.show(this, "${kind.label} apps", onClose = { refresh() }, action = "Save" to { sheet ->
            Prefs.setSpiaApps(this, kind, chosen); sheet.dismiss()
        }) { sheet ->
            sheet.body.addView(text(kind.detail + ". Notifications from these apps light it.", 13.5f, Kit.MUTED).apply { setPadding(0, 0, 0, px(12)) })
            val launcher = getSystemService(android.content.pm.LauncherApps::class.java)
            val all = launcher.getActivityList(null, android.os.Process.myUserHandle())
                .map { it.applicationInfo.packageName to it.label.toString() }.distinctBy { it.first }
                .filter { it.first != packageName }
                .sortedWith(compareBy<Pair<String, String>> { it.first !in chosen }.thenBy { it.second.lowercase() })
            val card = Card(this)
            all.forEach { (pkg, label) ->
                card.row(Row(this, label, null, Toggle(this, pkg in chosen) { on -> if (on) chosen += pkg else chosen -= pkg }))
            }
            sheet.body.addView(card)
        }
    }

    /** A control with its name above it. */
    private fun labelled(name: String, control: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(text(name, 14f, Kit.MUTED, 450).apply { setPadding(px(4), 0, 0, px(8)) })
        addView(control, LinearLayout.LayoutParams(-1, -2))
    }

    /**
     * The finishes as tiles of the glass itself. Each tile is half bright and half dark behind,
     * so the adaptive finishes show both of their faces at once; the chosen one is ringed.
     */
    private fun finishPicker(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(text("Finish", 14f, Kit.MUTED, 450).apply { setPadding(px(4), 0, 0, px(8)) })
        val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
        val tiles = mutableListOf<View>()
        fun paint() = tiles.forEachIndexed { i, t ->
            val on = Finish.entries[i] == Prefs.finish(this@MainActivity)
            t.background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Kit.SURFACE); cornerRadius = px(18).toFloat()
                setStroke(px(if (on) 1.5f else 1f), if (on) Kit.CHAMPAGNE else Kit.HAIRLINE)
            }
        }
        Finish.entries.forEach { f ->
            val tile = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(10), px(10), px(10), px(12))
                addView(Swatch(this@MainActivity) { c, r -> finishSwatch(c, r, f) }, LinearLayout.LayoutParams(px(112), px(56)))
                addView(text(f.label.substringBefore(" ("), 13.5f, Kit.INK, 450).apply { setPadding(px(2), px(10), 0, 0) })
                addView(text(if (f.adaptive) "Adaptive" else "Fixed", 11.5f, if (f.adaptive) Kit.CHAMPAGNE else Kit.MUTED, 500).apply { letterSpacing = 0.08f; setPadding(px(2), px(2), 0, 0) })
                setOnClickListener { Prefs.setFinish(this@MainActivity, f); paint(); refresh(); it.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK) }
            }
            tiles += tile
            row.addView(tile, LinearLayout.LayoutParams(-2, -2).apply { if (tiles.size > 1) marginStart = px(10) })
        }
        val detail = text(finishDetail(Prefs.finish(this@MainActivity)), 13.5f, Kit.MUTED).apply { tag = SECONDARY; setPadding(px(4), px(10), 0, 0) }
        tiles.forEachIndexed { i, t ->
            val f = Finish.entries[i]
            t.setOnClickListener { Prefs.setFinish(this@MainActivity, f); paint(); detail.text = finishDetail(f); refresh(); it.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK) }
        }
        paint()
        addView(HorizontalScrollView(this@MainActivity).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(row)
        })
        addView(detail)
    }

    /** One line on each finish's character, under the tiles. The app grid always wears the same. */
    private fun finishDetail(f: Finish) = when (f) {
        Finish.SMOKE -> "Smoked glass with a polished edge: dark over light screens, light over dark, with a trace of the colour beneath. The chamfer catches the light as you tilt the phone."
        Finish.MEMBRANE -> "A thin, living skin: more translucent, taking far more of the colour beneath, as if grown from the app."
        Finish.ROSSO -> "Alfa red lacquer, base coat, fine flake and clear coat: oxblood over bright screens, a brighter rosso over dark. Its one reflection slides as you tilt the phone."
        Finish.AVORIO -> "The Giulietta's ivory leather. Always the light one, deepening to warm stone over bright screens; rosso marks the app in use."
        Finish.CARBONIO -> "Twill-woven carbon under a clear coat. Always the dark one, lifting to charcoal over dark screens so its outline holds. The weave's sheen turns as you tilt the phone."
        Finish.CERAMICA -> "Gaudí's glazed tile: each stretch takes the hue beneath and fires it as glaze, pale over dark screens, deep over bright. Over grey, cobalt."
        Finish.VISCONTI -> "Visconti green with champagne light, the same everywhere."
        Finish.PAPER -> "Pale paper and green ink, the same everywhere."
    } + " The app grid wears the same finish."

    /** How each finish looks over a bright screen (left) and a dark one (right). */
    private val swatchLacca by lazy { Laccatura(this) }

    private fun finishSwatch(c: Canvas, r: RectF, f: Finish) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val mid = r.centerX()
        p.color = Color.rgb(226, 220, 206); c.drawRect(r.left, r.top, mid, r.bottom, p)
        p.color = Color.rgb(22, 30, 40); c.drawRect(mid, r.top, r.right, r.bottom, p)
        val bar = RectF(r.left + r.width() * 0.08f, r.centerY() - r.height() * 0.17f, r.right - r.width() * 0.08f, r.centerY() + r.height() * 0.17f)
        // Each half of the bar takes the face it would show over that half of the screen
        // The same faces the bar itself wears (faceFor): over a pale page, then over a dark one
        fun face(overLight: Boolean): Pair<Int, Int> =
            if (!f.adaptive) f.fill to f.ink
            else faceFor(f, if (overLight) 0xFFE2DCCE.toInt() else 0xFF1E2A3A.toInt(), light = !overLight).let { it.fill to it.ink }
        val rad = bar.height() / 2
        for (half in 0..1) {
            val (fill, ink) = face(overLight = half == 0)
            c.save()
            if (half == 0) c.clipRect(r.left, r.top, mid, r.bottom) else c.clipRect(mid, r.top, r.right, r.bottom)
            p.color = fill; c.drawRoundRect(bar, rad, rad, p)
            // The tile shows the material as the bar wears it, lit from the upper left
            swatchLacca.paint(c, bar, rad, false, f, light = half == 1, sx = 0f, sy = 0.6f)
            p.color = ink
            for (k in 0..4) c.drawCircle(bar.left + bar.width() * (0.14f + 0.18f * k), bar.centerY(), bar.height() * 0.2f, p)
            c.restore()
        }
    }

    /** Each way of switching as a still: the window arriving from the icon, as that motion draws it. */
    /** Each battery style painted at 70%, on the bar's smoked glass, beside the time. */
    private fun batterySwatch(st: BatteryStyle): (Canvas, RectF) -> Unit = { c, r ->
        c.drawColor(Color.rgb(28, 34, 31))
        val d = r.height() * 0.56f
        val cx = r.centerX() + r.width() * 0.16f
        Battery.draw(c, st, cx, r.centerY(), d, 70, false, Kit.INK, 0f)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Kit.INK; typeface = Kit.sans(this@MainActivity, 600); textSize = r.height() * 0.24f; textAlign = Paint.Align.RIGHT
        }
        c.drawText("22:49", cx - d / 2 - r.height() * 0.12f, r.centerY() + p.textSize * 0.36f, p)
    }

    private fun motionSwatch(m: Motion): (Canvas, RectF) -> Unit = { c, r ->
        c.drawColor(Color.rgb(28, 34, 31))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val icon = RectF(r.right - r.height() * 0.42f, r.centerY() - r.height() * 0.16f, r.right - r.height() * 0.1f, r.centerY() + r.height() * 0.16f)
        val win = RectF(r.left + r.width() * 0.18f, r.top + r.height() * 0.14f, r.right - r.height() * 0.5f, r.bottom - r.height() * 0.14f)
        p.color = Color.rgb(70, 86, 78)
        c.drawRoundRect(icon, 6f, 6f, p)
        when (m) {
            Motion.SYSTEM -> Unit
            Motion.CAROSELLO -> {
                // Two cards in a row: the one you leave dimmed at the left, the new one arriving
                val cw = r.width() * 0.34f; val chh = r.height() * 0.66f; val top = r.centerY() - chh / 2f
                p.color = Color.rgb(54, 66, 60); c.drawRoundRect(RectF(r.left + r.width() * 0.06f, top, r.left + r.width() * 0.06f + cw, top + chh), 8f, 8f, p)
                val nx = r.left + r.width() * 0.06f + cw + r.width() * 0.05f
                p.color = Color.rgb(98, 116, 106); c.drawRoundRect(RectF(nx, top, nx + cw, top + chh), 8f, 8f, p)
                p.color = Kit.CHAMPAGNE; c.drawCircle(nx + cw / 2f, r.centerY(), chh * 0.12f, p)
            }
            Motion.FUOCO -> {
                // The app behind out of focus, the new one rising sharp from the icon
                p.color = Color.argb(140, 120, 132, 126)
                for (k in 0..5) c.drawCircle(r.left + r.width() * (0.1f + 0.15f * k), r.centerY() + (if (k % 2 == 0) -6f else 6f), r.height() * 0.22f, p)
                p.color = Color.rgb(98, 116, 106); c.drawRoundRect(win, 8f, 8f, p)
            }
            Motion.LAMA -> {
                // The slit: the app uncovered between two lips of champagne light, drawn from the icon
                val slit = RectF(win.left, win.centerY() - win.height() * 0.24f, win.right, win.centerY() + win.height() * 0.24f)
                p.color = Color.rgb(98, 116, 106); c.drawRect(slit, p)
                p.color = Kit.CHAMPAGNE
                c.drawRect(win.left, slit.top - 1f, icon.centerX(), slit.top + 1f, p)
                c.drawRect(win.left, slit.bottom - 1f, icon.centerX(), slit.bottom + 1f, p)
            }
            Motion.ONDA -> {
                // A ripple welling up from the icon, its rim a fine meniscus
                c.save(); c.clipRect(r)
                p.color = Color.rgb(98, 116, 106); c.drawCircle(icon.centerX(), icon.centerY(), r.width() * 0.62f, p)
                p.style = Paint.Style.STROKE; p.strokeWidth = 1.6f; p.color = Kit.CHAMPAGNE; c.drawCircle(icon.centerX(), icon.centerY(), r.width() * 0.62f, p); p.style = Paint.Style.FILL
                c.restore()
                p.color = Color.rgb(70, 86, 78); c.drawRoundRect(icon, 6f, 6f, p)
            }
            else -> {
                p.color = Color.rgb(88, 104, 96)
                c.drawRoundRect(win, 8f, 8f, p)
            }
        }
    }

    companion object {
        const val CALENDAR_REQUEST = 41
        const val HOME_REQUEST = 52
        val DOCTRINE_NOTES = listOf(
            "One surface" to "The bar is one surface. Lift an app out and its neighbours are drawn towards the gap, nearest most, while the glass swells where it left, then springs back. A tap still ripples outwards. Membrana switching treats the arriving app as a skin whose edges bow against their own speed.",
            "While you drag" to "While an app is carried out of the bar, everything else on the bar steps back. Drag fast and the drop guide sheds its outline, crease line and words, leaving the app and the place it will land. Fling the grid and its labels fall away, returning as it slows.",
            "Trim" to "In apps, Trim lets the bar rest as a fine line of trim. It wakes under your finger, the icons rising outwards from where you touched, and swelling as your finger slides past them. Lift on one to open it. The first touch only ever wakes it, so nothing opens by accident.",
            "Lume (Fluido)" to "The one place the bar shows it has noticed something. A champagne point in the trim, it swells into a ring when Senso, the family's context engine, is sure enough of a moment, and the icons beside it yield as it grows. During a gesture on the bar it shrinks back to a point; 3.2 seconds after the last touch it recedes. Rules only, worked out on the phone. One proposal at a time, silence by default, every one dismissable and able to say why.",
        )
        val DESIGN_NOTES = listOf(
            "Smoked glass" to "Reads the screen beyond each of eight stretches of the bar. Dark over light content, light over dark, with a trace of the colour underneath.",
            "Membrane" to "Adaptive like smoked glass, but thin and translucent, taking far more of the colour beneath, so the bar seems grown from the app under it. Gaudí's rule: nothing exists in isolation.",
            "Rosso lacquer" to "Alfa red that keeps its contrast: oxblood over bright screens, a brighter rosso over dark ones. Ivory ink and a champagne light throughout.",
            "Laccatura" to "Three finishes are painted as the materials they are named after. Rosso is car lacquer: a base coat shaded as a curved panel, a fine metallic flake seen only where the light falls, and a clear coat carrying one sharp reflection. Carbonio is real 2×2 twill, tows about 1.2 mm wide, rounded and dipping under one another, under the same clear coat. Smoked glass has a polished edge: the chamfer catches the light, the edge shows float glass's faint green. The light follows how you hold the phone, so the reflection slides, different flakes catch it and carbon's checker turns. With animations off, the light holds still.",
            "Avorio, Carbonio, Ceramica" to "Three more adaptive finishes. Avorio is the Giulietta's ivory leather, always the light one, deepening to warm stone over bright screens, with rosso marking the app in use. Carbonio is Bauhaus restraint, always the dark one, lifting to charcoal with a brighter edge over dark screens so its outline holds. Ceramica is Gaudí's glazed tile: each stretch of the bar fires the hue beneath it as glaze, pale over dark screens and deep over bright.",
            "One finish, everywhere" to "The app grid wears whatever the bar is wearing, adapted the same way to the screen it opens over. Over a dark screen smoked glass turns to light glass with dark ink in the grid exactly as it does on the bar.",
            "Spia" to "The tell-tale lamps of an Alfa binnacle: no labels, colour alone. Rosso for the people you name, amber for work, green for something arriving, champagne for the Cerniera apps. Each is a lit bead set in a dark housing, so it reads over any finish. They stand in columns of two and grow into the bar, so the icons beside them ease apart instead of jumping. Each stays lit until its notification is dealt with, here, in the shade or in its app. While an app has the whole screen they fold down to one bead in the colour of the most urgent lamp.",
            "Dittico" to "A diptych: two panels joined by a hinge. The unfold is when you decide to work properly, so the app you are in is offered its usual partner then, from where you already are, with no trip to an Edge panel. The partner is the second leaf of the diptych: a champagne seam lights on the crease and the leaf swells out of it, bowed like a meniscus, overshooting a touch before it snaps taut, with the icon, then the eyebrow, then the name (in Italiana) following it out. Tight corners at the hinge, generous ones at the far edge, and light pooling from the hinge. Along the hinge edge runs a line of rosso beads, the Giulietta’s tail light: they go out one by one over six seconds, so the wait is always visible. A finger on the leaf pauses them and the leaf leans towards it; lifting on it splits the screen with a champagne sweep through the beads. Left alone, the words go first, the leaf is drawn back into the crease, and the last point of light dips into the hinge. A fast unfold is Concentrato: you want this one app big, so nothing is offered.",
            "Profile" to "Round is the capsule, its ends fully rounded. Slim is a lower, flatter slab with tighter corners: Bauhaus in its restraint, giving the screen back a few points.",
            "Live" to "Two ideas from the iPhone Duo's status column, taken only where a need puts them. Now playing gives the bar a new ability: the music that is playing, at the bar's outer end. The time and battery appear only when an app has hidden the status bar, because Samsung's own status bar cannot be moved, and a second clock beside it would be ornament no need put there. The waveform moves with the playing state, not the sound: the bar cannot hear the audio.",
            "Show on unfold" to "A bar out of sight is only found by remembering where you left it, and after a night folded nobody does. So with Hide or Trim, every unfold shows where the bar lives, then lets it rest again. There is no timer: it happens every time, so you always know what to expect. Leaving, the bar sinks into the edge it rests against, so every hide is a reminder of its place too.",
            "Recede" to "An In apps choice, and Concentrato for the bar. While you scroll the app beneath, the bar steps back to a faint presence, easing a little smaller, so what you are reading has the screen. It returns unhurried once you stop, and at once if you touch it.",
            "The entrance" to "After an unfold the bar does not simply appear. Once the screen is whole (Fold Motion tells the bar when its reveal has ended) the bar rises a little way from the edge it rests against on a long, soft ease, and its icons settle in from the middle outwards. No bounce: an invitation.",
            "One landing" to "Every switch drawn by the bar lands on one deceleration and stops exactly on the app's own window, pixel for pixel, so the hand-over to the live app is a cut you cannot see. Nothing overshoots and comes back. What you leave recedes into the bar's dark ground as the new app comes forward.",
            "Fuoco and Onda" to "The depth switches. The screen you are leaving falls out of focus behind the arriving app. Fuoco is a focus pull: the app rises soft from the icon and sharpens as it fills the screen. Onda opens as a circle from the icon, its rim a fine meniscus. Cycle within 700ms of the last switch and Concentrato makes each one quicker and shallower.",
            "Carosello" to "One UI's card carousel, redrawn to the mandate. The screen you leave lifts off as a card and slides aside; the new app follows in as a card, its icon first on the bar's dark glass and then its picture, and opens out to land exactly on its own window. One UI settles its cards on a spring; Carosello moves all three stages on one deceleration, overlapping so the eye reads one gesture, and nothing moves once it lands.",
            "Advanced tuning" to "One UI's floating taskbar lets you tune how it shows and hides. So does this bar: its starting length and height, the duration, and the spring's stiffness and damping, with a reaction delay, call sensitivity and holding time for Hide. Out of the box the spring is critically damped, so the bar arrives without a bounce; tune it lower and it will bounce, by your choice, not ours.",
            "Lama" to "The Alfa light line as a switch, and the bar's signature. Two points of light race out of the icon along the bar, drawing a fine champagne blade, and the slit opens hard behind them, uncovering the app in place. Each lip carries a thin line of light onto the app and a faint shadow onto the cover. The blade always runs along the bar, wherever it sits.",
            "No colour blocks" to "Until the bar has a picture of an app, its motion is carried by light over the bar's own dark glass, never a block of the app's colour. Pictures are kept privately in the app's own storage, so they survive a restart; secure screens such as banking apps are never kept.",
            "Reveal and Grow" to "Drawn by the bar, because One UI ignores Android's classic launch animations and plays its own task switch. Reveal: nothing scales; a window widens from the icon and uncovers the app in place. Grow: the whole app at its true proportions scales up out of the icon.",
            "No friction" to "Every motion but System launches the app with Android's own animation switched off. The instant you tap, the screen you are leaving is pictured and held still under the motion, so the new app is never glimpsed before its moment, and the hand-over waits until the app has drawn its real screen, never its splash.",
            "The active-app pill" to "Adaptive. It reads the glass beneath it, zone by zone, and takes whichever tone stands out: light champagne with a soft glow and a dark ring over dark glass, deep bronze with a light ring over light glass. It is a little longer and thicker than before, and it still travels between apps as a liquid. It lives in its own strip beneath the icon, with its ring and glow kept inside it, so it never touches the icon or the bar's rim, flat or upright.",
            "Two handles" to "With the hinge pair, each half has its own handle: the grid button and a grip of six dots. Hold either and slide to move that half alone.",
        )
        const val STALLO_SUB = "Move the bar, collapse it or change In apps while an app is in front, then tap Only in that app beside the bar. It goes back there every time that app comes forward, and to your usual place everywhere else. Holding the grid button offers the same"
        const val CORTESIA_SUB = "When the bar would cover one of an app's buttons, it slides along its edge until the button is clear. With no room to slide, it shrinks to its thin line and the button takes your touch. It reads where buttons sit, never their words. Not with Hide, which keeps the bar out of the way already"
        const val BUIO_SUB = "The bar sinks into its line of trim and dims, as the lights go down for the film. Pause, or swipe up where it sits, and it comes back. Not with Hide, which keeps it out of the picture already"
        const val ISOLA_SUB = "On the cover screen, a call, directions or music hang round the camera, where the bar never goes. Tap or pull down to open, push up to put away"
        const val CUCITURA_SUB = "While something plays, run a finger along the crease of the main screen: the lower third is volume, the upper third moves through the video or track. Turned on its side, left and right. A click at every step"
        val GUIDE = listOf(
            "Switching" to "Tap an app to switch to it. Hold an app for its menu: pin, pair and more.",
            "Moving the bar" to "Hold the grid button or the grip and slide. Let go near an edge and it docks, upright on the sides. Near the crease it centres on it. Throw it mostly off the screen to collapse it to a tab.",
            "Undo" to "Unpin an app, or take a recent app or a pair off the bar, and a small plaque beside the bar offers Undo for a few seconds. Tap it and it goes back exactly where it was.",
            "Finding an app" to "Tap the grid button, then Search apps. The first letters of any word will do, or initials, and a slip of the finger is forgiven. Enter opens the first one.",
            "Atrio, the home screen" to "A trial, under Home screen below. Slide up for all apps and down for your notifications. Hold an app to hide it, move it to another category or reach its shortcuts, or hold and carry it where you want it. Hold a widget to put it in the large place or choose another. Hold an empty part of the page for the wallpaper and the way back to your usual home.",
            "Split screen and pop-ups" to "Press an app and slide it out of the bar for a split screen, or to the centre for a pop-up. In the grid, hold, then slide.",
            "Above the bar" to "Hold an app and choose Open above the bar: it opens in a window that stops just short of the bar, so nothing sits under it, and the bar stays in full while you are there. With the bar at the top or a side, the menu says below or beside. Some apps may refuse and fill the screen as usual.",
            "Only in this app" to "Move the bar, collapse it or change In apps while an app is in front, and a small plaque beside the bar offers Only in that app for a few seconds. Tap it and that place and choice are kept for that app: the bar goes back there each time it comes forward, and everywhere else it is where it usually is. Changes made in that app afterwards stay its own. Hold the grid button for Only in this app at any time, or Back to usual place. The home screen always has the usual place.",
            "Cortesia" to "If the bar lies over one of an app's buttons, it steps aside by itself and goes back once the way is clear. Where buttons run the whole width, it waits as a thin line against the edge: touch the line and the bar opens, touch a button and the app gets it. Things that scroll never move the bar, because you can scroll them clear.",
            "Buio in sala" to "While a video plays full screen the bar is a faint line of trim. Pause the video and it comes back; or swipe up where it sits, and it sinks again after a few seconds untouched.",
            "Isola" to "On the cover screen, a small black glass hangs round the camera while there is a call, directions or music under way. Tap it, or pull it down, to open it; tap again or push up to close. A call that rings opens by itself. The broken tile is the gauge: lit pieces are the part of the track you have heard, or how near the next turn is. Slide along them, open, to move through a track. Touch the picture to open the app. With two things at once, tap the round mark or slide sideways to change over. Push it up when closed and it stays away until there is something new. Pull an open one further down for your notifications, which it sits in front of.",
            "Cucitura" to "The crease is a control while music or a video plays. Held upright, the lower third is volume and the upper third scrubs; on its side, the left third and the right. Up, or right, is always more. In a full-screen video just slide; anywhere else rest your finger on the crease until it clicks, then slide, so scrolling still works. Taps and flicks there are handed to the app beneath. If a player doesn't allow its place to be moved, only volume is there.",
            "Dittico" to "Split the screen between two apps, hold the grid button and save them as a pair. Then unfold slowly while either is in front, and tap its partner on the empty half to split the screen.",
            "Spia" to "Tap or hold the lamps for their lines, the person or app first. Tap a line to open it as its notification would; Clear puts a lamp out by clearing its notifications.",
            "Lume" to "Tap the ring to act: Cielo for rain, your calendar for the next event, the player for music. Tap a lit point to see what it holds. Hold it for why. Swipe it up or down off the bar and it says nothing more about that today.",
            "Icon packs" to "Icon Pack Studio packs need exporting with the free Icon Pack Studio Exporter before any app other than Smart Launcher can read them.",
        )
    }
}
