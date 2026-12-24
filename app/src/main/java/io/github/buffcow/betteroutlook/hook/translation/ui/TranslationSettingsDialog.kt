package io.github.buffcow.betteroutlook.hook.translation.ui

import android.app.Activity
import android.app.AlertDialog
import android.view.Gravity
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
import androidx.annotation.StringRes
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.settings.FeatureSettings
import io.github.buffcow.betteroutlook.hook.settings.NativeSettingsRows
import io.github.buffcow.betteroutlook.hook.translation.cache.TranslationCache
import io.github.buffcow.betteroutlook.hook.translation.engine.TranslationProvider
import io.github.buffcow.betteroutlook.hook.translation.language.TranslationLanguage
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationClient
import io.github.buffcow.betteroutlook.hook.translation.ui.form.EngineForm
import io.github.buffcow.betteroutlook.resource.ModuleResources
import io.github.buffcow.betteroutlook.resource.dp
import io.github.buffcow.betteroutlook.resource.outlookColor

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
    private val hideSameLanguage = controls.SwitchRow(
        owner, strings[R.string.translation_hide_same_language], settings.hideSameLanguageBar,
        strings[R.string.translation_hide_same_language_summary],
    ).apply { isEnabled = settings.detectMessageLanguage }
    private val detectLanguage = controls.SwitchRow(
        owner, strings[R.string.translation_detect_language], settings.detectMessageLanguage,
        strings[R.string.translation_detect_language_summary],
    ) { hideSameLanguage.isEnabled = it }
    private val earlyBar = controls.SwitchRow(
        owner, strings[R.string.translation_show_bar_early], settings.showTranslationBarEarly,
        strings[R.string.translation_show_bar_early_summary],
    )
    private val form = LinearLayout(owner).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, 0, 0, owner.dp(4))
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
    private val cache = controls.SwitchRow(
        owner, strings[R.string.translation_cache], settings.cacheTranslations,
        strings[R.string.translation_cache_summary],
    )
    private val switches = listOf(enabled, detectLanguage, hideSameLanguage, earlyBar, bilingual, cache)
    private val notice = TextView(owner).apply { textSize = 13f }
    private val status = statusView()
    private var selectedTarget = settings.translationTarget
    private val targetPicker = LanguagePicker(owner, strings, allowAutomatic = true).apply {
        display(selectedTarget)
        button.setOnClickListener {
            show(selectedTarget) { language ->
                selectedTarget = language
                display(language)
                status.clear()
            }
        }
    }
    private val cacheStatus = statusView().apply { visibility = View.GONE }
    private val test = actionButton(R.string.translation_test) { submit(testOnly = true) }
    private val clearCache = actionButton(R.string.translation_clear_cache) {
        val context = owner.applicationContext
        runTask(R.string.translation_clearing_cache, cacheStatus, {
            runCatching { TranslationCache.clear(context) }.isSuccess
        }) { cleared ->
            if (cleared) cacheStatus.success(strings[R.string.translation_cache_cleared])
            else cacheStatus.failure(strings[R.string.translation_cache_clear_failed])
        }
    }
    private lateinit var dialog: AlertDialog
    private var task: TranslationClient.Task? = null

    private fun statusView() = TranslationStatusView(owner).apply {
        setPadding(0, owner.dp(6), 0, owner.dp(6))
    }

    private fun actionButton(@StringRes label: Int, action: () -> Unit) =
        Button(owner, null, android.R.attr.borderlessButtonStyle).apply {
            text = strings[label]
            isAllCaps = false
            setOnClickListener { action() }
        }

    private fun LinearLayout.addDivider() {
        val color = owner.outlookColor("outlook_app_divider")
        addInsetView(View(owner).apply {
            setBackgroundColor(color ?: notice.currentTextColor)
            if (color == null) alpha = 0.12f
        }, owner.dp(1))
    }

    private fun LinearLayout.addInsetView(child: View, height: Int = WRAP_CONTENT) {
        // Match the 16 dp of horizontal padding built into Outlook's toggle rows.
        val inset = owner.dp(16)
        addView(child, LinearLayout.LayoutParams(MATCH_PARENT, height).apply {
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
            addDivider()
            addInsetView(LinearLayout(owner).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(owner).apply {
                    text = strings[R.string.translation_target]
                    textSize = 15f
                }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = owner.dp(8) })
                addView(targetPicker.button.apply {
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            })
            addView(detectLanguage.view, MATCH_PARENT, WRAP_CONTENT)
            addView(hideSameLanguage.view, MATCH_PARENT, WRAP_CONTENT)
            addView(earlyBar.view, MATCH_PARENT, WRAP_CONTENT)
            addView(bilingual.view, MATCH_PARENT, WRAP_CONTENT)
            addView(cache.view, MATCH_PARENT, WRAP_CONTENT)
            addInsetView(clearCache)
            addInsetView(cacheStatus)
            addDivider()

            addInsetView(TextView(owner).apply {
                text = strings[R.string.translation_default_engine]
                textSize = 14f
                setPadding(0, owner.dp(8), 0, 0)
            })
            addInsetView(engines)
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
                targetPicker.dispose()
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
        if (!enabled.isChecked) {
            settings.translationEnabled = false
            refresh()
            dialog.dismiss()
            return
        }
        val provider = selectedProvider
        val target = selectedTarget
        val resolved = target ?: TranslationLanguage.automatic(owner)
        val buildEngine = selectedForm?.snapshot()
        val detectMessageLanguage = detectLanguage.isChecked
        val hideSameLanguageBar = hideSameLanguage.isChecked
        val showBoth = bilingual.isChecked
        val showBarEarly = earlyBar.isChecked
        val cacheTranslations = cache.isChecked
        val progress = if (testOnly) R.string.translation_testing else R.string.translation_saving
        runTask(progress, status, {
            val engine = buildEngine?.invoke() ?: checkNotNull(settings.translationEngine(provider))
            if (testOnly) {
                val sample = if (resolved == TranslationLanguage.ENGLISH) "Bonjour !" else "Hello, how are you?"
                engine.translate(this, listOf(sample), resolved)
            }
            engine
        }) { engine ->
            if (testOnly) {
                status.success(strings[R.string.translation_test_success])
            } else {
                settings.saveTranslation(
                    engine, target,
                    detectMessageLanguage = detectMessageLanguage,
                    hideSameLanguageBar = hideSameLanguageBar,
                    bilingual = showBoth,
                    showBarEarly = showBarEarly,
                    cacheTranslations = cacheTranslations,
                )
                refresh()
                dialog.dismiss()
            }
        }
    }

    private fun <T> runTask(
        @StringRes progress: Int,
        feedback: TranslationStatusView,
        work: TranslationClient.Task.() -> T,
        onSuccess: (T) -> Unit,
    ) {
        if (task != null) return
        selectedForm?.cancelPending()
        setBusy(true)
        cacheStatus.visibility = if (feedback === cacheStatus) View.VISIBLE else View.GONE
        feedback.info(strings[progress])
        task = settings.translationClient.submit(work) completed@{ result ->
            task = null
            if (!dialog.isShowing || owner.run { isDestroyed || isFinishing }) return@completed
            setBusy(false)
            result.fold(
                onSuccess = onSuccess,
                onFailure = { feedback.failure(TranslationClient.failure(it).description(strings)) },
            )
        }
    }

    private fun setBusy(busy: Boolean) {
        switches.forEach { it.isEnabled = !busy && (it !== hideSameLanguage || detectLanguage.isChecked) }
        targetPicker.button.isEnabled = !busy
        test.isEnabled = !busy
        clearCache.isEnabled = !busy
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
