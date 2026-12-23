package io.github.buffcow.betteroutlook.hook.translation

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
import io.github.buffcow.betteroutlook.hook.translation.TranslationConfig.Engine
import kotlin.math.roundToInt

/**
 * An accessible translation action and message-specific options styled with Outlook's Fluent resources.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/23 15:14</p>
 */
internal class TranslationBar(context: Context) : LinearLayout(context) {
    private val chinese = resources.configuration.locales[0]?.language == "zh"
    private val accent = resource("brand_foreground_1", "color").takeIf { it != 0 }
        ?.let { context.getColor(it) } ?: TextView(context).currentTextColor
    private val label = textView("TextAppearance.Outlook.Body2")
    private val action = textView("TextAppearance.Outlook.Body2Strong").apply {
        setTextColor(accent)
        setPaddingRelative(dp(12), 0, 0, 0)
    }
    private val options = ImageButton(context, null, android.R.attr.borderlessButtonStyle).apply {
        contentDescription = if (chinese) "翻译选项" else "Translation options"
        val icon = resource("ic_fluent_more_horizontal_24_regular", "drawable")
        setImageResource(if (icon == 0) android.R.drawable.ic_menu_more else icon)
        imageTintList = ColorStateList.valueOf(accent)
    }
    private var popup: PopupMenu? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(48)
        setPaddingRelative(dp(12), 0, 0, 0)
        isFocusable = true
        val surface = GradientDrawable().apply {
            cornerRadius = dp(8).toFloat()
            setColor(accent.withAlpha(18))
        }
        background = RippleDrawable(ColorStateList.valueOf(accent.withAlpha(40)), surface, null)

        val icon = resource("ic_fluent_local_language_24_regular", "drawable")
        if (icon != 0) {
            addView(ImageView(context).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(accent)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(10) })
        }
        addView(label, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(action, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        addView(options, dp(48), dp(48))
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    fun display(engine: Engine, bilingual: Boolean, translated: Boolean) {
        val name = when (engine) {
            Engine.OPEN_AI -> if (chinese) "AI 翻译" else "AI"
            Engine.MICROSOFT -> if (chinese) "微软翻译" else "Microsoft"
        }
        val mode = if (bilingual) bilingualLabel() else if (chinese) "简体中文" else "Simplified Chinese"
        val button = if (translated) {
            if (chinese) "查看原文" else "Show original"
        } else if (chinese) "翻译" else "Translate"
        show("$name · $mode", button)
    }

    fun onOptions(open: () -> Unit) = options.setOnClickListener { open() }

    fun showOptions(
        engine: Engine,
        bilingual: Boolean,
        configured: (Engine) -> Boolean,
        selectEngine: (Engine) -> Unit,
        selectMode: (Boolean) -> Unit,
    ) {
        popup?.dismiss()
        popup = PopupMenu(context, options, Gravity.END).apply {
            with(menu) {
                setGroupDividerEnabled(true)
                Engine.entries.forEach { item ->
                    val available = configured(item)
                    val suffix = if (available) "" else if (chinese) " · 未配置" else " · Not set up"
                    add(1, Menu.NONE, Menu.NONE, item.title(chinese) + suffix).apply {
                        isEnabled = available
                        isChecked = item == engine
                        setOnMenuItemClickListener {
                            selectEngine(item)
                            true
                        }
                    }
                }
                setGroupCheckable(1, true, true)
                add(2, Menu.NONE, Menu.NONE, if (chinese) "仅译文" else "Translation only").apply {
                    isChecked = !bilingual
                    setOnMenuItemClickListener {
                        selectMode(false)
                        true
                    }
                }
                add(2, Menu.NONE, Menu.NONE, bilingualLabel()).apply {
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

    private fun bilingualLabel() = if (chinese) "双语对照" else "Bilingual"

    fun loading() {
        show(if (chinese) "正在翻译…" else "Translating…", if (chinese) "取消" else "Cancel")
        options.isEnabled = false
    }

    fun failure(error: TranslationFailure) = show(error.description(chinese), if (chinese) "重试" else "Retry")

    private fun show(title: String, button: String) {
        options.isEnabled = true
        label.text = title
        action.text = button
        contentDescription = "$title, $button"
    }

    private fun textView(style: String) = TextView(context).apply {
        val appearance = resource(style, "style")
        if (appearance != 0) setTextAppearance(appearance) else textSize = 14f
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun resource(name: String, type: String) = resources.getIdentifier(name, type, context.packageName)

    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()

    private fun Int.withAlpha(alpha: Int) = (this and 0x00ffffff) or (alpha shl 24)
}
