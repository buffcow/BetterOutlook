package io.github.buffcow.betteroutlook.hook.translation.ui

import android.content.Context
import android.view.Gravity
import android.view.Menu
import android.widget.Button
import android.widget.PopupMenu
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.translation.language.TranslationLanguage
import io.github.buffcow.betteroutlook.resource.ModuleResources
import io.github.buffcow.betteroutlook.resource.dp
import io.github.buffcow.betteroutlook.resource.outlookResourceId

/**
 * Anchors a single-choice menu to the target language name and chevron.
 * Only the settings dialog offers the automatic option. Message actions use concrete targets.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/24 17:46</p>
 */
internal class LanguagePicker(
    context: Context,
    private val strings: ModuleResources,
    private val allowAutomatic: Boolean,
) {
    private var popup: PopupMenu? = null
    val button = context.translationButton("TextAppearance.Outlook.Body2", padding = 4).apply {
        val icon = context.outlookResourceId("ic_fluent_chevron_down_20_regular", "drawable")
        val arrow = context.getDrawable(if (icon == 0) android.R.drawable.arrow_down_float else icon)
        arrow?.setBounds(0, 0, context.dp(16), context.dp(16))
        setCompoundDrawablesRelative(null, null, arrow, null)
        compoundDrawablePadding = context.dp(4)
        compoundDrawableTintList = textColors
    }

    private fun automaticLabel() = strings.getString(
        R.string.translation_target_auto, TranslationLanguage.automatic(button.context).nativeName,
    )

    fun display(language: TranslationLanguage?) = with(button) {
        text = language?.nativeName ?: automaticLabel()
        contentDescription = strings.getString(R.string.translation_target_description, text)
    }

    fun show(selected: TranslationLanguage?, select: (TranslationLanguage?) -> Unit) {
        popup?.dismiss()
        popup = PopupMenu(button.context, button, Gravity.START).apply {
            fun addChoice(language: TranslationLanguage?, title: String) {
                menu.add(1, Menu.NONE, Menu.NONE, title).apply {
                    isChecked = selected == language
                    setOnMenuItemClickListener {
                        if (selected != language) select(language)
                        true
                    }
                }
            }
            if (allowAutomatic) addChoice(null, automaticLabel())
            TranslationLanguage.entries.forEach { addChoice(it, it.nativeName) }
            menu.setGroupCheckable(1, true, true)
            setOnDismissListener { if (popup === it) popup = null }
            show()
        }
    }

    fun dispose() {
        popup?.dismiss()
        button.setOnClickListener(null)
    }
}

internal fun Context.translationButton(appearance: String, padding: Int) =
    Button(this, null, android.R.attr.borderlessButtonStyle).apply {
        val style = context.outlookResourceId(appearance, "style")
        if (style != 0) setTextAppearance(style) else textSize = 14f
        isAllCaps = false
        isSingleLine = false
        minWidth = context.dp(48)
        minHeight = context.dp(48)
        setPaddingRelative(context.dp(padding), 0, context.dp(padding), 0)
    }
