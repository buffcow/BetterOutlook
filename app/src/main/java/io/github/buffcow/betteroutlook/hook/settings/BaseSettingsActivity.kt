package io.github.buffcow.betteroutlook.hook.settings

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.annotation.StringRes
import io.github.buffcow.betteroutlook.BuildConfig
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.activity.ActivityProxyHook
import io.github.buffcow.betteroutlook.hook.settings.ui.SettingsList
import io.github.buffcow.betteroutlook.logError
import io.github.buffcow.betteroutlook.resource.dp
import io.github.buffcow.betteroutlook.resource.outlookResourceId
import kotlin.math.roundToInt

/**
 * Provides a framework-only window for a proxied settings page. Module strings are
 * resolved separately from the host theme. Only non-sensitive page state is restored.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/25 17:30</p>
 */
internal abstract class BaseSettingsActivity(
    private val proxy: ActivityProxyHook,
    protected val pages: SettingsPages,
    @param:StringRes private val heading: Int,
    private val secure: Boolean = false,
) : Activity() {
    protected val settings get() = pages.settings
    protected val list by lazy { SettingsList(this) }
    protected val strings get() = list.strings
    private lateinit var scroll: ScrollView
    private lateinit var header: LinearLayout
    private lateinit var toolbar: LinearLayout
    private var feedback: View? = null
    private var ready = false

    final override fun onCreate(savedInstanceState: Bundle?) {
        applyOutlookThemeOverlay()
        super.onCreate(savedInstanceState)
        runCatching {
            settings.attach(this)
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            if (secure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            title = strings[heading]
            toolbar = makeToolbar()
            header = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(list.surface)
                addView(toolbar, MATCH_PARENT, WRAP_CONTENT)
                addView(View(context).apply {
                    setBackgroundColor(list.palette.divider)
                }, MATCH_PARENT, maxOf(1, (resources.displayMetrics.density * 0.5f).roundToInt()))
            }
            scroll = ScrollView(this).apply {
                // Restore scrolling explicitly. Never parcel form controls or credentials.
                isSaveFromParentEnabled = false
                clipToPadding = false
                addView(list, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
            }
            val root = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(list.canvasColor)
                addView(header, MATCH_PARENT, WRAP_CONTENT)
                addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            }
            buildPage(savedInstanceState)
            feedback = feedbackView()?.also {
                root.addView(it, 1, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
            setContentView(root)
            applyInsets(root)
            ready = true
            val y = savedInstanceState?.getInt(SCROLL_Y) ?: 0
            if (y > 0) scroll.post { if (ready) scroll.scrollTo(0, y) }
        }.onFailure {
            logError("Unable to create BetterOutlook settings page", it)
            finish()
        }
    }

    private fun applyOutlookThemeOverlay() {
        // Real Outlook activities inherit BaseActivity, which applies ThemeOverlay.Outlook.Customize.*
        // so ?attr/neutral_background1/2 resolve instead of evaluating to magenta (#FFFF00FF).
        val applied = runCatching {
            val manager = classLoader.loadClass(
                "com.microsoft.office.outlook.uikit.accessibility.ColorPaletteManager",
            )
            manager.getMethod("apply", Context::class.java).invoke(null, this)
        }.onFailure {
            logError("Unable to apply Outlook ColorPaletteManager theme overlay", it)
        }.isSuccess
        if (!applied) {
            val fallback = outlookResourceId("ThemeOverlay.Outlook.Customize.BlueV2", "style")
                .takeIf { it != 0 }
                ?: outlookResourceId("ThemeOverlay.Outlook.Customize.Base", "style")
            if (fallback != 0) theme.applyStyle(fallback, true)
        }
    }

    private fun makeToolbar() = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(56)
        setPaddingRelative(dp(4), 0, dp(8), 0)
        val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val arrowName = if (rtl) "arrow_right" else "arrow_left"
        val back = list.icon(arrowName).apply {
            if (drawable == null) {
                val id = outlookResourceId("ic_fluent_${arrowName}_24_regular", "drawable")
                if (id != 0) setImageResource(id) else setImageDrawable(list.palette.backArrowDrawable(context, rtl))
            }
            imageTintList = ColorStateList.valueOf(list.primary)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = list.palette.circleRipple()
            contentDescription = strings[R.string.settings_back]
            isFocusable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            setOnClickListener { finish() }
        }
        addView(back, dp(48), dp(48))
        addView(list.label(title, "Title2", 20f, list.primary).apply {
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            isAccessibilityHeading = true
            setPaddingRelative(dp(4), 0, dp(8), 0)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    }

    @Suppress("DEPRECATION")
    private fun applyInsets(root: View) {
        // Older hosts use adjustResize. On newer windows handle overlapping IME, navigation
        // and cutout insets together so landscape controls and the last input stay reachable.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            window.statusBarColor = list.surface
            return
        }
        window.setDecorFitsSystemWindows(false)
        if (Build.VERSION.SDK_INT < 35) {
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
        }
        val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (list.palette.isDark) 0 else light, light)
        val feedbackPadding = feedback?.run { intArrayOf(paddingLeft, paddingTop, paddingRight, paddingBottom) }
        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val bottom = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime(),
            ).bottom
            header.setPadding(bars.left, bars.top, bars.right, 0)
            feedback?.let { view ->
                feedbackPadding?.let { pad ->
                    view.setPadding(pad[0] + bars.left, pad[1], pad[2] + bars.right, pad[3])
                }
            }
            scroll.setPadding(bars.left, 0, bars.right, bottom)
            insets
        }
        root.requestApplyInsets()
    }

    protected fun toolbarAction(@StringRes name: Int, click: () -> Unit): View =
        list.label(strings[name], "Body2Strong", 14f, list.palette.onAccent).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(36)
            minimumWidth = dp(64)
            setPaddingRelative(dp(16), 0, dp(16), 0)
            background = list.palette.pillButtonBackground(context)
            isFocusable = true
            setOnClickListener { click() }
            toolbar.addView(this, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginEnd = dp(8)
            })
        }

    protected fun open(route: String) {
        if (!proxy.start(this, route)) {
            Toast.makeText(this, strings[R.string.settings_open_failed], Toast.LENGTH_SHORT).show()
        }
    }

    protected abstract fun buildPage(state: Bundle?)
    protected open fun feedbackView(): View? = null
    protected open fun onPageResume() = Unit
    protected open fun savePage(state: Bundle) = Unit
    protected open fun disposePage() = Unit

    final override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (ready) {
            outState.putInt(SCROLL_Y, scroll.scrollY)
            savePage(outState)
        }
    }

    final override fun onResume() {
        super.onResume()
        if (ready) {
            onPageResume()
            list.refresh()
        }
    }

    final override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (ready && hasFocus) list.refresh()
    }

    final override fun onDestroy() {
        ready = false
        runCatching { disposePage() }.onFailure { logError("Unable to dispose settings page", it) }
        try {
            super.onDestroy()
        } finally {
            proxy.release(this)
        }
    }

    private companion object {
        const val SCROLL_Y = "${BuildConfig.APPLICATION_ID}.scroll"
    }
}
