package com.fergusonconsultancy.foldtaskbar

import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Parcelable
import android.service.notification.StatusBarNotification
import java.util.concurrent.CopyOnWriteArrayList

/** A call, as its notification tells it. A button the notification doesn't carry is null, and isn't drawn. */
data class CallNews(
    val key: String, val pkg: String, val who: String, val face: Bitmap?, val ringing: Boolean, val since: Long,
    val answer: PendingIntent?, val decline: PendingIntent?, val end: PendingIntent?, val open: PendingIntent?,
)

/** Directions under way, as the map's notification tells them. */
data class NavNews(
    val key: String, val pkg: String, val reach: IsolaRules.Reach?, val words: String, val eta: String,
    val turn: IsolaRules.Turn?, val arrow: Bitmap?, val end: PendingIntent?, val open: PendingIntent?,
)

/**
 * What Isola hears from the notifications showing, through the access now playing and Spia already
 * have. Worked out afresh each time, in memory only: nothing is kept, written down or sent.
 */
object IsolaNews {
    @Volatile var calls: List<CallNews> = emptyList(); private set
    @Volatile var directions: List<NavNews> = emptyList(); private set
    private val watchers = CopyOnWriteArrayList<() -> Unit>()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    /** When each call was first seen under way, for one whose notification doesn't say. */
    private val answered = HashMap<String, Long>()
    private val said = HashSet<String>()

    fun watch(f: () -> Unit) { watchers += f }
    fun unwatch(f: () -> Unit) { watchers -= f }

    /** Any thread. */
    fun recompute(c: Context, shown: Array<StatusBarNotification>?) {
        val on = Prefs.isola(c) && shown != null
        val live = if (!on) emptyList() else shown!!.filter {
            it.packageName != c.packageName && !it.isClearable && it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0
        }
        val nextCalls = live.filter(::isCall).sortedByDescending { it.postTime }.map { call(c, it) }
        val nextNav = live.filter { it.notification.category == Notification.CATEGORY_NAVIGATION }.sortedByDescending { it.postTime }.map { nav(c, it) }
        synchronized(this) {
            answered.keys.retainAll(nextCalls.map { it.key }.toSet())
            said.retainAll(live.map { it.key }.toSet())
        }
        if (nextCalls.isEmpty() && nextNav.isEmpty() && calls.isEmpty() && directions.isEmpty()) return
        tell(nextCalls, nextNav)
    }

    /** Tests (debug builds, from the shell alone) put their own in here. */
    fun tell(c: List<CallNews>, n: List<NavNews>) {
        calls = c; directions = n
        main.post { watchers.forEach { runCatching { it() } } }
    }

    private fun isCall(s: StatusBarNotification) = s.notification.category == Notification.CATEGORY_CALL ||
        s.notification.extras?.getString(Notification.EXTRA_TEMPLATE)?.endsWith("CallStyle") == true

    @Suppress("DEPRECATION")
    private inline fun <reified T : Parcelable> Bundle.part(key: String): T? = runCatching { getParcelable<Parcelable>(key) as? T }.getOrNull()

    private fun call(c: Context, s: StatusBarNotification): CallNews {
        val n = s.notification; val x = n.extras ?: Bundle()
        // Android's own call style first; then the buttons by what they say
        var answer = x.part<PendingIntent>("android.answerIntent")
        var decline = x.part<PendingIntent>("android.declineIntent")
        var end = x.part<PendingIntent>("android.hangUpIntent")
        val styled = answer != null || decline != null || end != null
        n.actions?.forEach { a ->
            when (IsolaRules.verb(a.title?.toString())) {
                IsolaRules.Verb.ANSWER -> if (answer == null) answer = a.actionIntent
                IsolaRules.Verb.DECLINE -> if (decline == null) decline = a.actionIntent
                IsolaRules.Verb.END -> if (end == null) end = a.actionIntent
                null -> Unit
            }
        }
        val ringing = answer != null || x.getInt("android.callType", 0) == 1
        val person = x.part<Person>("android.callPerson")
        val who = (person?.name ?: x.getCharSequence(Notification.EXTRA_TITLE))?.toString()?.trim().orEmpty()
        val since = if (ringing) 0L else if (x.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) && n.`when` > 0) n.`when`
            else synchronized(this) { answered.getOrPut(s.key) { System.currentTimeMillis() } }
        // Once a call, for the first tries on the Fold: what it offered, never who it was
        if (synchronized(this) { said.add(s.key) }) EventLog.add(c, "Isola: a call from ${s.packageName}, ${if (styled) "call style" else "plain"}; " +
            listOfNotNull("answer".takeIf { answer != null }, "decline".takeIf { decline != null }, "end".takeIf { end != null }).joinToString().ifEmpty { "no buttons understood" })
        return CallNews(s.key, s.packageName, who.ifEmpty { "Call" }, picture(c, person?.icon ?: n.getLargeIcon()), ringing, since, answer, decline, end, n.contentIntent ?: n.fullScreenIntent)
    }

    private fun nav(c: Context, s: StatusBarNotification): NavNews {
        val n = s.notification; val x = n.extras ?: Bundle()
        fun line(k: String) = x.getCharSequence(k)?.toString()?.replace('\n', ' ')?.trim().orEmpty()
        val title = line(Notification.EXTRA_TITLE); val text = line(Notification.EXTRA_TEXT)
        val reach = IsolaRules.reach(title) ?: IsolaRules.reach(text)
        val words = listOf(title, text).map { if (reach != null) IsolaRules.without(it, reach.words) else it }.filter { it.isNotEmpty() }
        val end = n.actions?.firstOrNull { a -> a.title?.toString()?.lowercase()?.let { Regex("""\b(exit|end|stop)\b""").containsMatchIn(it) } == true }?.actionIntent
        if (synchronized(this) { said.add(s.key) }) EventLog.add(c, "Isola: directions from ${s.packageName}; ${if (reach != null) "distance read" else "no distance found"}, ${if (n.getLargeIcon() != null) "its own arrow" else "no arrow"}")
        return NavNews(s.key, s.packageName, reach, words.firstOrNull().orEmpty(), words.drop(1).firstOrNull() ?: line(Notification.EXTRA_SUB_TEXT),
            IsolaRules.turn(words.joinToString(" ")), picture(c, n.getLargeIcon()), end, n.contentIntent)
    }

    private fun picture(c: Context, i: Icon?): Bitmap? = i?.let {
        runCatching {
            val d = it.loadDrawable(c) ?: return null
            val px = (64 * c.resources.displayMetrics.density).toInt()
            val w = d.intrinsicWidth.coerceAtLeast(1); val h = d.intrinsicHeight.coerceAtLeast(1)
            val k = px / maxOf(w, h).toFloat()
            Bitmap.createBitmap((w * k).toInt().coerceAtLeast(1), (h * k).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).also { b ->
                d.setBounds(0, 0, b.width, b.height); d.draw(Canvas(b))
            }
        }.getOrNull()
    }
}
