package com.fergusonconsultancy.foldtaskbar

import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.fergusonconsultancy.foldtaskbar.CortesiaRules.Box
import com.fergusonconsultancy.foldtaskbar.CortesiaRules.Button

/**
 * Cortesia's eyes (28 Dec 2026): where an app's buttons sit along the bar's edge, and nothing else.
 *
 * Of each thing on the screen it asks only: where is it, can it be seen, can it be tapped, does it
 * scroll. It never asks what a button says or is called (CortesiaRulesTest holds this file to that).
 * The places are used at once to seat the bar, held in memory until the next look, and never written
 * down or sent. It runs on a thread of its own, over the stretch of the edge the bar could
 * use and no more, and gives up after [MAX_MS] or [MAX_NODES] so a heavy page can't hold it.
 */
object Cortesia {

    class Look(val buttons: List<Button>, val asked: Int, val whole: Boolean)

    private const val MAX_NODES = 1200
    private const val MAX_MS = 180L

    /** The buttons in [windows] that touch any of [near]. [surface]: larger than this both ways, it is a page or a picture, not a button. */
    fun look(windows: List<AccessibilityWindowInfo>, near: List<Box>, surface: Int): Look {
        val walk = Walk(near, surface)
        val above = mutableListOf<Rect>()
        var silent = false
        // The top window first: what a dialog lies over can't be tapped, so it needs no courtesy
        windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.sortedByDescending { it.layer }.forEach { w ->
            val from = walk.found.size
            val root = runCatching { w.root }.getOrNull()
            if (root != null) {
                runCatching { walk.into(root, atEnd = false, depth = 0) }.onFailure { silent = true }
            } else silent = true
            if (above.isNotEmpty()) for (i in walk.found.indices.reversed()) if (i >= from) {
                val b = walk.found[i].box
                if (above.any { it.contains((b.l + b.r) / 2, (b.t + b.b) / 2) }) walk.found.removeAt(i)
            }
            above += Rect().also { w.getBoundsInScreen(it) }
        }
        return Look(walk.found.distinct(), walk.asked, !walk.spent && !silent)
    }

    private class Walk(private val near: List<Box>, private val surface: Int) {
        val found = mutableListOf<Button>()
        var asked = 0
        var spent = false
        private val until = SystemClock.uptimeMillis() + MAX_MS

        /** [atEnd]: inside a list with nothing further to scroll to, whose rows stay where they are. */
        fun into(n: AccessibilityNodeInfo, atEnd: Boolean, depth: Int) {
            if (depth > 60) return
            if (++asked > MAX_NODES || SystemClock.uptimeMillis() > until) { spent = true; return }
            if (!n.isVisibleToUser) return
            val r = Rect().also { n.getBoundsInScreen(it) }
            val box = Box(r.left, r.top, r.right, r.bottom)
            if (box.w > 0 && box.h > 0 && near.none { it.meets(box) }) return
            var row = atEnd
            when (list(n)) {
                // What scrolls can be scrolled clear: a list is never in the way while there is more of it
                Scroll.MORE -> return
                Scroll.END -> row = true
                Scroll.NONE -> Unit
            }
            if (n.isClickable && box.w > 0 && box.h > 0 && !(box.w > surface && box.h > surface)) {
                // Android keeps what it was last told of each thing; a button that counts is asked where it is now
                if (runCatching { n.refresh() }.getOrDefault(false) && n.isVisibleToUser) {
                    n.getBoundsInScreen(r)
                    val now = Box(r.left, r.top, r.right, r.bottom)
                    if (now.w > 0 && now.h > 0 && near.any { it.meets(now) }) found += Button(now, row)
                }
            }
            for (i in 0 until n.childCount) {
                if (spent) return
                val c = runCatching { n.getChild(i) }.getOrNull() ?: continue
                into(c, row, depth + 1)
            }
        }

        private enum class Scroll { NONE, MORE, END }

        /**
         * Whether [n] is a list or page that moves up and down, and whether there is more of it below.
         * One that turns sideways (a pager, a row of tabs) or flips whole pages keeps its buttons in
         * place, so what is inside it is read as if it were not there.
         */
        private fun list(n: AccessibilityNodeInfo): Scroll {
            val grid = n.collectionInfo
            if (!n.isScrollable) return if (grid != null && grid.rowCount > 1) Scroll.END else Scroll.NONE
            val can = n.actionList.map { it.id }.toSet()
            val down = android.R.id.accessibilityActionScrollDown in can
            val upDown = down || android.R.id.accessibilityActionScrollUp in can
            val sideways = !upDown && (android.R.id.accessibilityActionScrollLeft in can || android.R.id.accessibilityActionScrollRight in can)
            val pages = PAGES.any { it in can }
            val kind = n.className?.toString().orEmpty()
            if (sideways || pages || "ViewPager" in kind || "HorizontalScroll" in kind) return Scroll.NONE
            if (grid != null && grid.rowCount == 1 && grid.columnCount > 1) return Scroll.NONE
            return if (down || AccessibilityNodeInfo.ACTION_SCROLL_FORWARD in can) Scroll.MORE else Scroll.END
        }
    }

    private val PAGES = listOf(android.R.id.accessibilityActionPageUp, android.R.id.accessibilityActionPageDown,
        android.R.id.accessibilityActionPageLeft, android.R.id.accessibilityActionPageRight)
}
