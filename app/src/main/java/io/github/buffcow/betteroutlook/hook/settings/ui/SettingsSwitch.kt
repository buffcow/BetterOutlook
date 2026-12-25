package io.github.buffcow.betteroutlook.hook.settings.ui

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.widget.CompoundButton
import android.widget.Switch
import io.github.buffcow.betteroutlook.resource.dp
import kotlin.math.roundToInt

/**
 * Custom-drawn toggle matching Fluent 2 / Material 3 contrast in both light and dark themes
 * without relying on host OEM Switch tinting. Preserves platform switch accessibility semantics,
 * and compound rows forward touch to the whole row.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/25 17:33</p>
 */
internal class SettingsSwitch(
    context: Context,
    private val palette: SettingsPalette,
) : CompoundButton(context, null, 0) {
    constructor(context: Context) : this(context, SettingsPalette(context))

    private val density = resources.displayMetrics.density
    private val trackWidth = context.dp(48)
    private val trackHeight = context.dp(28)
    private val strokeWidth = (density * 1.5f).coerceAtLeast(1f)
    private val offThumbRadius = context.dp(8).toFloat()
    private val onThumbRadius = context.dp(10).toFloat()
    private val baseStrokeAlpha = (palette.switchTrackOffStroke ushr 24) and 0xff
    private val evaluator = ArgbEvaluator()
    private val trackRect = RectF()
    private val strokeRect = RectF()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = this@SettingsSwitch.strokeWidth
        color = palette.switchTrackOffStroke
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private var progress = if (isChecked) 1f else 0f
    private var animator: ValueAnimator? = null

    init {
        isSaveEnabled = false
        isClickable = true
        isFocusable = true
        background = null
    }

    override fun setChecked(checked: Boolean) {
        val changed = checked != isChecked
        super.setChecked(checked)
        val target = if (checked) 1f else 0f
        if (!changed && animator == null && progress == target) return
        if (isAttachedToWindow && isLaidOut && ValueAnimator.areAnimatorsEnabled()) {
            animator?.cancel()
            animator = ValueAnimator.ofFloat(progress, target).apply {
                duration = ANIMATION_DURATION_MS
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    progress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            animator?.cancel()
            animator = null
            progress = target
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        progress = if (isChecked) 1f else 0f
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredWidth = trackWidth + paddingLeft + paddingRight
        val desiredHeight = trackHeight + paddingTop + paddingBottom
        setMeasuredDimension(
            resolveSize(desiredWidth, widthMeasureSpec),
            resolveSize(desiredHeight, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        val contentWidth = width - paddingLeft - paddingRight
        val contentHeight = height - paddingTop - paddingBottom
        val left = paddingLeft + (contentWidth - trackWidth) / 2f
        val top = paddingTop + (contentHeight - trackHeight) / 2f
        val right = left + trackWidth
        val bottom = top + trackHeight
        val radius = trackHeight / 2f

        trackRect.set(left, top, right, bottom)
        fillPaint.color = evaluator.evaluate(progress, palette.switchTrackOff, palette.accentFill) as Int
        canvas.drawRoundRect(trackRect, radius, radius, fillPaint)

        if (progress < 1f) {
            val halfStroke = strokeWidth / 2f
            strokeRect.set(left + halfStroke, top + halfStroke, right - halfStroke, bottom - halfStroke)
            strokePaint.alpha = (baseStrokeAlpha * (1f - progress)).roundToInt()
            canvas.drawRoundRect(strokeRect, radius - halfStroke, radius - halfStroke, strokePaint)
        }

        val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val startX = if (isRtl) right - radius else left + radius
        val endX = if (isRtl) left + radius else right - radius
        val thumbX = startX + (endX - startX) * progress
        val thumbY = top + radius
        val thumbRadius = offThumbRadius + (onThumbRadius - offThumbRadius) * progress

        thumbPaint.color = evaluator.evaluate(progress, palette.switchThumbOff, palette.onAccent) as Int
        canvas.drawCircle(thumbX, thumbY, thumbRadius, thumbPaint)
    }

    override fun getAccessibilityClassName(): CharSequence = Switch::class.java.name

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = isClickable && super.dispatchTouchEvent(event)

    private companion object {
        const val ANIMATION_DURATION_MS = 180L
    }
}

/** Exposes a compound settings row to accessibility services with platform checkable semantics. */
internal fun bindCheckableAccessibility(host: View, control: CompoundButton, roleClassName: String) {
    host.accessibilityDelegate = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(view: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(view, info)
            info.apply {
                className = roleClassName
                isCheckable = true
                if (Build.VERSION.SDK_INT >= 36) {
                    setChecked(
                        if (control.isChecked) AccessibilityNodeInfo.CHECKED_STATE_TRUE
                        else AccessibilityNodeInfo.CHECKED_STATE_FALSE,
                    )
                } else {
                    @Suppress("DEPRECATION")
                    isChecked = control.isChecked
                }
            }
        }
    }
}

/** Exposes a compound settings row to accessibility services with platform Switch semantics. */
internal fun bindSwitchAccessibility(host: View, control: CompoundButton) {
    bindCheckableAccessibility(host, control, Switch::class.java.name)
}
