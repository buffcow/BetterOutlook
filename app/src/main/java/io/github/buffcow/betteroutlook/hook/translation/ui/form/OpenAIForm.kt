package io.github.buffcow.betteroutlook.hook.translation.ui.form

import android.app.Activity
import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.ImageButton
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.settings.FeatureSettings
import io.github.buffcow.betteroutlook.hook.translation.engine.OpenAICompatibleEngine
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationClient
import io.github.buffcow.betteroutlook.hook.translation.ui.TranslationStatusView
import io.github.buffcow.betteroutlook.resource.ModuleResources
import io.github.buffcow.betteroutlook.resource.outlookResourceId

/**
 * Edits an OpenAI-compatible endpoint and offers cancellable model discovery alongside manual input.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/24 10:50</p>
 */
internal class OpenAIForm(owner: Activity, settings: FeatureSettings, strings: ModuleResources) :
    EngineForm<OpenAICompatibleEngine>(owner, settings, strings, OpenAICompatibleEngine) {
    private val client = settings.translationClient
    private val address = field(
        EditText(owner), R.string.translation_api_url, R.string.translation_api_url_example,
        InputType.TYPE_TEXT_VARIATION_URI,
    ).apply { setText(saved?.address.orEmpty()) }
    private val key = keyField(
        R.string.translation_api_key, R.string.translation_api_key_hint, R.string.translation_api_key_saved,
    )
    private val dropdown = ImageButton(owner, null, android.R.attr.borderlessButtonStyle).apply {
        contentDescription = strings[R.string.translation_choose_model]
        val icon = owner.outlookResourceId("ic_fluent_chevron_down_20_regular", "drawable")
        setImageResource(if (icon == 0) android.R.drawable.arrow_down_float else icon)
        imageTintList = key.textColors
    }
    private val model = field(
        AutoCompleteTextView(owner), R.string.translation_model, R.string.translation_model_hint, dropdown = dropdown,
    ).apply {
        threshold = 1
        setText(saved?.model.orEmpty(), false)
    }
    private val modelStatus = TranslationStatusView(owner).apply {
        textSize = 13f
        view.addView(this)
    }
    private val streaming = option(R.string.translation_ai_streaming, saved?.streaming, default = true)
    private val disableReasoning = option(
        R.string.translation_ai_disable_reasoning, saved?.disableReasoning, default = false,
    )
    private var discovery: TranslationClient.Task? = null
    private var choices = emptyList<String>()

    init {
        // Discover on entry into the model field, never on partial key or URL keystrokes.
        model.setOnFocusChangeListener { _, focused -> if (focused) showModels() }
        dropdown.setOnClickListener {
            with(model) { if (hasFocus()) showModels() else requestFocus() }
        }
    }

    override fun snapshot(): () -> OpenAICompatibleEngine {
        val url = address.inputValue()
        val id = model.inputValue()
        val secret = key.inputValue()
        val previous = saved
        val stream = streaming.isChecked
        val noReasoning = disableReasoning.isChecked
        return { OpenAICompatibleEngine.fromInput(url, id, secret, previous, stream, noReasoning) }
    }

    override fun onEdited(input: EditText) {
        if (input !== address && input !== key) return
        cancelPending()
        if (choices.isNotEmpty()) {
            choices = emptyList()
            model.setAdapter(ArrayAdapter<String>(owner, android.R.layout.simple_dropdown_item_1line))
        }
    }

    override fun cancelPending() {
        discovery?.cancel()
        discovery = null
        model.dismissDropDown()
        modelStatus.clear()
    }

    private fun showModels() {
        if (discovery != null || view.run { !isEnabled || !isShown }) return
        if (choices.isNotEmpty()) {
            openDropdown()
            return
        }
        val url = address.inputValue()
        val secret = key.inputValue()
        val previous = saved
        if (url.isEmpty() || (secret.isEmpty() && previous == null)) {
            modelStatus.info(strings[R.string.translation_models_credentials])
            return
        }
        modelStatus.info(strings[R.string.translation_models_loading])
        val initial = model.text.toString()
        discovery = client.submit({ OpenAICompatibleEngine.models(this, url, secret, previous) }) loaded@{ result ->
            discovery = null
            if (!view.isShown || owner.run { isDestroyed || isFinishing }) return@loaded
            choices = result.getOrDefault(emptyList())
            if (choices.isEmpty()) {
                val reason = result.exceptionOrNull()?.let { TranslationClient.failure(it).description(strings) }
                    ?: strings[R.string.translation_models_empty]
                modelStatus.failure(strings.getString(R.string.translation_models_manual, reason))
            } else {
                modelStatus.clear()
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
}
