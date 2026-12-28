package io.github.buffcow.betteroutlook.hook.translation.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.text.Layout
import android.util.TypedValue
import android.view.Gravity
import android.view.Menu
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.translation.engine.TranslationProvider
import io.github.buffcow.betteroutlook.hook.translation.language.TranslationLanguage
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationFailure
import io.github.buffcow.betteroutlook.resource.ModuleResources
import io.github.buffcow.betteroutlook.resource.dp
import io.github.buffcow.betteroutlook.resource.outlookColor
import io.github.buffcow.betteroutlook.resource.outlookResourceId
import kotlin.math.ceil

/**
 * An accessible translation action and message-specific options styled with Outlook's Fluent resources.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/23 15:14</p>
 */
internal class TranslationBar(context: Context) : LinearLayout(context) {
    private val strings = ModuleResources.from(context)
    private val accent = context.outlookColor("brand_foreground_1") ?: TextView(context).currentTextColor
    private val label = TextView(context).apply {
        val style = context.outlookResourceId("TextAppearance.Outlook.Body2", "style")
        if (style != 0) setTextAppearance(style) else textSize = 14f
    }
    private var engineTitle = ""
    private val feedback = TranslationStatusView(context).apply {
        visibility = GONE
        textSize = 13f
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setPaddingRelative(context.dp(14), 0, context.dp(14), context.dp(10))
        setLineSpacing(context.dp(2).toFloat(), 1f)
        val icon = context.outlookResourceId("ic_fluent_error_circle_20_regular", "drawable")
        if (icon != 0) {
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
            compoundDrawablePadding = context.dp(10)
        }
    }
    private val targetPicker = LanguagePicker(context, strings, allowAutomatic = false)
    private val action = context.translationButton("TextAppearance.Outlook.Body2Strong", padding = 8).apply {
        setTextColor(accent)
    }
    private val actionWidth = with(action) {
        val titles = listOf(
            R.string.translation_translate, R.string.translation_cancel,
            R.string.translation_retry, R.string.translation_show_original,
        )
        val widest = titles.maxOf { Layout.getDesiredWidth(strings[it], paint) }
        maxOf(minWidth, ceil(widest).toInt() + compoundPaddingLeft + compoundPaddingRight)
    }
    private val options = ImageButton(context, null, android.R.attr.borderlessButtonStyle).apply {
        contentDescription = strings[R.string.translation_options]
        val icon = context.outlookResourceId("ic_fluent_more_horizontal_24_regular", "drawable")
        setImageResource(if (icon == 0) android.R.drawable.ic_menu_more else icon)
        imageTintList = ColorStateList.valueOf(accent)
    }
    private val counter = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextColor(accent)
        maxLines = 1
        fontFeatureSettings = "tnum"
        setAutoSizeTextTypeUniformWithConfiguration(8, 13, 1, TypedValue.COMPLEX_UNIT_SP)
        visibility = GONE
    }
    private var popup: PopupMenu? = null

    init {
        orientation = VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = context.dp(8).toFloat()
            setColor(accent.withAlpha(18))
        }

        // Give feedback the full width below the controls. Its length must never change
        // the language picker's position or the button widths.
        val controls = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            minimumHeight = context.dp(48)
            setPaddingRelative(context.dp(12), 0, 0, 0)
        }
        addView(controls, MATCH_PARENT, WRAP_CONTENT)
        addView(feedback, MATCH_PARENT, WRAP_CONTENT)
        val icon = context.outlookResourceId("ic_fluent_local_language_24_regular", "drawable")
        if (icon != 0) {
            controls.addView(ImageView(context).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(accent)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LayoutParams(context.dp(22), context.dp(22)).apply { marginEnd = context.dp(10) })
        }
        val details = object : LinearLayout(context) {
            private val separator = TextView(context).apply {
                text = " · "
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }

            init {
                gravity = Gravity.CENTER_VERTICAL
                addView(label, WRAP_CONTENT, WRAP_CONTENT)
                addView(separator, WRAP_CONTENT, WRAP_CONTENT)
                addView(targetPicker.button, WRAP_CONTENT, WRAP_CONTENT)
            }

            // Reserve room for the action and overflow menu. Stack long names instead of clipping the chevron.
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val available = MeasureSpec.getSize(widthMeasureSpec)
                val stacked = label.textWidth() + separator.textWidth() + targetPicker.button.textWidth() > available
                // On narrow screens align the engine with the text inside the language button.
                with(label.layoutParams as LayoutParams) {
                    marginStart = if (stacked) targetPicker.button.paddingStart else 0
                    topMargin = if (stacked) context.dp(8) else 0
                }
                orientation = if (stacked) VERTICAL else HORIZONTAL
                separator.visibility = if (stacked) GONE else VISIBLE
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }

            private fun TextView.textWidth() = maxOf(
                minWidth.toFloat(), Layout.getDesiredWidth(text, paint) + compoundPaddingLeft + compoundPaddingRight,
            )
        }
        with(controls) {
            addView(details, LayoutParams(0, WRAP_CONTENT, 1f))
            addView(action, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            // Batch digits occupy the disabled menu's fixed slot. Never measure them as part
            // of the engine label, which could stack the language picker halfway through a job.
            addView(FrameLayout(context).apply {
                addView(options)
                addView(counter)
            }, context.dp(48), context.dp(48))
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Large fonts can make "Show original" consume the entire row on a narrow screen.
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            val limit = maxOf(context.dp(48), MeasureSpec.getSize(widthMeasureSpec) / 3)
            with(action) {
                val reserved = minOf(actionWidth, limit)
                if (minWidth != reserved) minWidth = reserved
                if (maxWidth != limit) maxWidth = limit
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    fun display(provider: TranslationProvider<*>, target: TranslationLanguage, translated: Boolean) {
        targetPicker.display(target)
        with(strings) {
            engineTitle = get(provider.title)
            with(label) {
                val widest = maxOf(
                    Layout.getDesiredWidth(engineTitle, paint),
                    Layout.getDesiredWidth(strings[R.string.translation_loading], paint),
                )
                minWidth = ceil(widest).toInt() + compoundPaddingLeft + compoundPaddingRight
            }
            val button = if (translated) R.string.translation_show_original else R.string.translation_translate
            show(engineTitle, get(button))
        }
    }

    fun onAction(click: () -> Unit) = action.setOnClickListener { click() }

    fun onTarget(open: () -> Unit) = targetPicker.button.setOnClickListener { open() }

    fun showTargets(target: TranslationLanguage, select: (TranslationLanguage) -> Unit) {
        targetPicker.show(target) { it?.let(select) }
    }

    fun onOptions(open: () -> Unit) = options.setOnClickListener { open() }

    fun showOptions(
        provider: TranslationProvider<*>,
        bilingual: Boolean,
        configured: (TranslationProvider<*>) -> Boolean,
        selectEngine: (TranslationProvider<*>) -> Unit,
        selectMode: (Boolean) -> Unit,
        showOriginal: (() -> Unit)?,
        openSettings: () -> Unit,
    ) {
        popup?.dismiss()
        popup = PopupMenu(context, options, Gravity.END).apply {
            with(menu) {
                setGroupDividerEnabled(true)
                TranslationProvider.entries.forEach { item ->
                    val available = configured(item)
                    val title = with(strings) {
                        val name = get(item.title)
                        if (available) name else getString(R.string.translation_engine_unconfigured, name)
                    }
                    add(1, Menu.NONE, Menu.NONE, title).apply {
                        isEnabled = available
                        isChecked = item == provider
                        setOnMenuItemClickListener {
                            selectEngine(item)
                            true
                        }
                    }
                }
                setGroupCheckable(1, true, true)
                add(2, Menu.NONE, Menu.NONE, strings[R.string.translation_only]).apply {
                    isChecked = !bilingual
                    setOnMenuItemClickListener {
                        selectMode(false)
                        true
                    }
                }
                add(2, Menu.NONE, Menu.NONE, strings[R.string.translation_bilingual]).apply {
                    isChecked = bilingual
                    setOnMenuItemClickListener {
                        selectMode(true)
                        true
                    }
                }
                setGroupCheckable(2, true, true)
                if (showOriginal != null) {
                    add(3, Menu.NONE, Menu.NONE, strings[R.string.translation_show_original]).apply {
                        setOnMenuItemClickListener {
                            showOriginal()
                            true
                        }
                    }
                }
                add(4, Menu.NONE, Menu.NONE, strings[R.string.translation_settings]).setOnMenuItemClickListener {
                    openSettings()
                    true
                }
            }
            setOnDismissListener { if (popup === it) popup = null }
            show()
        }
    }

    fun dispose() {
        popup?.dismiss()
        targetPicker.dispose()
        options.setOnClickListener(null)
        action.setOnClickListener(null)
    }

    fun loading() {
        with(strings) { show(get(R.string.translation_loading), get(R.string.translation_cancel)) }
        targetPicker.button.isEnabled = false
        options.isEnabled = false
    }

    fun progress(done: Int, total: Int) {
        if (total <= 1) return
        options.visibility = INVISIBLE
        with(counter) {
            text = strings.getString(R.string.translation_progress, done, total)
            visibility = VISIBLE
        }
    }

    fun failure(error: TranslationFailure, partial: Boolean = false) {
        val detail = error.description(strings)
        val message = if (partial) strings.getString(R.string.translation_partial, detail) else detail
        show(engineTitle, strings[R.string.translation_retry], message)
    }

    private fun show(title: String, button: String, message: String? = null) {
        counter.visibility = GONE
        with(options) {
            visibility = VISIBLE
            isEnabled = true
        }
        targetPicker.button.isEnabled = true
        label.text = title
        action.text = button
        with(feedback) {
            if (message == null) {
                visibility = GONE
                clear()
            } else {
                failure(message)
                compoundDrawableTintList = textColors
                visibility = VISIBLE
            }
        }
    }

    private fun Int.withAlpha(alpha: Int) = (this and 0x00ffffff) or (alpha shl 24)
}
