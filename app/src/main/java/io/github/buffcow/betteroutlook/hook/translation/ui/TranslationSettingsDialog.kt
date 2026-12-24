package io.github.buffcow.betteroutlook.hook.translation.ui

import android.app.Activity
import android.app.AlertDialog
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.settings.FeatureSettings
import io.github.buffcow.betteroutlook.hook.settings.NativeSettingsRows
import io.github.buffcow.betteroutlook.hook.translation.engine.TranslationProvider
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationClient
import io.github.buffcow.betteroutlook.hook.translation.ui.form.EngineForm
import io.github.buffcow.betteroutlook.resource.ModuleResources
import io.github.buffcow.betteroutlook.resource.dp

/**
 * Edits the default translation engine and display mode without exposing stored keys in the form.
 * Connection tests use the unsaved fields and a fixed sample through the real translator.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/23 15:58</p>
 */
internal class TranslationSettingsDialog(
    private val owner: Activity,
    private val settings: FeatureSettings,
    private val controls: NativeSettingsRows,
    private val refresh: () -> Unit,
) {
    private val strings = ModuleResources.from(owner)
    private val forms = EngineForm.createAll(owner, settings, strings)
    private var selectedProvider = settings.translationProvider
    private val selectedForm get() = forms[selectedProvider]
    private val enabled = controls.SwitchRow(owner, strings[R.string.translation_enable], settings.translationEnabled) {
        if (!it) selectedForm?.cancelPending()
        updateForm()
    }
    private val earlyBar = controls.SwitchRow(
        owner, strings[R.string.translation_show_bar_early], settings.showTranslationBarEarly,
        strings[R.string.translation_show_bar_early_summary],
    )
    private val form = LinearLayout(owner).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, 0, 0, owner.dp(4))
        addView(earlyBar.view, MATCH_PARENT, WRAP_CONTENT)
        addInsetView(TextView(owner).apply {
            text = strings[R.string.translation_default_engine]
            textSize = 14f
        })
    }
    private val engines = RadioGroup(owner).apply {
        TranslationProvider.entries.forEach { provider ->
            addView(RadioButton(owner).apply {
                id = View.generateViewId()
                text = strings[provider.title]
                textSize = 15f
                minimumHeight = owner.dp(44)
                tag = provider
                isChecked = provider == selectedProvider
            })
        }
    }
    private val bilingual = controls.SwitchRow(owner, strings[R.string.translation_default_bilingual], settings.bilingual)
    private val switches = listOf(enabled, earlyBar, bilingual)
    private val notice = TextView(owner).apply { textSize = 13f }
    private val status = TranslationStatusView(owner).apply {
        setPadding(0, owner.dp(6), 0, owner.dp(6))
    }
    private val test = Button(owner, null, android.R.attr.borderlessButtonStyle).apply {
        text = strings[R.string.translation_test]
        isAllCaps = false
        setOnClickListener { submit(testOnly = true) }
    }
    private lateinit var dialog: AlertDialog
    private var task: TranslationClient.Task? = null

    private fun LinearLayout.addInsetView(child: View) {
        // Match the 16 dp of horizontal padding built into Outlook's toggle rows.
        val inset = owner.dp(16)
        addView(child, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(inset, 0, inset, 0)
        })
    }

    fun show(onDismiss: () -> Unit) {
        engines.setOnCheckedChangeListener { group, id ->
            val provider = group.findViewById<RadioButton>(id)?.tag as? TranslationProvider<*>
                ?: return@setOnCheckedChangeListener
            if (selectedProvider != provider) {
                selectedForm?.cancelPending()
                selectedProvider = provider
                status.clear()
                updateForm()
            }
        }
        with(form) {
            addInsetView(engines)
            addView(bilingual.view, MATCH_PARENT, WRAP_CONTENT)
            forms.values.forEach { fields ->
                with(fields) {
                    bind(status::clear)
                    addInsetView(view)
                }
            }
            addInsetView(notice)
            addInsetView(test)
            addInsetView(status)
        }
        val page = LinearLayout(owner).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(owner.dp(8), 0, owner.dp(8), 0)
            addView(enabled.view, MATCH_PARENT, WRAP_CONTENT)
            addView(form, MATCH_PARENT, WRAP_CONTENT)
        }
        val content = ScrollView(owner).apply { addView(page, MATCH_PARENT, WRAP_CONTENT) }
        dialog = AlertDialog.Builder(owner)
            .setTitle(strings[R.string.settings_translation])
            .setView(content)
            .setPositiveButton(strings[R.string.translation_save], null)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(strings[R.string.translation_clear_engine], null)
            .create()
        with(dialog) {
            window?.apply {
                addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                controls.attachDialogOwners(owner, decorView)
            }
            setOnDismissListener {
                task?.cancel()
                switches.forEach { it.dispose() }
                forms.values.forEach { it.dispose() }
                onDismiss()
            }
            updateForm()
            show()
            updateClearButton()
            getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { submit(testOnly = false) }
            getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
                settings.clearTranslation(selectedProvider)
                refresh()
                dismiss()
            }
        }
    }

    private fun updateForm() {
        form.visibility = if (enabled.isChecked) View.VISIBLE else View.GONE
        forms.forEach { (provider, fields) ->
            fields.view.visibility = if (provider == selectedProvider) View.VISIBLE else View.GONE
        }
        notice.text = with(strings) {
            val info = get(selectedProvider.notice)
            if (selectedForm == null) info else getString(R.string.translation_notice, info)
        }
        if (dialog.isShowing) updateClearButton()
    }

    private fun updateClearButton() {
        val hasConfig = selectedForm?.canClear == true
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.visibility =
            if (enabled.isChecked && hasConfig) View.VISIBLE else View.GONE
    }

    fun dismiss() {
        task?.cancel()
        selectedForm?.cancelPending()
        if (::dialog.isInitialized) dialog.dismiss()
    }

    private fun submit(testOnly: Boolean) {
        if (task != null) return
        selectedForm?.cancelPending()
        if (!enabled.isChecked) {
            settings.translationEnabled = false
            refresh()
            dialog.dismiss()
            return
        }
        val provider = selectedProvider
        val buildEngine = selectedForm?.snapshot()
        val showBoth = bilingual.isChecked
        val showBarEarly = earlyBar.isChecked
        setBusy(true)
        status.info(strings[if (testOnly) R.string.translation_testing else R.string.translation_saving])
        task = settings.translationClient.submit({
            val engine = buildEngine?.invoke() ?: checkNotNull(settings.translationEngine(provider))
            if (testOnly) engine.translate(this, listOf("Hello, how are you?"))
            engine
        }) completed@{ result ->
            task = null
            if (!dialog.isShowing || owner.run { isDestroyed || isFinishing }) return@completed
            setBusy(false)
            result.fold(
                onSuccess = { engine ->
                    if (testOnly) {
                        status.success(strings[R.string.translation_test_success])
                    } else {
                        settings.saveTranslation(engine, showBoth, showBarEarly)
                        refresh()
                        dialog.dismiss()
                    }
                },
                onFailure = { status.failure(TranslationClient.failure(it).description(strings)) },
            )
        }
    }

    private fun setBusy(busy: Boolean) {
        switches.forEach { it.isEnabled = !busy }
        test.isEnabled = !busy
        forms.values.forEach { it.setBusy(busy) }
        with(engines) {
            for (index in 0 until childCount) getChildAt(index).isEnabled = !busy
        }
        with(dialog) {
            getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = !busy
            getButton(AlertDialog.BUTTON_NEUTRAL)?.isEnabled = !busy
        }
    }
}
