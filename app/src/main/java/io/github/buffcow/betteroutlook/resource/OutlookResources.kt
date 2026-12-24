/**
 * Resolves resources owned by the installed Outlook application.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/23 17:19</p>
 */
package io.github.buffcow.betteroutlook.resource

import android.annotation.SuppressLint
import android.content.Context
import androidx.annotation.ColorInt
import kotlin.math.roundToInt

// Outlook IDs vary by version and are absent from the module's R class. Missing names return 0.
@SuppressLint("DiscouragedApi")
internal fun Context.outlookResourceId(name: String, type: String): Int =
    resources.getIdentifier(name, type, packageName)

@ColorInt
internal fun Context.outlookColor(name: String): Int? =
    outlookResourceId(name, "color").takeIf { it != 0 }?.let { getColor(it) }

@get:ColorInt
internal val Context.outlookErrorColor: Int? get() = outlookColor("danger_foreground_1")

internal fun Context.dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()
