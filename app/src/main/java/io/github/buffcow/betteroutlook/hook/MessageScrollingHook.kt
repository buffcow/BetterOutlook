package io.github.buffcow.betteroutlook.hook

import android.view.View
import android.webkit.WebView
import io.github.buffcow.betteroutlook.extension.findMethod
import io.github.buffcow.betteroutlook.extension.invokeUnwrapped
import io.github.buffcow.betteroutlook.hook.settings.FeatureSettings
import io.github.buffcow.betteroutlook.logDebug
import io.github.buffcow.betteroutlook.logError

/**
 * Restores nested dragging and flinging when a scrollable message is shorter than the reading pane.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/24 14:55</p>
 */
internal class MessageScrollingHook(
    private val loader: ClassLoader,
    private val hooks: HookRegistry,
    private val featureSettings: FeatureSettings,
) : HookInstaller() {

    override fun install() {
        val listType = loader.loadClass("${SCROLLING}NestedScrollingRecyclerView")
        val bodyType = loader.loadClass("${SCROLLING}NestedScrollingMessageRenderingWebViewV2")
        val start = bodyType.getDeclaredMethod("startNestedScroll", Integer.TYPE)
        val remaining = bodyType.findMethod("getRemainingScrollRange")
        val update = bodyType.findMethod("updateHeight", Integer.TYPE)
        val detector = bodyType.findMethod("getGestureDetector")
        val zoomed = detector.returnType.findMethod("isWebViewZoomed")

        fun WebView.fitReadingPane() {
            if (!isAttachedToWindow || height <= 0 || layoutParams?.height != height) return
            if (!canScrollVertically(1) && !canScrollVertically(-1)) return
            val list = generateSequence(parent) { it.parent }.firstOrNull(listType::isInstance) as? View ?: return
            val gap = list.height - height
            if (gap <= 0 || !featureSettings.fixMessageScrolling) return
            val gestures = detector.invokeUnwrapped(this)
            if (gestures != null && zoomed.invokeUnwrapped(gestures) == true) return

            // Outlook stops lifting the header when the body's bottom reaches the list's bottom.
            // It also skips flings into bodies shorter than the list. Use the actual scroll range
            // so short messages never gain empty space and the cached render height stays intact.
            val overflow = scrollY + (remaining.invokeUnwrapped(this) as Int)
            if (overflow <= 0) return
            val adjusted = update.invokeUnwrapped(this, height + minOf(gap, overflow))
            logDebug("Adjusted message viewport from $height to $adjusted px")
        }

        // Outlook starts vertical nested scrolling on ACTION_DOWN, before the first drag delta.
        hooks.intercept("mail.scrolling.fitBody", start) { chain ->
            val started = chain.proceed()
            val axes = chain.args[0] as Int
            if (started == true && (axes and View.SCROLL_AXIS_VERTICAL) != 0) {
                runCatching { (chain.thisObject as? WebView)?.fitReadingPane() }
                    .onFailure { logError("Unable to adjust message scrolling", it) }
            }
            started
        }
        logDebug("Installed message scrolling fix")
    }

    private companion object {
        const val SCROLLING = "com.microsoft.office.outlook.scrolling."
    }
}
