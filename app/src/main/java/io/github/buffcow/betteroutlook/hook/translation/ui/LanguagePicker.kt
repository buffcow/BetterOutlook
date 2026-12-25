package io.github.buffcow.betteroutlook.hook.translation.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.text.Layout
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListPopupWindow
import android.widget.TextView
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.settings.ui.SettingsPalette
import io.github.buffcow.betteroutlook.hook.translation.language.TranslationLanguage
import io.github.buffcow.betteroutlook.resource.ModuleResources
import io.github.buffcow.betteroutlook.resource.dp
import io.github.buffcow.betteroutlook.resource.outlookResourceId
import kotlin.math.ceil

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
    private var popup: ListPopupWindow? = null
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

    fun label(language: TranslationLanguage?) = language?.nativeName ?: automaticLabel()

    fun display(language: TranslationLanguage?) = with(button) {
        text = label(language)
        contentDescription = strings.getString(R.string.translation_target_description, text)
    }

    fun show(
        selected: TranslationLanguage?,
        anchor: View = button,
        dropDownGravity: Int = Gravity.START,
        select: (TranslationLanguage?) -> Unit,
    ) {
        popup?.dismiss()
        val context = anchor.context
        val palette = SettingsPalette(context)
        val choices = buildList {
            if (allowAutomatic) add(null to automaticLabel())
            TranslationLanguage.entries.forEach { add(it to it.nativeName) }
        }
        val checkIconId = context.outlookResourceId("ic_fluent_checkmark_20_regular", "drawable")
        val adapter = object : ArrayAdapter<Pair<TranslationLanguage?, String>>(context, 0, choices) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = (convertView as? LinearLayout) ?: LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = context.dp(46)
                    setPaddingRelative(context.dp(16), context.dp(10), context.dp(16), context.dp(10))
                    addView(TextView(context).apply {
                        textSize = 15f
                        isSingleLine = true
                        ellipsize = TextUtils.TruncateAt.END
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(ImageView(context).apply {
                        if (checkIconId != 0) {
                            setImageResource(checkIconId)
                            imageTintList = ColorStateList.valueOf(palette.accent)
                        } else {
                            setImageDrawable(palette.checkmarkDrawable(context))
                        }
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, LinearLayout.LayoutParams(context.dp(20), context.dp(20)).apply {
                        marginStart = context.dp(12)
                    })
                }
                val item = choices[position]
                val isSelected = item.first == selected
                (row.getChildAt(0) as TextView).apply {
                    text = item.second
                    setTextColor(if (isSelected) palette.accent else palette.primary)
                    setTypeface(null, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
                }
                row.getChildAt(1).visibility = if (isSelected) View.VISIBLE else View.INVISIBLE
                return row
            }
        }
        val measurePaint = TextView(context).apply {
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
        }.paint
        val widest = choices.maxOf { Layout.getDesiredWidth(it.second, measurePaint) }
        val minWidth = context.dp(200)
        val maxWidth = minOf(context.dp(300), context.resources.displayMetrics.widthPixels - context.dp(32))
        val popupWidth = (ceil(widest).toInt() + context.dp(68)).coerceIn(minWidth, maxOf(minWidth, maxWidth))
        popup = ListPopupWindow(context).apply {
            anchorView = anchor
            isModal = true
            inputMethodMode = ListPopupWindow.INPUT_METHOD_NOT_NEEDED
            setDropDownGravity(dropDownGravity)
            setBackgroundDrawable(palette.popupBackground(context))
            setListSelector(palette.rowRipple())
            setContentWidth(popupWidth)
            height = ListPopupWindow.WRAP_CONTENT
            verticalOffset = context.dp(4)
            setAdapter(adapter)
            setOnItemClickListener { _, _, position, _ ->
                val choice = choices[position].first
                dismiss()
                if (selected != choice) select(choice)
            }
            setOnDismissListener { if (popup === this) popup = null }
            show()
            listView?.apply {
                divider = null
                cacheColorHint = Color.TRANSPARENT
                setPadding(0, context.dp(6), 0, context.dp(6))
                clipToPadding = false
            }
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
