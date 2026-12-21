package com.fergusonconsultancy.foldtaskbar

import android.content.Context
import android.content.SharedPreferences

/**
 * Stallo (21 Dec 2026): *a stall; a seat kept for someone.*
 *
 * Mechack: "Move the bar, collapse it or change how it shows while one app is in front, and
 * choose 'Only in this app': it goes back there every time that app comes forward, and to your
 * usual place everywhere else."
 *
 * Three things make up where the bar is and how it shows: its spots (where each capsule sits and
 * whether it stands upright), whether it is collapsed to a tab (and where along the edge), and
 * its In apps choice (Always, Hide, Recede, Trim). Those are the usual place. An app with a stall
 * keeps its own copy of all three. While it is in front, everything the bar reads and writes
 * about them is the stall's, so a stalled app is adjusted just as the usual place is, and the
 * adjustment stays its own.
 *
 * Choosing "Only in this app" after a change keeps the change for that app and puts the usual
 * place back exactly as it was before the change. The home screen and Fold Taskbar's own
 * settings never have a stall: they are where the usual place is set.
 *
 * Every rule lives over a [Store], so it is tested on the JVM without a phone (StalloRulesTest).
 */
object Stallo {

    /** The keys that make up a place: the spots of both shapes, the tab and the In apps choice. */
    const val COLLAPSED = "collapsed"
    const val PRESENCE = "presence"
    private const val SPOT = "spot_"
    const val APPS = "stallo_apps"
    /** In a stall, "expanded" has to be written down, or it would fall back to the usual tab. */
    private const val EXPANDED = "-"

    fun isPlaceKey(k: String) = k.startsWith(SPOT) || k == COLLAPSED || k == PRESENCE
    fun stallKey(pkg: String, base: String) = "stallo|$pkg|$base"

    /** The few things the rules need from storage. Shared preferences on the phone, a map in tests. */
    interface Store {
        fun get(k: String): String?
        fun put(k: String, v: String?)
        fun keys(): Set<String>
        fun apps(): Set<String>
        fun setApps(v: Set<String>)
    }

    private class PrefStore(val p: SharedPreferences) : Store {
        override fun get(k: String) = runCatching { p.getString(k, null) }.getOrNull()
        override fun put(k: String, v: String?) = p.edit().apply { if (v == null) remove(k) else putString(k, v) }.apply()
        override fun keys(): Set<String> = p.all.keys
        override fun apps(): Set<String> = p.getStringSet(APPS, null)?.toSet() ?: emptySet()
        override fun setApps(v: Set<String>) = p.edit().putStringSet(APPS, HashSet(v)).apply()
    }

    fun store(c: Context): Store = PrefStore(com.fergusonconsultancy.foldtaskbar.Prefs.of(c))

    /**
     * The app in front whose stall would apply, set by the bar on every scan. Null on the home
     * screen, in Fold Taskbar itself, and before anything has been seen.
     */
    @Volatile var front: String? = null

    /** Told, on the thread that made it, when a change to the usual place was made in front of [front]. */
    var offer: ((String) -> Unit)? = null

    /** The app the current offer is for, and the usual place as it was before its first change. */
    private var pending: String? = null
    private var before: Map<String, String?> = emptyMap()
    private var quiet = 0

    /** The stalled app in front, if there is one. */
    fun active(s: Store): String? = front?.takeIf { it in s.apps() }

    /** What the bar should read for [base]: the stall's value while a stalled app is in front. */
    fun read(s: Store, base: String): String? {
        val pkg = active(s) ?: return s.get(base)
        val v = s.get(stallKey(pkg, base))
        return when {
            base == COLLAPSED -> v?.takeIf { it != EXPANDED }
            // A spot the stall never had (the other shape) and an In apps choice it never had fall back to the usual
            v == null -> s.get(base)
            else -> v
        }
    }

    /** Writes [base]: into the stall while a stalled app is in front, otherwise into the usual place (and offers a stall). */
    fun write(s: Store, base: String, v: String?) {
        val pkg = active(s)
        if (pkg != null) {
            s.put(stallKey(pkg, base), if (base == COLLAPSED && v == null) EXPANDED else v)
            return
        }
        val f = front
        if (f != null && quiet == 0 && s.get(base) != v) {
            if (pending != f) { before = usual(s); pending = f }
            s.put(base, v)
            offer?.invoke(f)
            return
        }
        s.put(base, v)
    }

    /** The usual place, every key of it, as it stands. */
    private fun usual(s: Store): Map<String, String?> =
        (s.keys().filter { isPlaceKey(it) } + listOf(COLLAPSED, PRESENCE)).distinct().associateWith { s.get(it) }

    /** Changes made inside [block] never offer a stall (calling the bar back, resetting it). */
    fun <T> quietly(block: () -> T): T { quiet++; try { return block() } finally { quiet-- } }

    /** Whether the last change can still be kept for [pkg]. */
    fun offering(pkg: String) = pending == pkg

    /** The offer lapses: the change stays everywhere, as it always did. */
    fun expire() { pending = null; before = emptyMap() }

    /**
     * "Only in this app": [pkg] keeps the place the bar has now, and the usual place goes back
     * to how it was before the change that was offered (if any). Nothing moves on screen.
     */
    fun keep(s: Store, pkg: String) {
        if (pkg in s.apps()) return
        val now = usual(s)
        now.forEach { (k, v) -> s.put(stallKey(pkg, k), if (k == COLLAPSED && v == null) EXPANDED else v) }
        // The In apps choice the bar is using, even if it was never written (the default)
        if (now[PRESENCE] == null) s.put(stallKey(pkg, PRESENCE), defaultPresence)
        if (pending == pkg) {
            before.forEach { (k, v) -> s.put(k, v) }
            s.keys().filter { isPlaceKey(it) && it !in before }.forEach { s.put(it, null) }
        }
        s.setApps(s.apps() + pkg)
        expire()
    }

    /** Back to the usual place in [pkg]: its stall is cleared. */
    fun release(s: Store, pkg: String) {
        val prefix = "stallo|$pkg|"
        s.keys().filter { it.startsWith(prefix) }.forEach { s.put(it, null) }
        s.setApps(s.apps() - pkg)
        if (pending == pkg) expire()
    }

    /** The apps that keep their own place, for settings and the menu. */
    fun apps(s: Store): List<String> = s.apps().sorted()

    /** Recede is the bar's In apps choice until one is made (Prefs.presence). */
    var defaultPresence = "RECEDE"
}
