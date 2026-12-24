package io.github.buffcow.betteroutlook.hook.settings

import android.app.Activity
import android.app.AlertDialog
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.method.PasswordTransformationMethod
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.translation.TranslationClient
import io.github.buffcow.betteroutlook.hook.translation.TranslationConfig
import io.github.buffcow.betteroutlook.hook.translation.TranslationConfig.Engine
import io.github.buffcow.betteroutlook.resource.ModuleResources
import io.github.buffcow.betteroutlook.resource.outlookResourceId
import kotlin.math.roundToInt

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
    private val refresh: () -> Unit,
) {
    private val strings = ModuleResources.from(owner)
    private val saved = settings.translationConfig(Engine.OPEN_AI)
    private val savedMicrosoft = settings.translationConfig(Engine.MICROSOFT)
    private var selectedEngine = settings.translationEngine
    private val enabled = Switch(owner).apply {
        text = strings[R.string.translation_enable]
        textSize = 16f
        minimumHeight = dp(52)
        isChecked = settings.translationEnabled
        setPaddingRelative(dp(24), 0, dp(24), 0)
    }
    private val form = LinearLayout(owner).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), 0, dp(24), dp(4))
        addView(TextView(owner).apply {
            text = strings[R.string.translation_default_engine]
            textSize = 14f
        })
    }
    private val engines = RadioGroup(owner).apply {
        Engine.entries.forEach { engine ->
            addView(RadioButton(owner).apply {
                id = View.generateViewId()
                text = strings[engine.title]
                textSize = 15f
                minimumHeight = dp(44)
                tag = engine
                isChecked = engine == selectedEngine
            })
        }
    }
    private val bilingual = Switch(owner).apply {
        text = strings[R.string.translation_default_bilingual]
        textSize = 15f
        minimumHeight = dp(48)
        isChecked = settings.bilingual
    }
    private val aiForm = LinearLayout(owner).apply { orientation = LinearLayout.VERTICAL }
    private val microsoftForm = LinearLayout(owner).apply { orientation = LinearLayout.VERTICAL }
    private val address = field(
        EditText(owner), strings[R.string.translation_api_url], strings[R.string.translation_api_url_example],
        InputType.TYPE_TEXT_VARIATION_URI,
    ).apply { setText(saved?.address.orEmpty()) }
    private val key = field(
        EditText(owner), strings[R.string.translation_api_key],
        strings[if (saved == null) R.string.translation_api_key_hint else R.string.translation_api_key_saved],
        InputType.TYPE_TEXT_VARIATION_PASSWORD,
    ).apply { transformationMethod = PasswordTransformationMethod.getInstance() }
    private val dropdown = ImageButton(owner, null, android.R.attr.borderlessButtonStyle).apply {
        contentDescription = strings[R.string.translation_choose_model]
        val icon = owner.outlookResourceId("ic_fluent_chevron_down_20_regular", "drawable")
        setImageResource(if (icon == 0) android.R.drawable.arrow_down_float else icon)
        imageTintList = key.textColors
    }
    private val model: AutoCompleteTextView = field(
        AutoCompleteTextView(owner), strings[R.string.translation_model], strings[R.string.translation_model_hint],
    ).apply {
        threshold = 1
        setText(saved?.model.orEmpty(), false)
    }
    private val modelStatus = TextView(owner).apply {
        textSize = 13f
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        aiForm.addView(this)
    }
    private val microsoftKey = field(
        EditText(owner), strings[R.string.translation_azure_key],
        strings[if (savedMicrosoft == null) R.string.translation_azure_key_hint else R.string.translation_azure_key_saved],
        InputType.TYPE_TEXT_VARIATION_PASSWORD, microsoftForm,
    ).apply { transformationMethod = PasswordTransformationMethod.getInstance() }
    private val region = field(
        EditText(owner), strings[R.string.translation_azure_region], strings[R.string.translation_azure_region_hint],
        container = microsoftForm,
    ).apply { setText(savedMicrosoft?.region.orEmpty()) }
    private val notice = TextView(owner).apply { textSize = 13f }
    private val status = TextView(owner).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        setPadding(0, dp(6), 0, dp(6))
    }
    private val test = Button(owner, null, android.R.attr.borderlessButtonStyle).apply {
        text = strings[R.string.translation_test]
        isAllCaps = false
        setOnClickListener { submit(testOnly = true) }
    }
    private lateinit var dialog: AlertDialog
    private var task: TranslationClient.Task? = null
    private var discovery: TranslationClient.Task? = null
    private var choices = emptyList<String>()

    fun show(onDismiss: () -> Unit) {
        fun watch(onChange: () -> Unit) = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                status.text = ""
                onChange()
            }
        }

        val credentialsChanged = watch {
            cancelDiscovery()
            if (choices.isNotEmpty()) {
                choices = emptyList()
                model.setAdapter(ArrayAdapter<String>(owner, android.R.layout.simple_dropdown_item_1line))
            }
        }
        address.addTextChangedListener(credentialsChanged)
        key.addTextChangedListener(credentialsChanged)
        microsoftKey.addTextChangedListener(watch {})
        region.addTextChangedListener(watch {})
        // Discover on entry into the model field, never on partial key or URL keystrokes.
        with(model) {
            addTextChangedListener(watch {})
            setOnFocusChangeListener { _, focused -> if (focused) showModels() }
        }
        dropdown.setOnClickListener {
            if (model.hasFocus()) showModels() else model.requestFocus()
        }
        engines.setOnCheckedChangeListener { group, id ->
            val engine = group.findViewById<RadioButton>(id)?.tag as? Engine ?: return@setOnCheckedChangeListener
            if (selectedEngine != engine) {
                selectedEngine = engine
                cancelDiscovery()
                status.text = ""
                updateForm()
            }
        }
        with(form) {
            addView(engines, MATCH_PARENT, WRAP_CONTENT)
            addView(bilingual, MATCH_PARENT, WRAP_CONTENT)
            addView(aiForm, MATCH_PARENT, WRAP_CONTENT)
            addView(microsoftForm, MATCH_PARENT, WRAP_CONTENT)
            addView(notice)
            addView(test)
            addView(status)
        }
        val page = LinearLayout(owner).apply {
            orientation = LinearLayout.VERTICAL
            addView(enabled, MATCH_PARENT, WRAP_CONTENT)
            addView(form, MATCH_PARENT, WRAP_CONTENT)
        }
        enabled.setOnCheckedChangeListener { _, checked ->
            if (!checked) cancelDiscovery()
            updateForm()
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
            window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            setOnDismissListener {
                task?.cancel()
                cancelDiscovery()
                key.setText("")
                microsoftKey.setText("")
                onDismiss()
            }
            updateForm()
            show()
            updateClearButton()
            getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { submit(testOnly = false) }
            getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
                settings.clearTranslation(selectedEngine)
                refresh()
                dismiss()
            }
        }
    }

    private fun updateForm() {
        form.visibility = if (enabled.isChecked) View.VISIBLE else View.GONE
        aiForm.visibility = if (selectedEngine == Engine.OPEN_AI) View.VISIBLE else View.GONE
        microsoftForm.visibility = if (selectedEngine == Engine.MICROSOFT) View.VISIBLE else View.GONE
        notice.text = with(strings) {
            when (selectedEngine) {
                Engine.OPEN_AI -> getString(R.string.translation_notice, get(R.string.translation_ai_notice))
                Engine.MICROSOFT -> getString(R.string.translation_notice, get(R.string.translation_azure_notice))
                Engine.MICROSOFT_EDGE -> get(R.string.translation_edge_notice)
            }
        }
        if (dialog.isShowing) updateClearButton()
    }

    private fun updateClearButton() {
        val hasConfig = when (selectedEngine) {
            Engine.OPEN_AI -> saved != null
            Engine.MICROSOFT -> savedMicrosoft != null
            Engine.MICROSOFT_EDGE -> false
        }
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.visibility =
            if (enabled.isChecked && hasConfig) View.VISIBLE else View.GONE
    }

    fun dismiss() {
        task?.cancel()
        cancelDiscovery()
        if (::dialog.isInitialized) dialog.dismiss()
    }

    private fun cancelDiscovery() {
        discovery?.cancel()
        discovery = null
        model.dismissDropDown()
        modelStatus.text = ""
    }

    private fun showModels() {
        if (selectedEngine != Engine.OPEN_AI) return
        if (task != null || discovery != null || !enabled.isChecked) return
        if (!::dialog.isInitialized || !dialog.isShowing) return
        if (choices.isNotEmpty()) {
            openDropdown()
            return
        }
        val url = address.text.toString().trim()
        val secret = key.text.toString().trim()
        if (url.isEmpty() || (secret.isEmpty() && saved == null)) {
            modelStatus.text = strings[R.string.translation_models_credentials]
            return
        }
        modelStatus.text = strings[R.string.translation_models_loading]
        val initial = model.text.toString()
        discovery = settings.translationClient.submit({ models(url, secret, saved) }) loaded@{ result ->
            discovery = null
            if (!dialog.isShowing || owner.run { isDestroyed || isFinishing }) return@loaded
            choices = result.getOrDefault(emptyList())
            if (choices.isEmpty()) {
                val reason = result.exceptionOrNull()?.let { TranslationClient.failure(it).description(strings) }
                    ?: strings[R.string.translation_models_empty]
                modelStatus.text = strings.getString(R.string.translation_models_manual, reason)
            } else {
                modelStatus.text = ""
                if (model.run { hasFocus() && text.toString() == initial }) openDropdown()
            }
        }
    }

    private fun openDropdown() {
        with(model) {
            if (!isAttachedToWindow || !hasWindowFocus()) return
            setAdapter(ArrayAdapter(owner, android.R.layout.simple_dropdown_item_1line, choices))
            showDropDown()
        }
    }

    // Read only the selected form on the UI thread. Keystore work stays on the worker.
    private fun configBuilder(): () -> TranslationConfig {
        when (selectedEngine) {
            Engine.OPEN_AI -> {
                val url = address.text.toString().trim()
                val id = model.text.toString().trim()
                val secret = key.text.toString().trim()
                return { TranslationConfig.fromInput(url, id, secret, saved) }
            }

            Engine.MICROSOFT -> {
                val location = region.text.toString().trim()
                val secret = microsoftKey.text.toString().trim()
                return { TranslationConfig.microsoft(location, secret, savedMicrosoft) }
            }

            Engine.MICROSOFT_EDGE -> return { TranslationConfig.microsoftEdge }
        }
    }

    private fun submit(testOnly: Boolean) {
        if (task != null) return
        cancelDiscovery()
        if (!enabled.isChecked) {
            settings.translationEnabled = false
            refresh()
            dialog.dismiss()
            return
        }
        val buildConfig = configBuilder()
        val showBoth = bilingual.isChecked
        setBusy(true)
        status.text = strings[if (testOnly) R.string.translation_testing else R.string.translation_saving]
        task = settings.translationClient.submit({
            val config = buildConfig()
            if (testOnly) translate(config, listOf("Hello, how are you?"))
            config
        }) completed@{ result ->
            task = null
            if (!dialog.isShowing || owner.run { isDestroyed || isFinishing }) return@completed
            setBusy(false)
            result.fold(
                onSuccess = { config ->
                    if (testOnly) {
                        status.text = strings[R.string.translation_test_success]
                    } else {
                        settings.saveTranslation(config, showBoth)
                        refresh()
                        dialog.dismiss()
                    }
                },
                onFailure = { status.text = TranslationClient.failure(it).description(strings) },
            )
        }
    }

    private fun setBusy(busy: Boolean) {
        listOf(enabled, bilingual, address, key, model, dropdown, microsoftKey, region, test)
            .forEach { it.isEnabled = !busy }
        with(engines) {
            for (index in 0 until childCount) getChildAt(index).isEnabled = !busy
        }
        with(dialog) {
            getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = !busy
            getButton(AlertDialog.BUTTON_NEUTRAL)?.isEnabled = !busy
        }
    }

    private fun <T : EditText> field(
        input: T,
        title: String,
        placeholder: String,
        variation: Int = 0,
        container: LinearLayout = aiForm,
    ): T {
        input.apply {
            id = View.generateViewId()
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or variation or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            textSize = 15f
            hint = placeholder
        }
        with(container) {
            addView(TextView(owner).apply {
                text = title
                labelFor = input.id
                setPadding(0, dp(8), 0, 0)
            })
            if (input is AutoCompleteTextView) {
                val row = LinearLayout(owner).apply {
                    id = View.generateViewId()
                    gravity = Gravity.CENTER_VERTICAL
                    addView(input, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                    addView(dropdown, dp(48), dp(48))
                }
                input.dropDownAnchor = row.id
                addView(row, MATCH_PARENT, WRAP_CONTENT)
            } else {
                addView(input, MATCH_PARENT, WRAP_CONTENT)
            }
        }
        return input
    }

    private fun dp(value: Int) = (owner.resources.displayMetrics.density * value).roundToInt()
}
