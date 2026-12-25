package io.github.buffcow.betteroutlook.hook.translation.ui

import android.content.Context
import android.widget.TextView
import androidx.annotation.ColorInt
import io.github.buffcow.betteroutlook.resource.outlookColor
import io.github.buffcow.betteroutlook.resource.outlookErrorColor

/**
 * Displays translation bar and settings feedback using Outlook's light and dark status colors.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/24 15:47</p>
 */
internal class TranslationStatusView(context: Context) : TextView(context) {
    var collapseEmpty = false
    private val normalColor = context.outlookColor("foreground_2") ?: currentTextColor
    private val successColor = context.outlookColor("success_foreground_1") ?: normalColor
    private val failureColor = context.outlookErrorColor ?: normalColor

    init {
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }

    fun clear() = info("")

    fun info(message: String) = show(message, normalColor)

    fun success(message: String) = show(message, successColor)

    fun failure(message: String) = show(message, failureColor)

    private fun show(message: String, @ColorInt color: Int) {
        if (collapseEmpty) visibility = if (message.isEmpty()) GONE else VISIBLE
        setTextColor(color)
        text = message
    }
}
