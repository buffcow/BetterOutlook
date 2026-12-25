package io.github.buffcow.betteroutlook.hook.settings.ui

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import io.github.buffcow.betteroutlook.resource.dp
import io.github.buffcow.betteroutlook.resource.outlookColor
import io.github.buffcow.betteroutlook.resource.outlookErrorColor
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Resolves coherent light and dark colors and reusable drawables for BetterOutlook settings pages.
 * All derived tones follow the actual surface luminance so Outlook's in-app theme overrides apply
 * consistently even when they differ from the system night mode flag.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/25 17:58</p>
 */
internal class SettingsPalette(context: Context) {
    private val night =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    val surface: Int = context.outlookColor("background_1")
        ?: if (night) 0xff1f1f1f.toInt() else Color.WHITE

    val isDark: Boolean = Color.luminance(surface) < 0.5f

    val canvas: Int = context.outlookColor("background_canvas")
        ?.takeUnless { abs(Color.luminance(it) - Color.luminance(surface)) < 0.02f }
        ?: if (isDark) 0xff121212.toInt() else 0xfff2f4f7.toInt()

    val primary: Int = context.outlookColor("foreground_1")
        ?: if (isDark) 0xfff5f5f5.toInt() else 0xff1f1f1f.toInt()

    val secondary: Int = context.outlookColor("foreground_2")
        ?: if (isDark) 0xffb8b8b8.toInt() else 0xff616161.toInt()

    val accent: Int = context.outlookColor("brand_foreground_1")
        ?: if (isDark) 0xff75b6ff.toInt() else 0xff0f6cbd.toInt()

    val accentFill: Int = context.outlookColor("brand_background_1")
        ?: if (isDark) 0xff479ef5.toInt() else 0xff0f6cbd.toInt()

    val onAccent: Int = pickOnColor(accentFill)

    val danger: Int = context.outlookErrorColor
        ?: if (isDark) 0xffff7a85.toInt() else 0xffc50f1f.toInt()

    val divider: Int = context.outlookColor("stroke_2")
        ?: if (isDark) 0xff333333.toInt() else 0xffe6e8ec.toInt()

    val cardStroke: Int = if (isDark) 0xff2e2e2e.toInt() else 0xffe5e7eb.toInt()

    val inputFill: Int = if (isDark) 0xff2b2b2b.toInt() else 0xfff7f8fa.toInt()

    val inputStroke: Int = if (isDark) 0xff474747.toInt() else 0xffd0d5dd.toInt()

    val switchTrackOff: Int = if (isDark) 0xff333538.toInt() else 0xffe6e8ec.toInt()

    val switchTrackOffStroke: Int = if (isDark) 0xff8e918f.toInt() else 0xff747775.toInt()

    val switchThumbOff: Int = if (isDark) 0xffc4c7c5.toInt() else 0xff5f6368.toInt()

    private val rippleColor: Int = (primary and 0x00ffffff) or (if (isDark) 0x24000000 else 0x18000000)

    fun cardBackground(context: Context): Drawable = GradientDrawable().apply {
        setColor(surface)
        cornerRadius = context.dp(16).toFloat()
        setStroke(maxOf(1, context.dp(1)), cardStroke)
    }

    fun popupBackground(context: Context): Drawable = GradientDrawable().apply {
        setColor(surface)
        cornerRadius = context.dp(12).toFloat()
        setStroke(maxOf(1, context.dp(1)), cardStroke)
    }

    fun checkmarkDrawable(context: Context): Drawable = StrokeIconDrawable(
        color = accent,
        strokeWidth = (context.resources.displayMetrics.density * 2f).coerceAtLeast(1f),
    ) { path, left, top, width, height ->
        path.moveTo(left + width * 0.20f, top + height * 0.52f)
        path.lineTo(left + width * 0.42f, top + height * 0.74f)
        path.lineTo(left + width * 0.82f, top + height * 0.28f)
    }

    fun surfaceWithBottomDivider(context: Context): Drawable = LayerDrawable(
        arrayOf(
            ColorDrawable(surface),
            ColorDrawable(divider),
        ),
    ).apply {
        val hairline = maxOf(1, (context.resources.displayMetrics.density * 0.5f).roundToInt())
        setLayerInset(1, 0, 0, 0, 0)
        setLayerGravity(1, android.view.Gravity.BOTTOM)
        setLayerHeight(1, hairline)
    }

    fun rowRipple(): Drawable = RippleDrawable(
        ColorStateList.valueOf(rippleColor),
        null,
        ColorDrawable(Color.WHITE),
    )

    fun circleRipple(): Drawable = RippleDrawable(
        ColorStateList.valueOf(rippleColor),
        null,
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
        },
    )

    fun pillButtonBackground(context: Context): Drawable = RippleDrawable(
        ColorStateList.valueOf((onAccent and 0x00ffffff) or 0x33000000),
        GradientDrawable().apply {
            setColor(accentFill)
            cornerRadius = context.dp(20).toFloat()
        },
        null,
    )

    fun inputBackground(context: Context): Drawable = StateListDrawable().apply {
        val radius = context.dp(10).toFloat()
        val focusStroke = maxOf(2, (context.resources.displayMetrics.density * 1.5f).roundToInt())
        val normalStroke = maxOf(1, context.dp(1))
        addState(
            intArrayOf(android.R.attr.state_focused),
            GradientDrawable().apply {
                setColor(surface)
                cornerRadius = radius
                setStroke(focusStroke, accent)
            },
        )
        addState(
            intArrayOf(),
            GradientDrawable().apply {
                setColor(inputFill)
                cornerRadius = radius
                setStroke(normalStroke, inputStroke)
            },
        )
    }

    fun backArrowDrawable(context: Context, rtl: Boolean): Drawable = StrokeIconDrawable(
        color = primary,
        strokeWidth = (context.resources.displayMetrics.density * 2f).coerceAtLeast(1f),
    ) { path, left, top, width, height ->
        val midY = top + height * 0.5f
        val startX = if (rtl) left + width * 0.8f else left + width * 0.2f
        val endX = if (rtl) left + width * 0.2f else left + width * 0.8f
        val wingX = left + width * 0.5f
        path.moveTo(endX, midY)
        path.lineTo(startX, midY)
        path.moveTo(wingX, top + height * 0.22f)
        path.lineTo(startX, midY)
        path.lineTo(wingX, top + height * 0.78f)
    }

    fun chevronDrawable(context: Context, rtl: Boolean): Drawable = StrokeIconDrawable(
        color = secondary,
        strokeWidth = (context.resources.displayMetrics.density * 1.75f).coerceAtLeast(1f),
    ) { path, left, top, width, height ->
        val startX = if (rtl) left + width * 0.65f else left + width * 0.35f
        val tipX = if (rtl) left + width * 0.35f else left + width * 0.65f
        path.moveTo(startX, top + height * 0.22f)
        path.lineTo(tipX, top + height * 0.5f)
        path.lineTo(startX, top + height * 0.78f)
    }

    fun chevronDownDrawable(context: Context): Drawable = StrokeIconDrawable(
        color = secondary,
        strokeWidth = (context.resources.displayMetrics.density * 1.75f).coerceAtLeast(1f),
    ) { path, left, top, width, height ->
        path.moveTo(left + width * 0.22f, top + height * 0.35f)
        path.lineTo(left + width * 0.50f, top + height * 0.65f)
        path.lineTo(left + width * 0.78f, top + height * 0.35f)
    }

    private fun pickOnColor(background: Int): Int {
        val darkText = 0xff141414.toInt()
        return if (contrastRatio(Color.WHITE, background) >= contrastRatio(darkText, background)) {
            Color.WHITE
        } else {
            darkText
        }
    }

    private fun contrastRatio(first: Int, second: Int): Float {
        val l1 = Color.luminance(first)
        val l2 = Color.luminance(second)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05f) / (darker + 0.05f)
    }

    private class StrokeIconDrawable(
        color: Int,
        strokeWidth: Float,
        private val buildPath: (Path, Float, Float, Float, Float) -> Unit,
    ) : Drawable() {
        private val path = Path()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            this.color = color
            this.strokeWidth = strokeWidth
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            path.reset()
            buildPath(path, b.left.toFloat(), b.top.toFloat(), b.width().toFloat(), b.height().toFloat())
            canvas.drawPath(path, paint)
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
