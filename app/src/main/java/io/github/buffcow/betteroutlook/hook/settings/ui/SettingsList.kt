package io.github.buffcow.betteroutlook.hook.settings.ui

import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import androidx.annotation.StringRes
import io.github.buffcow.betteroutlook.resource.ModuleResources
import io.github.buffcow.betteroutlook.resource.dp
import io.github.buffcow.betteroutlook.resource.outlookResourceId
import kotlin.math.roundToInt

/**
 * Builds native settings rows inside grouped rounded cards with Outlook typography, Fluent icons
 * and semantic day/night colors. A single accessible target owns both the label and trailing control.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/25 17:30</p>
 */
internal class SettingsList(
    context: Context,
    val palette: SettingsPalette,
    private val nested: Boolean,
) : LinearLayout(context) {
    constructor(context: Context) : this(context, SettingsPalette(context), false)

    val strings by lazy { ModuleResources.from(context) }
    val canvasColor get() = palette.canvas
    val surface get() = palette.surface
    val primary get() = palette.primary
    val secondary get() = palette.secondary
    val accent get() = palette.accent
    private val inset = context.dp(16)
    private val bindings = mutableListOf<() -> Unit>()
    private val dividerGroups = mutableListOf<List<Pair<View, View?>>>()
    private var currentCard: LinearLayout? = null
    private var currentGroup: MutableList<Pair<View, View?>>? = null
    private var hasContent = false
    private var nextCardTopMargin = 12

    init {
        orientation = VERTICAL
        if (!nested) setPadding(0, context.dp(8), 0, context.dp(24))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (nested) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        } else {
            val width = minOf(MeasureSpec.getSize(widthMeasureSpec), context.dp(720))
            super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec)
        }
    }

    fun sublist(): SettingsList = SettingsList(context, palette, nested = true)

    fun bind(update: () -> Unit) {
        bindings.add(update)
        update()
    }

    fun refresh() {
        bindings.forEach { it() }
        dividerGroups.forEach { entries ->
            var seenVisible = false
            entries.forEach { (row, divider) ->
                val isVisible = row.visibility == VISIBLE
                divider?.visibility = if (isVisible && seenVisible) VISIBLE else GONE
                if (isVisible) seenVisible = true
            }
        }
    }

    fun label(value: CharSequence, style: String, size: Float, color: Int) = TextView(context).apply {
        val appearance = context.outlookResourceId("TextAppearance.Outlook.$style", "style")
        if (appearance != 0) setTextAppearance(appearance) else textSize = size
        setTextColor(color)
        text = value
        isAllCaps = false
    }

    fun icon(name: String, size: Int = 24) = ImageView(context).apply {
        val id = resolveIcon(name, size)
        if (id != 0) setImageResource(id)
        imageTintList = ColorStateList.valueOf(secondary)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun resolveIcon(name: String, size: Int): Int {
        val candidates = ICON_FALLBACKS[name] ?: listOf(name)
        for (candidate in candidates) {
            val primaryId = context.outlookResourceId("ic_fluent_${candidate}_${size}_regular", "drawable")
            if (primaryId != 0) return primaryId
            if (size == 24) {
                val fallbackId = context.outlookResourceId("ic_fluent_${candidate}_20_regular", "drawable")
                if (fallbackId != 0) return fallbackId
            }
        }
        return 0
    }

    fun endCard() {
        currentCard = null
        currentGroup = null
    }

    private fun ensureCard(): LinearLayout {
        currentCard?.let { return it }
        val topMargin = if (hasContent) nextCardTopMargin else 4
        nextCardTopMargin = 12
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            background = palette.cardBackground(context)
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }
        addView(card, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(inset, context.dp(topMargin), inset, 0)
        })
        currentCard = card
        currentGroup = mutableListOf<Pair<View, View?>>().also(dividerGroups::add)
        hasContent = true
        return card
    }

    fun section(@StringRes title: Int) {
        endCard()
        val topPadding = if (hasContent) 20 else 8
        addView(label(strings[title], "Body2Strong", 13f, accent).apply {
            isAccessibilityHeading = true
            setPaddingRelative(context.dp(20), context.dp(topPadding), context.dp(20), context.dp(8))
        }, MATCH_PARENT, WRAP_CONTENT)
        hasContent = true
        nextCardTopMargin = 0
    }

    fun card(child: View, horizontal: Int = 16, vertical: Int = 14) {
        endCard()
        val container = ensureCard()
        container.addView(LinearLayout(context).apply {
            orientation = VERTICAL
            setPaddingRelative(
                context.dp(horizontal), context.dp(vertical),
                context.dp(horizontal), context.dp(vertical),
            )
            addView(child, MATCH_PARENT, WRAP_CONTENT)
        }, MATCH_PARENT, WRAP_CONTENT)
        endCard()
    }

    fun note(text: CharSequence, emphasize: Boolean = false) {
        endCard()
        val style = if (emphasize) "Body2Strong" else "Body2"
        val color = if (emphasize) primary else secondary
        addView(label(text, style, 13f, color).apply {
            setLineSpacing(context.dp(2).toFloat(), 1f)
            setPaddingRelative(context.dp(20), context.dp(10), context.dp(20), context.dp(2))
        }, MATCH_PARENT, WRAP_CONTENT)
        hasContent = true
    }

    private fun addCardDivider(card: LinearLayout, hasIcon: Boolean): View? =
        if (card.childCount > 0) {
            View(context).apply {
                setBackgroundColor(palette.divider)
                val height = maxOf(1, (resources.displayMetrics.density * 0.5f).roundToInt())
                card.addView(this, LayoutParams(MATCH_PARENT, height).apply {
                    marginStart = if (hasIcon) context.dp(56) else inset
                    marginEnd = inset
                })
            }
        } else {
            null
        }

    private fun buildTextColumn(
        @StringRes title: Int,
        summary: (() -> String?)?,
        summaryColor: (() -> Int)?,
        color: Int,
    ) = LinearLayout(context).apply {
        orientation = VERTICAL
        addView(label(strings[title], "Body1", 15.5f, color), MATCH_PARENT, WRAP_CONTENT)
        if (summary != null) {
            val detail = label("", "Body2", 13.5f, secondary).apply {
                setLineSpacing(context.dp(2).toFloat(), 1f)
                setPadding(0, context.dp(2), 0, 0)
            }
            addView(detail, MATCH_PARENT, WRAP_CONTENT)
            bind {
                val value = summary()
                detail.apply {
                    if (text != value) text = value
                    summaryColor?.let { setTextColor(it()) }
                    visibility = if (value.isNullOrBlank()) GONE else VISIBLE
                }
            }
        }
    }

    private fun row(
        iconName: String,
        @StringRes title: Int,
        summary: (() -> String?)?,
        summaryColor: (() -> Int)?,
        trailing: View?,
        color: Int = primary,
        visible: (() -> Boolean)? = null,
        click: (View) -> Unit,
    ): LinearLayout {
        val card = ensureCard()
        val iconView = icon(iconName).apply {
            if (color != primary) imageTintList = ColorStateList.valueOf(color)
        }
        val hasIcon = iconView.drawable != null
        val divider = addCardDivider(card, hasIcon)
        val line = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(56)
            setPaddingRelative(inset, context.dp(12), inset, context.dp(12))
            background = palette.rowRipple()
            isFocusable = true
            isScreenReaderFocusable = true
            setOnClickListener { click(it) }
            if (hasIcon) addView(iconView, context.dp(24), context.dp(24))
            addView(
                buildTextColumn(title, summary, summaryColor, color),
                LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    if (hasIcon) marginStart = inset
                    if (trailing != null) marginEnd = inset
                },
            )
            if (trailing != null) addView(trailing)
        }
        card.addView(line, MATCH_PARENT, WRAP_CONTENT)
        currentGroup?.add(line to divider)
        if (visible != null) {
            bind { line.visibility = if (visible()) VISIBLE else GONE }
        }
        return line
    }

    fun navigate(
        iconName: String,
        @StringRes title: Int,
        summary: (() -> String?)? = null,
        summaryColor: (() -> Int)? = null,
        open: (View) -> Unit,
    ) {
        val rtl = resources.configuration.layoutDirection == LAYOUT_DIRECTION_RTL
        val arrow = if (rtl) "left" else "right"
        val chevron = icon("chevron_$arrow", 20).apply {
            if (drawable == null) setImageDrawable(palette.chevronDrawable(context, rtl))
            layoutParams = LayoutParams(context.dp(20), context.dp(20))
        }
        row(iconName, title, summary, summaryColor, chevron, click = open)
    }

    fun dropdown(
        iconName: String,
        @StringRes title: Int,
        summary: (() -> String?)? = null,
        summaryColor: (() -> Int)? = null,
        open: (View) -> Unit,
    ) {
        val chevron = icon("chevron_down", 20).apply {
            if (drawable == null) setImageDrawable(palette.chevronDownDrawable(context))
            layoutParams = LayoutParams(context.dp(20), context.dp(20))
        }
        row(iconName, title, summary, summaryColor, chevron, click = open)
    }

    fun radioNavigate(
        iconName: String,
        @StringRes title: Int,
        summary: (() -> String?)? = null,
        summaryColor: (() -> Int)? = null,
        selected: () -> Boolean,
        canSelect: () -> Boolean = { true },
        onSelect: () -> Unit,
        open: (View) -> Unit,
    ) {
        val card = ensureCard()
        val iconView = icon(iconName)
        val hasIcon = iconView.drawable != null
        val divider = addCardDivider(card, hasIcon)
        val rtl = resources.configuration.layoutDirection == LAYOUT_DIRECTION_RTL
        val arrow = if (rtl) "left" else "right"
        val chevron = icon("chevron_$arrow", 20).apply {
            if (drawable == null) setImageDrawable(palette.chevronDrawable(context, rtl))
        }
        val radio = SettingsRadio(context, palette).apply {
            isFocusable = false
            isClickable = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val navZone = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(56)
            setPaddingRelative(inset, context.dp(12), context.dp(12), context.dp(12))
            background = palette.rowRipple()
            isFocusable = true
            isScreenReaderFocusable = true
            setOnClickListener { open(it) }
            if (hasIcon) addView(iconView, context.dp(24), context.dp(24))
            addView(
                buildTextColumn(title, summary, summaryColor, primary),
                LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    if (hasIcon) marginStart = inset
                    marginEnd = context.dp(8)
                },
            )
            addView(chevron, context.dp(20), context.dp(20))
        }
        val radioZone = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            minimumHeight = context.dp(56)
            background = palette.rowRipple()
            isFocusable = true
            isScreenReaderFocusable = true
            contentDescription = strings[title]
            setOnClickListener {
                if (canSelect() && !selected()) {
                    onSelect()
                    refresh()
                }
            }
            addView(radio)
        }
        bindCheckableAccessibility(radioZone, radio, RadioButton::class.java.name)
        val line = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            addView(navZone, LayoutParams(0, WRAP_CONTENT, 1f))
            addView(View(context).apply {
                setBackgroundColor(palette.divider)
            }, LayoutParams(maxOf(1, (resources.displayMetrics.density * 0.5f).roundToInt()), context.dp(28)))
            addView(radioZone, LayoutParams(context.dp(56), MATCH_PARENT))
        }
        card.addView(line, MATCH_PARENT, WRAP_CONTENT)
        currentGroup?.add(line to divider)
        bind {
            radio.isChecked = selected()
            radioZone.apply {
                isEnabled = canSelect()
                alpha = if (isEnabled) 1f else 0.45f
            }
        }
    }

    fun action(
        iconName: String,
        @StringRes title: Int,
        color: Int = accent,
        visible: (() -> Boolean)? = null,
        click: () -> Unit,
    ): View = row(iconName, title, null, null, null, color, visible) { click() }

    fun toggle(
        iconName: String,
        @StringRes title: Int,
        @StringRes summary: Int? = null,
        checked: () -> Boolean,
        enabled: () -> Boolean = { true },
        change: (Boolean) -> Unit,
    ) {
        val control = SettingsSwitch(context, palette).apply {
            isFocusable = false
            isClickable = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val line = row(iconName, title, summary?.let { { strings[it] } }, null, control) {
            if (enabled()) {
                change(!checked())
                refresh()
            }
        }
        bindSwitchAccessibility(line, control)
        bind {
            control.isChecked = checked()
            line.apply {
                isEnabled = enabled()
                alpha = if (isEnabled) 1f else 0.45f
            }
        }
    }

    private companion object {
        val ICON_FALLBACKS = mapOf(
            "mail_prohibited" to listOf("mail_prohibited", "prohibited", "shield", "mail"),
            "mail_checkmark" to listOf("mail_checkmark", "mail_read", "checkmark_circle"),
            "folder_prohibited" to listOf("folder_prohibited", "folder"),
            "swipe_right" to listOf("swipe_right", "arrow_sort", "document", "options"),
            "alert_off" to listOf("alert_off", "alert", "mail"),
            "chat_sparkle" to listOf("chat_sparkle", "sparkle", "bot", "chat", "options"),
            "book_globe" to listOf("book_globe", "globe", "local_language"),
            "globe" to listOf("globe", "local_language"),
            "globe_search" to listOf("globe_search", "search", "globe", "local_language"),
            "eye_off" to listOf("eye_off", "eye", "options"),
            "flash" to listOf("flash", "clock", "options"),
            "book" to listOf("book", "document", "local_language"),
            "archive" to listOf("archive", "folder", "options"),
            "delete" to listOf("delete", "dismiss_circle"),
            "arrow_sync" to listOf("arrow_sync", "arrow_clockwise", "checkmark_circle"),
        )
    }
}
