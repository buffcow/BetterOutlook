package io.github.buffcow.betteroutlook.hook.translation.ui

import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver

/**
 * Keeps the bottom of a partially visible message in place when its translation changes
 * the row height above the reader. Tracks only the layout pass requested by the module.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/29 15:13</p>
 */
internal class MessageScrollAnchor(
    private val list: ViewGroup,
    private val body: View,
) : View.OnLayoutChangeListener, ViewTreeObserver.OnPreDrawListener {
    private var row: View? = null
    private var observer: ViewTreeObserver? = null
    private var shift = 0

    fun capture() {
        if (row != null) return
        var child = body
        var bodyTop = with(body) {
            if (!isAttachedToWindow) return
            top
        }
        while (true) {
            val parent = child.parent
            if (parent === list) break
            child = parent as? View ?: return
            bodyTop += with(child) { top - scrollY }
        }
        // Leave the header anchored when it is on screen, and long bodies to Outlook's
        // nested scrolling. Only the top row with its lower edge in view needs correction.
        val edge = child.bottom
        with(list) {
            if (paddingTop !in bodyTop..<edge || edge > height) return
            observer = viewTreeObserver.apply { addOnPreDrawListener(this@MessageScrollAnchor) }
        }
        row = child
        child.addOnLayoutChangeListener(this)
    }

    override fun onLayoutChange(
        view: View, left: Int, top: Int, right: Int, bottom: Int,
        oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int,
    ) {
        val start = list.paddingTop
        if (view !== row || oldTop >= start || oldBottom <= start) return
        if (right - left != oldRight - oldLeft) return
        // RecyclerView offsets children as the finger moves. Compare bounds within layout,
        // not across frames, and exclude any height change already absorbed by the list.
        val growth = (bottom - top) - (oldBottom - oldTop)
        shift += (bottom - oldBottom).coerceIn(minOf(0, growth), maxOf(0, growth))
    }

    override fun onPreDraw(): Boolean {
        val distance = shift
        val child = row
        clear()
        // Scrolling inside RecyclerView's layout callback would re-enter its layout manager.
        if (distance != 0 && child?.parent === list && body.isAttachedToWindow) {
            list.scrollBy(0, distance)
        }
        return true
    }

    fun clear() {
        observer?.takeIf { it.isAlive }?.removeOnPreDrawListener(this)
        observer = null
        row?.removeOnLayoutChangeListener(this)
        row = null
        shift = 0
    }
}
