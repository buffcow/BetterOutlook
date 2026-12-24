package io.github.buffcow.betteroutlook.hook.translation.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.Menu
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.translation.engine.TranslationProvider
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationFailure
import io.github.buffcow.betteroutlook.resource.ModuleResources
import io.github.buffcow.betteroutlook.resource.dp
import io.github.buffcow.betteroutlook.resource.outlookColor
import io.github.buffcow.betteroutlook.resource.outlookErrorColor
import io.github.buffcow.betteroutlook.resource.outlookResourceId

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
    private val label = textView("TextAppearance.Outlook.Body2")
    private val normalColors = label.textColors
    private val errorColors = context.outlookErrorColor?.let { ColorStateList.valueOf(it) } ?: normalColors
    private val action = textView("TextAppearance.Outlook.Body2Strong").apply {
        setTextColor(accent)
        setPaddingRelative(context.dp(12), 0, 0, 0)
    }
    private val options = ImageButton(context, null, android.R.attr.borderlessButtonStyle).apply {
        contentDescription = strings[R.string.translation_options]
        val icon = context.outlookResourceId("ic_fluent_more_horizontal_24_regular", "drawable")
        setImageResource(if (icon == 0) android.R.drawable.ic_menu_more else icon)
        imageTintList = ColorStateList.valueOf(accent)
    }
    private var popup: PopupMenu? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.dp(48)
        setPaddingRelative(context.dp(12), 0, 0, 0)
        isFocusable = true
        val surface = GradientDrawable().apply {
            cornerRadius = context.dp(8).toFloat()
            setColor(accent.withAlpha(18))
        }
        background = RippleDrawable(ColorStateList.valueOf(accent.withAlpha(40)), surface, null)

        val icon = context.outlookResourceId("ic_fluent_local_language_24_regular", "drawable")
        if (icon != 0) {
            addView(ImageView(context).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(accent)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LayoutParams(context.dp(22), context.dp(22)).apply { marginEnd = context.dp(10) })
        }
        addView(label, LayoutParams(0, WRAP_CONTENT, 1f))
        addView(action, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        addView(options, context.dp(48), context.dp(48))
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    fun display(provider: TranslationProvider<*>, bilingual: Boolean, translated: Boolean) {
        with(strings) {
            val mode = if (bilingual) R.string.translation_bilingual else R.string.translation_simplified_chinese
            val button = if (translated) R.string.translation_show_original else R.string.translation_translate
            show(getString(R.string.translation_bar_title, get(provider.title), get(mode)), get(button))
        }
    }

    fun onOptions(open: () -> Unit) = options.setOnClickListener { open() }

    fun showOptions(
        provider: TranslationProvider<*>,
        bilingual: Boolean,
        configured: (TranslationProvider<*>) -> Boolean,
        selectEngine: (TranslationProvider<*>) -> Unit,
        selectMode: (Boolean) -> Unit,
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
            }
            setOnDismissListener { if (popup === it) popup = null }
            show()
        }
    }

    fun dispose() {
        popup?.dismiss()
        options.setOnClickListener(null)
        setOnClickListener(null)
    }

    fun loading() {
        with(strings) { show(get(R.string.translation_loading), get(R.string.translation_cancel)) }
        options.isEnabled = false
    }

    fun failure(error: TranslationFailure) =
        show(error.description(strings), strings[R.string.translation_retry], errorColors)

    private fun show(title: String, button: String, labelColors: ColorStateList = normalColors) {
        options.isEnabled = true
        with(label) {
            setTextColor(labelColors)
            text = title
        }
        action.text = button
        contentDescription = strings.getString(R.string.translation_bar_description, title, button)
    }

    private fun textView(style: String) = TextView(context).apply {
        val appearance = context.outlookResourceId(style, "style")
        if (appearance != 0) setTextAppearance(appearance) else textSize = 14f
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun Int.withAlpha(alpha: Int) = (this and 0x00ffffff) or (alpha shl 24)
}
