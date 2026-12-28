package io.github.buffcow.betteroutlook.hook.translation.ui.form

import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.annotation.StringRes
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.settings.ui.SettingsList
import io.github.buffcow.betteroutlook.hook.settings.ui.SettingsPalette
import io.github.buffcow.betteroutlook.hook.translation.engine.DeepLTranslatorEngine
import io.github.buffcow.betteroutlook.hook.translation.ui.TranslationStatusView
import io.github.buffcow.betteroutlook.resource.ModuleResources
import io.github.buffcow.betteroutlook.resource.dp
import java.text.NumberFormat
import kotlin.math.roundToInt

/**
 * Shows DeepL account usage and any separate key limit inside the credential card.
 * Refresh feedback stays separate from the editor's connection test and save status.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/28 11:42</p>
 */
internal class DeepLUsageView(
    context: Context,
    private val palette: SettingsPalette,
    private val strings: ModuleResources,
    private val onShown: () -> Unit,
    onRefresh: () -> Unit,
) : LinearLayout(context) {
    constructor(context: Context) : this(context, SettingsPalette(context), ModuleResources.from(context), {}, {})

    private val rows = SettingsList(context, palette, nested = true)
    private val numbers = NumberFormat.getIntegerInstance(resources.configuration.locales[0])
    private val refresh = rows.icon("arrow_sync").apply {
        if (drawable == null) setImageResource(android.R.drawable.ic_popup_sync)
        imageTintList = ColorStateList.valueOf(palette.accent)
        background = palette.circleRipple()
        contentDescription = strings[R.string.translation_deepl_refresh]
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        isFocusable = true
        val inset = context.dp(12)
        setPadding(inset, inset, inset, inset)
        setOnClickListener { onRefresh() }
    }
    private val spinner = ProgressBar(context, null, android.R.attr.progressBarStyleSmall).apply {
        visibility = GONE
        contentDescription = strings[R.string.translation_deepl_loading]
        indeterminateTintList = ColorStateList.valueOf(palette.accent)
        val inset = context.dp(14)
        setPadding(inset, inset, inset, inset)
    }
    private val status = TranslationStatusView(context).apply {
        textSize = 13f
        collapseEmpty = true
        clear()
    }
    private val used = metric(R.string.translation_deepl_used)
    private val limit = metric(R.string.translation_deepl_limit)
    private val remaining = metric(R.string.translation_deepl_remaining)
    private val gauge = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 10_000
        progressBackgroundTintList = ColorStateList.valueOf(palette.divider)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val keyUsage = rows.label("", "Body2", 13f, palette.secondary)

    init {
        orientation = VERTICAL
        visibility = GONE
        val hairline = maxOf(1, (resources.displayMetrics.density * 0.5f).roundToInt())
        addView(View(context).apply { setBackgroundColor(palette.divider) }, LayoutParams(MATCH_PARENT, hairline).apply {
            topMargin = context.dp(14)
        })
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            val title = rows.label(strings[R.string.translation_deepl_usage], "Body2Strong", 13f, palette.secondary)
            title.isAccessibilityHeading = true
            addView(title, LayoutParams(0, WRAP_CONTENT, 1f))
            addView(refresh, context.dp(48), context.dp(48))
            addView(spinner, context.dp(48), context.dp(48))
        }, MATCH_PARENT, WRAP_CONTENT)
        addView(status, MATCH_PARENT, WRAP_CONTENT)
        with(rows) {
            visibility = GONE
            addView(gauge, MATCH_PARENT, context.dp(12))
            addView(keyUsage, MATCH_PARENT, WRAP_CONTENT)
        }
        addView(rows, MATCH_PARENT, WRAP_CONTENT)
    }

    private fun metric(@StringRes label: Int): TextView {
        val value = rows.label("", "Body1", 15f, palette.primary).apply {
            gravity = Gravity.END
            fontFeatureSettings = "tnum"
        }
        rows.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(32)
            isScreenReaderFocusable = true
            addView(rows.label(strings[label], "Body2", 14f, palette.secondary), LayoutParams(0, WRAP_CONTENT, 1f))
            addView(value, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = context.dp(8) })
        }, MATCH_PARENT, WRAP_CONTENT)
        return value
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) onShown()
    }

    fun updateRefresh(enabled: Boolean, loading: Boolean) {
        spinner.visibility = if (loading) VISIBLE else GONE
        with(refresh) {
            visibility = if (loading) GONE else VISIBLE
            isEnabled = enabled && !loading
            alpha = if (isEnabled) 1f else 0.45f
        }
        if (loading) status.clear()
    }

    fun clear() {
        status.clear()
        rows.visibility = GONE
    }

    fun failure(reason: String) {
        rows.visibility = GONE
        status.failure(strings.getString(R.string.translation_deepl_usage_error, reason))
    }

    fun display(usage: DeepLTranslatorEngine.Usage) {
        status.clear()
        used.text = numbers.format(usage.used)
        val cap = usage.limit
        limit.text = cap?.let(numbers::format) ?: strings[R.string.translation_deepl_unlimited]
        val bounded = if (cap == null) GONE else VISIBLE
        (remaining.parent as View).visibility = bounded
        gauge.visibility = bounded
        if (cap != null) {
            remaining.text = numbers.format((cap - usage.used).coerceAtLeast(0))
            with(gauge) {
                val exhausted = usage.used >= cap
                progressTintList = ColorStateList.valueOf(if (exhausted) palette.danger else palette.accentFill)
                progress = if (exhausted) max else (usage.used.toDouble() / cap * max).roundToInt()
            }
        }
        with(keyUsage) {
            if (usage.keyUsed != null && usage.keyLimit != null) {
                text = strings.getString(
                    R.string.translation_deepl_key_usage, numbers.format(usage.keyUsed), numbers.format(usage.keyLimit),
                )
                visibility = VISIBLE
            } else visibility = GONE
        }
        rows.visibility = VISIBLE
    }
}
