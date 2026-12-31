package com.fergusonconsultancy.foldtaskbar

import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

/**
 * Fluido (18 Nov 2026): Nodo's knots that wait for an app ("next time I open Spotify, add the
 * album"). The bar already sees the app in front; Nodo lists the apps its knots wait for (packages
 * only, never the words), and the bar tells Nodo when one of those comes to the front. Nothing is
 * sent for any other app, and nothing at all without Nodo installed.
 *
 * Spiegato (31 Dec 2026): a knot can also wait for the phone to be opened after a while folded. Nodo
 * lists that as one more row ([UNFOLD]), and only then is it told, with how long the phone was folded.
 */
class NodoCues(context: Context) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    @Volatile private var waiting: Set<String> = emptySet()
    private var last: String? = null

    private val observer = object : ContentObserver(main) { override fun onChange(self: Boolean) = read() }

    fun start() {
        runCatching { app.contentResolver.registerContentObserver(URI, true, observer) }
        read()
    }

    fun stop() { runCatching { app.contentResolver.unregisterContentObserver(observer) } }

    private fun read() = io.execute {
        waiting = runCatching {
            app.contentResolver.query(URI, null, null, null, null)?.use { c ->
                buildSet { while (c.moveToNext()) add(c.getString(0)) }
            }
        }.getOrNull() ?: emptySet()
    }

    /** The app in front, as the bar sees it. Tells Nodo once each time a waited-for app comes forward. */
    fun front(pkg: String) {
        if (pkg == last) return
        last = pkg
        if (pkg !in waiting) return
        // Through Nodo's provider, where it can tell who is calling (24 Dec 2026); a Nodo from before
        // that answers nothing there, and hears the broadcast instead
        io.execute {
            val heard = runCatching { app.contentResolver.call(URI, FRONT, pkg, null) }.getOrNull() != null
            if (!heard) runCatching { app.sendBroadcast(Intent(ACTION).setPackage(NODO).putExtra("app", pkg)) }
        }
        EventLog.add(app, "Told Nodo: ${pkg.substringAfterLast('.')} opened")
    }

    /** The phone is open and in use after [ms] folded. Asked behind any read still on its way, so a knot just tied counts. */
    fun unfolded(ms: Long) = io.execute {
        if (UNFOLD !in waiting) return@execute
        val heard = runCatching { app.contentResolver.call(URI, UNFOLD, ms.toString(), null) }.getOrNull() != null
        EventLog.add(app, (if (heard) "Told Nodo: opened after " else "Nodo didn't answer: opened after ") + "${ms / 60_000} min folded")
    }

    companion object {
        const val NODO = "com.cerniera.nodo"
        const val ACTION = "com.cerniera.nodo.CUE"
        /** The provider's call: an app Nodo waits for has come to the front. */
        const val FRONT = "front"
        /** Both the row that says a knot waits for the next unfold, and the provider's call when it comes. */
        const val UNFOLD = "unfold"
        val URI: Uri = Uri.parse("content://com.cerniera.nodo.cues/apps")
    }
}
