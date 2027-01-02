package com.fergusonconsultancy.foldtaskbar

import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import org.json.JSONArray
import org.json.JSONObject

/** What Atrio remembers (Job 52): his icons, which widget stands where, the categories and what is hidden. On the phone only. */
object HomeStore {
    fun of(c: Context): SharedPreferences = c.getSharedPreferences("fold_taskbar_atrio", Context.MODE_PRIVATE)

    private fun list(c: Context, key: String): List<String>? = of(c).getString(key, null)?.let { s ->
        runCatching { JSONArray(s).let { a -> List(a.length()) { a.getString(it) } } }.getOrNull() }
    private fun put(c: Context, key: String, v: Collection<String>) = of(c).edit().putString(key, JSONArray(v).toString()).apply()

    // ---- The icons on the home
    /** Null until they have been chosen once. */
    fun icons(c: Context): List<String>? = list(c, "icons")
    fun setIcons(c: Context, v: List<String>) = put(c, "icons", v.distinct())

    // ---- The widgets: the slot, and the number Android knows the widget by
    fun widget(c: Context, s: HomeRules.Slot): Int? = of(c).getInt("widget_${s.name}", 0).takeIf { it != 0 }
    fun setWidget(c: Context, s: HomeRules.Slot, id: Int?) = of(c).edit().putInt("widget_${s.name}", id ?: 0).apply()
    /** Every size a slot has had, in dp, so a widget can be ready for both screens at once. The newest eight. */
    fun sizes(c: Context, s: HomeRules.Slot): List<String> = list(c, "sizes_${s.name}") ?: emptyList()
    fun addSize(c: Context, s: HomeRules.Slot, v: String): Boolean {
        val now = sizes(c, s); if (v in now) return false
        put(c, "sizes_${s.name}", (now + v).takeLast(8)); return true
    }

    // ---- Categories and hidden apps
    fun hidden(c: Context): Set<String> = list(c, "hidden")?.toSet() ?: emptySet()
    fun setHidden(c: Context, pkg: String, on: Boolean) = put(c, "hidden", if (on) hidden(c) + pkg else hidden(c) - pkg)
    /** His own choice for an app, over what [HomeRules.category] would say. */
    fun filed(c: Context): Map<String, String> = of(c).getString("filed", null)?.let { s ->
        runCatching { JSONObject(s).let { j -> j.keys().asSequence().associateWith { j.getString(it) } } }.getOrNull() } ?: emptyMap()
    fun file(c: Context, pkg: String, to: String?) {
        val j = JSONObject(filed(c)); if (to == null) j.remove(pkg) else j.put(pkg, to); of(c).edit().putString("filed", j.toString()).apply() }
    fun ownCategories(c: Context): List<String> = list(c, "own") ?: emptyList()
    fun addCategory(c: Context, name: String) = put(c, "own", (ownCategories(c) + name).distinct())

    fun categoryOf(c: Context, pkg: String, filed: Map<String, String> = filed(c)): String = filed[pkg] ?: HomeRules.category(pkg,
        runCatching { c.packageManager.getApplicationInfo(pkg, 0).category }.getOrDefault(-1))

    var byLetter: (Context) -> Boolean = { of(it).getBoolean("letters", false) }
    fun setByLetter(c: Context, v: Boolean) = of(c).edit().putBoolean("letters", v).apply()

    // ---- What he opens most, so search puts it first
    fun used(c: Context, pkg: String) { val k = "used_$pkg"; of(c).edit().putInt(k, of(c).getInt(k, 0) + 1).apply() }
    fun uses(c: Context, pkg: String) = of(c).getInt("used_$pkg", 0)

    // ---- Opening safely: see HomeRules.standAside
    fun failed(c: Context) = of(c).getInt("starting", 0)
    /** Written at once, not in the background: a crash a moment later must find it. */
    fun starting(c: Context, n: Int) { of(c).edit().putInt("starting", n).commit() }

    // ---- Whether Android may offer Atrio as a home app at all. Off until he tries it
    fun component(c: Context) = ComponentName(c, HomeActivity::class.java)
    fun offered(c: Context) = c.packageManager.getComponentEnabledSetting(component(c)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    fun offer(c: Context, on: Boolean) = c.packageManager.setComponentEnabledSetting(component(c),
        if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
    fun isHome(c: Context) = c.getSystemService(android.app.role.RoleManager::class.java)?.isRoleHeld(android.app.role.RoleManager.ROLE_HOME) == true
}

/** Which apps have something waiting, from the notification access the lamps already use. In memory only. */
object Dots {
    @Volatile var on: Set<String> = emptySet(); private set
    var changed: (() -> Unit)? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    fun see(shown: Array<android.service.notification.StatusBarNotification>?) {
        val now = shown?.filter { it.isClearable && it.notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY == 0 }?.map { it.packageName }?.toSet() ?: emptySet()
        if (now != on) { on = now; main.post { changed?.invoke() } }
    }
}
