package io.github.buffcow.betteroutlook.hook.translation.ui.form

import android.app.Activity
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.method.PasswordTransformationMethod
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.AutoCompleteTextView
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.StringRes
import io.github.buffcow.betteroutlook.hook.settings.FeatureSettings
import io.github.buffcow.betteroutlook.hook.translation.engine.TranslationEngine
import io.github.buffcow.betteroutlook.hook.translation.engine.TranslationProvider
import io.github.buffcow.betteroutlook.resource.ModuleResources
import io.github.buffcow.betteroutlook.resource.dp

/**
 * Builds credential fields shared by configurable translators and snapshots input before background work.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/24 10:50</p>
 */
internal abstract class EngineForm<T : TranslationEngine>(
    protected val owner: Activity,
    private val settings: FeatureSettings,
    protected val strings: ModuleResources,
    val provider: TranslationProvider<T>,
) {
    val view = LinearLayout(owner).apply { orientation = LinearLayout.VERTICAL }
    protected var saved = settings.translationEngine(provider)
        private set
    val canClear get() = saved != null
    private val controls = mutableListOf<View>()
    private val defaults = mutableMapOf<CheckBox, Boolean>()
    private val keyHints = mutableMapOf<EditText, Pair<Int, Int>>()

    // Read only the selected form on the UI thread. Keystore work stays on the worker.
    abstract fun snapshot(): () -> T

    open fun cancelPending() = Unit

    protected open fun onEdited(input: EditText) = Unit

    fun bind(onChange: () -> Unit) {
        defaults.keys.forEach { it.setOnCheckedChangeListener { _, _ -> onChange() } }
        controls.filterIsInstance<EditText>().forEach { input ->
            input.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    onChange()
                    onEdited(input)
                }
            })
        }
    }

    fun setBusy(busy: Boolean) {
        view.isEnabled = !busy
        controls.forEach { it.isEnabled = !busy }
    }

    fun onSaved() {
        saved = settings.translationEngine(provider)
        keyHints.forEach { (input, hints) ->
            input.apply {
                hint = strings[hints.second]
                setText("")
            }
        }
    }

    fun onCleared() {
        cancelPending()
        saved = null
        defaults.forEach { (input, value) -> input.isChecked = value }
        controls.filterIsInstance<EditText>().forEach { it.setText("") }
        keyHints.forEach { (input, hints) -> input.hint = strings[hints.first] }
    }

    fun dispose() {
        cancelPending()
        keyHints.keys.forEach { it.setText("") }
    }

    protected fun keyField(@StringRes label: Int, @StringRes hint: Int, @StringRes savedHint: Int) =
        field(EditText(owner), label, if (canClear) savedHint else hint, InputType.TYPE_TEXT_VARIATION_PASSWORD)
            .apply {
                transformationMethod = PasswordTransformationMethod.getInstance()
                keyHints[this] = hint to savedHint
            }

    protected fun option(@StringRes title: Int, savedValue: Boolean?, default: Boolean) = CheckBox(owner).apply {
        text = strings[title]
        isChecked = savedValue ?: default
        isSaveEnabled = false
        minHeight = owner.dp(48)
        controls.add(this)
        defaults[this] = default
        view.addView(this, MATCH_PARENT, WRAP_CONTENT)
    }

    protected fun <V : EditText> field(
        input: V,
        @StringRes title: Int,
        @StringRes placeholder: Int,
        variation: Int = 0,
        dropdown: ImageButton? = null,
    ): V {
        controls.add(input)
        input.apply {
            id = View.generateViewId()
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or variation or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            textSize = 15f
            hint = strings[placeholder]
        }
        with(view) {
            addView(TextView(owner).apply {
                text = strings[title]
                labelFor = input.id
                setPadding(0, owner.dp(8), 0, 0)
            })
            if (input is AutoCompleteTextView && dropdown != null) {
                controls.add(dropdown)
                val row = LinearLayout(owner).apply {
                    id = View.generateViewId()
                    gravity = Gravity.CENTER_VERTICAL
                    addView(input, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                    addView(dropdown, owner.dp(48), owner.dp(48))
                }
                input.dropDownAnchor = row.id
                addView(row, MATCH_PARENT, WRAP_CONTENT)
            } else {
                addView(input, MATCH_PARENT, WRAP_CONTENT)
            }
        }
        return input
    }

    protected fun EditText.inputValue() = text.toString().trim()

    companion object {
        /** Creates one set of editable fields per dialog. Providers with no user input need no form. */
        fun createAll(owner: Activity, settings: FeatureSettings, strings: ModuleResources) =
            listOf<EngineForm<*>>(
                AzureForm(owner, settings, strings),
                OpenAIForm(owner, settings, strings),
            ).associateBy { it.provider }
    }
}
