package io.github.buffcow.betteroutlook.hook.settings.ui

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.animation.DecelerateInterpolator
import android.widget.CompoundButton
import android.widget.RadioButton
import io.github.buffcow.betteroutlook.resource.dp

/**
 * Custom-drawn radio indicator aligned with SettingsPalette contrast in light and dark themes
 * without relying on host OEM RadioButton tinting. Compound rows forward touch to the radio zone.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/25 18:45</p>
 */
internal class SettingsRadio(
    context: Context,
    private val palette: SettingsPalette,
) : CompoundButton(context, null, 0) {
    constructor(context: Context) : this(context, SettingsPalette(context))

    private val size = context.dp(22)
    private val strokeWidth = (resources.displayMetrics.density * 2f).coerceAtLeast(1f)
    private val dotMaxRadius = context.dp(5).toFloat()
    private val evaluator = ArgbEvaluator()
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = this@SettingsRadio.strokeWidth
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = palette.accentFill
    }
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
        setMeasuredDimension(
            resolveSize(size + paddingLeft + paddingRight, widthMeasureSpec),
            resolveSize(size + paddingTop + paddingBottom, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        val cx = paddingLeft + (width - paddingLeft - paddingRight) / 2f
        val cy = paddingTop + (height - paddingTop - paddingBottom) / 2f
        val ringRadius = (size - strokeWidth) / 2f
        ringPaint.color = evaluator.evaluate(progress, palette.switchTrackOffStroke, palette.accentFill) as Int
        canvas.drawCircle(cx, cy, ringRadius, ringPaint)
        if (progress > 0f) {
            canvas.drawCircle(cx, cy, dotMaxRadius * progress, dotPaint)
        }
    }

    override fun getAccessibilityClassName(): CharSequence = RadioButton::class.java.name

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = isClickable && super.dispatchTouchEvent(event)

    private companion object {
        const val ANIMATION_DURATION_MS = 160L
    }
}
