package io.github.buffcow.betteroutlook.hook.translation.ui

import android.app.AlertDialog
import android.os.Bundle
import io.github.buffcow.betteroutlook.BuildConfig
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.activity.ActivityProxyHook
import io.github.buffcow.betteroutlook.hook.settings.BaseSettingsActivity
import io.github.buffcow.betteroutlook.hook.settings.SettingsPages
import io.github.buffcow.betteroutlook.hook.translation.engine.TranslationProvider
import io.github.buffcow.betteroutlook.hook.translation.ui.form.EngineForm
import io.github.buffcow.betteroutlook.resource.dp

/**
 * Edits one translator in a secure window. Testing uses a temporary engine, and saving updates
 * only this provider's configuration without changing the selected default engine.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/25 17:34</p>
 */
internal class EngineSettingsActivity(
    proxy: ActivityProxyHook,
    pages: SettingsPages,
    private val provider: TranslationProvider<*>,
) : BaseSettingsActivity(proxy, pages, provider.title, secure = true) {
    private var form: EngineForm<*>? = null
    private var confirmation: AlertDialog? = null
    private var busy = false
    private val status by lazy {
        TranslationStatusView(this).apply {
            collapseEmpty = true
            clear()
            textSize = 13.5f
            background = list.palette.surfaceWithBottomDivider(this@EngineSettingsActivity)
            setPaddingRelative(dp(20), dp(10), dp(20), dp(10))
        }
    }
    private val actions by lazy {
        TranslationSettingsActions(this, settings, strings, pages.refreshTranslation) {
            busy = it
            list.refresh()
        }
    }

    override fun buildPage(state: Bundle?) {
        val fields = EngineForm.createAll(this, settings, strings, only = provider)[provider]
        form = fields
        val save = fields?.let { toolbarAction(R.string.translation_save) { submit(testOnly = false) } }
        with(list) {
            if (fields != null) {
                state?.getBundle(DRAFT)?.let(fields::restoreDraft)
                fields.bind(status::clear, list::refresh)
                card(fields.view, horizontal = 16, vertical = 14)
            }
            val notice = strings[provider.notice]
            val info = if (fields == null) notice else strings.getString(R.string.translation_notice, notice)
            note(info)
            endCard()
            val test = action("arrow_sync", R.string.translation_test) { submit(testOnly = true) }
            val clear = fields?.let {
                action("delete", R.string.translation_clear_engine, palette.danger, visible = { it.canClear }) {
                    confirmClear(it)
                }
            }
            bind {
                val enabled = !busy && settings.translationEnabled
                fields?.setBusy(!enabled)
                for (control in listOfNotNull(test, save, clear)) {
                    val active = enabled && (control === clear || fields?.canSubmit != false)
                    control.apply {
                        isEnabled = active
                        alpha = if (active) 1f else 0.45f
                    }
                }
            }
        }
    }

    private fun submit(testOnly: Boolean) {
        actions.submit(provider, form, testOnly, status, onSaved = ::finish)
    }

    private fun confirmClear(fields: EngineForm<*>) {
        if (confirmation != null) return
        val dialogTheme = if (list.palette.isDark) {
            android.R.style.Theme_DeviceDefault_Dialog_Alert
        } else {
            android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
        }
        confirmation = AlertDialog.Builder(this, dialogTheme)
            .setTitle(strings[R.string.translation_clear_engine])
            .setMessage(strings.getString(R.string.settings_confirm_clear, strings[provider.title]))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(strings[R.string.translation_clear_engine]) { _, _ ->
                if (!isFinishing && !isDestroyed) {
                    actions.clear(fields, status)
                    list.refresh()
                }
            }
            .setOnDismissListener { confirmation = null }
            .show()
    }

    override fun feedbackView() = status

    override fun savePage(state: Bundle) {
        form?.let { state.putBundle(DRAFT, Bundle().apply(it::saveDraft)) }
    }

    override fun disposePage() {
        actions.cancel()
        confirmation?.dismiss()
        form?.dispose()
    }

    private companion object {
        const val DRAFT = "${BuildConfig.APPLICATION_ID}.engine.draft"
    }
}
