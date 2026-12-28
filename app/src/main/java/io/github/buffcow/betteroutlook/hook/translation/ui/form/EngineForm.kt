package io.github.buffcow.betteroutlook.hook.translation.ui.form

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.method.PasswordTransformationMethod
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.StringRes
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.settings.FeatureSettings
import io.github.buffcow.betteroutlook.hook.settings.ui.SettingsPalette
import io.github.buffcow.betteroutlook.hook.settings.ui.SettingsSwitch
import io.github.buffcow.betteroutlook.hook.settings.ui.bindSwitchAccessibility
import io.github.buffcow.betteroutlook.hook.translation.engine.AzureTranslatorEngine
import io.github.buffcow.betteroutlook.hook.translation.engine.DeepLTranslatorEngine
import io.github.buffcow.betteroutlook.hook.translation.engine.GoogleTranslateEngine
import io.github.buffcow.betteroutlook.hook.translation.engine.OpenAICompatibleEngine
import io.github.buffcow.betteroutlook.hook.translation.engine.TranslationEngine
import io.github.buffcow.betteroutlook.hook.translation.engine.TranslationProvider
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationClient
import io.github.buffcow.betteroutlook.resource.ModuleResources
import io.github.buffcow.betteroutlook.resource.dp
import io.github.buffcow.betteroutlook.resource.outlookResourceId
import kotlin.math.roundToInt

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
    protected val palette = SettingsPalette(owner)
    val view = LinearLayout(owner).apply { orientation = LinearLayout.VERTICAL }
    protected var saved = settings.translationEngine(provider)
        private set
    open val canClear get() = saved != null

    @get:StringRes
    open val clearLabel get() = R.string.translation_clear_engine
    open val clearConfirmation get() = strings.getString(R.string.settings_confirm_clear, strings[provider.title])
    open val notice get() = strings.getString(R.string.translation_notice, strings[provider.notice])
    private val controls = mutableListOf<View>()
    private val optionRows = mutableListOf<View>()
    private val defaults = mutableMapOf<SettingsSwitch, Boolean>()

    private enum class KeyState(val boundToSavedEndpoint: Boolean) {
        EMPTY(false), LOADING(true), SAVED(true), PARTIAL_EDIT(true), MANUAL(false), FAILED(true)
    }

    private var keyInput: EditText? = null
    private var keyHint: CharSequence = ""
    private var decryptKey: ((T) -> String)? = null
    private var keyLoad: TranslationClient.Task? = null
    private var keyState = KeyState.EMPTY
    private var availabilityChanged: () -> Unit = {}
    val canSubmit get() = keyState != KeyState.LOADING && keyState != KeyState.FAILED
    private val draftFields = mutableMapOf<String, EditText>()
    private val draftOptions = mutableMapOf<String, SettingsSwitch>()
    private var hasOptions = false
    private var populating = false

    // Read only the selected form on the UI thread. Keystore work stays on the worker.
    abstract fun snapshot(): () -> T

    open fun cancelPending() = Unit

    open fun onTestSucceeded() = Unit

    protected open fun onSavedKeyLoaded() = Unit

    protected open fun onEdited(input: EditText) = Unit

    protected open fun acceptsSavedKey(engine: T) = true

    // Recheck at both consumers (model discovery and the engine snapshot), even if an
    // address was restored or updated without delivering a text change notification.
    protected fun keyValue(): String {
        if (!canSubmit || (keyState.boundToSavedEndpoint && saved?.let(::acceptsSavedKey) != true)) return ""
        return keyInput?.inputValue().orEmpty()
    }

    // Opt in by field name. Password controls never participate in saved instance state.
    fun saveDraft(state: Bundle) {
        draftFields.forEach { (name, input) ->
            val value = input.text.toString()
            if (value.length <= 4096) state.putString(name, value)
        }
        draftOptions.forEach { (name, input) -> state.putBoolean(name, input.isChecked) }
        // Do not silently replace an unsaved or deliberately erased key with the old one.
        state.putBoolean(KEY_EDITED, keyState == KeyState.MANUAL || keyState == KeyState.PARTIAL_EDIT)
    }

    fun restoreDraft(state: Bundle) {
        draftFields.forEach { (name, input) -> state.getString(name)?.let { input.setText(it) } }
        draftOptions.forEach { (name, input) -> if (state.containsKey(name)) input.isChecked = state.getBoolean(name) }
        if (state.getBoolean(KEY_EDITED)) keyState = KeyState.MANUAL
    }

    fun bind(onChange: () -> Unit, onAvailabilityChanged: () -> Unit) {
        availabilityChanged = onAvailabilityChanged
        defaults.keys.forEach { it.setOnCheckedChangeListener { _, _ -> onChange() } }
        controls.filterIsInstance<EditText>().forEach { input ->
            input.addTextChangedListener(object : TextWatcher {
                private var replacedEntireKey = false

                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                    replacedEntireKey = start == 0 && count == s?.length
                }

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    if (populating) return
                    if (input === keyInput) {
                        // Editing a suffix can leave most of a saved secret in the field.
                        val partial = keyState.boundToSavedEndpoint && !replacedEntireKey
                        updateKeyState(if (partial) KeyState.PARTIAL_EDIT else KeyState.MANUAL)
                    } else if (keyState.boundToSavedEndpoint && saved?.let(::acceptsSavedKey) != true) {
                        resetKey()
                    }
                    onChange()
                    onEdited(input)
                }
            })
        }
        // Wait until restoreDraft has supplied the actual address before decrypting.
        val initial = saved ?: return
        val decrypt = decryptKey ?: return
        if (keyState == KeyState.EMPTY && acceptsSavedKey(initial)) loadSavedKey(initial, decrypt)
    }

    open fun setBusy(busy: Boolean) {
        view.isEnabled = !busy
        controls.forEach { it.isEnabled = !busy }
        optionRows.forEach {
            it.isEnabled = !busy
            it.alpha = if (busy) 0.45f else 1f
        }
    }

    fun onSaved() {
        saved = settings.translationEngine(provider)
        if (keyInput != null) updateKeyState(KeyState.SAVED)
    }

    fun onCleared() {
        cancelPending()
        saved = null
        resetKey()
        defaults.forEach { (input, value) -> input.isChecked = value }
        controls.filterIsInstance<EditText>().filterNot { it === keyInput }.forEach { it.setText("") }
    }

    fun dispose() {
        availabilityChanged = {}
        cancelPending()
        resetKey()
    }

    protected fun keyField(@StringRes label: Int, @StringRes hint: Int, decrypt: (T) -> String) =
        field(EditText(owner), label, hint, InputType.TYPE_TEXT_VARIATION_PASSWORD)
            .apply {
                transformationMethod = PasswordTransformationMethod.getInstance()
                keyInput = this
                keyHint = this.hint
                decryptKey = decrypt
            }

    private fun updateKeyState(next: KeyState) {
        if (keyState == next) return
        keyLoad?.cancel()
        keyLoad = null
        val wasAvailable = canSubmit
        keyState = next
        keyInput?.hint = when (next) {
            KeyState.LOADING -> strings[R.string.translation_key_loading]
            KeyState.FAILED -> strings[R.string.translation_error_key_unavailable]
            else -> keyHint
        }
        if (wasAvailable != canSubmit) availabilityChanged()
    }

    private fun setKeyText(value: String) {
        populating = true
        try {
            keyInput?.setText(value)
        } finally {
            populating = false
        }
    }

    private fun resetKey() {
        setKeyText("")
        updateKeyState(KeyState.EMPTY)
    }

    private fun loadSavedKey(initial: T, decrypt: (T) -> String) {
        updateKeyState(KeyState.LOADING)
        keyLoad = settings.translationClient.submit({ decrypt(initial) }) loaded@{ result ->
            keyLoad = null
            if (owner.run { isDestroyed || isFinishing } || keyState != KeyState.LOADING) return@loaded
            if (saved !== initial || !acceptsSavedKey(initial)) return@loaded resetKey()
            val value = result.getOrNull()
            if (value.isNullOrEmpty()) {
                updateKeyState(KeyState.FAILED)
            } else {
                setKeyText(value)
                updateKeyState(KeyState.SAVED)
                onSavedKeyLoaded()
            }
        }
    }

    protected fun option(@StringRes title: Int, savedValue: Boolean?, default: Boolean): SettingsSwitch {
        val toggle = SettingsSwitch(owner, palette).apply {
            isChecked = savedValue ?: default
            isFocusable = false
            isClickable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val dividerHeight = maxOf(1, (owner.resources.displayMetrics.density * 0.5f).roundToInt())
        val divider = View(owner).apply { setBackgroundColor(palette.divider) }
        val row = LinearLayout(owner).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = owner.dp(52)
            setPaddingRelative(0, owner.dp(10), 0, owner.dp(10))
            background = palette.rowRipple()
            isFocusable = true
            isScreenReaderFocusable = true
            setOnClickListener {
                if (isEnabled) toggle.isChecked = !toggle.isChecked
            }
            addView(TextView(owner).apply {
                text = strings[title]
                textSize = 15f
                setTextColor(palette.primary)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = owner.dp(16) })
            addView(toggle)
        }
        bindSwitchAccessibility(row, toggle)
        draftOptions[title.toString()] = toggle
        controls.add(toggle)
        optionRows.add(row)
        defaults[toggle] = default
        with(view) {
            addView(divider, LinearLayout.LayoutParams(MATCH_PARENT, dividerHeight).apply {
                topMargin = if (hasOptions) 0 else owner.dp(12)
            })
            addView(row, MATCH_PARENT, WRAP_CONTENT)
        }
        hasOptions = true
        return toggle
    }

    protected fun <V : EditText> field(
        input: V,
        @StringRes title: Int,
        @StringRes placeholder: Int,
        variation: Int = 0,
        dropdown: ImageButton? = null,
        draftName: String? = null,
    ): V {
        if (draftName != null) {
            require(variation != InputType.TYPE_TEXT_VARIATION_PASSWORD)
            draftFields[draftName] = input
        }
        controls.add(input)
        val isDropdown = input is AutoCompleteTextView && dropdown != null
        input.apply {
            id = View.generateViewId()
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or variation or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            textSize = 15f
            minHeight = owner.dp(46)
            setTextColor(palette.primary)
            setHintTextColor(palette.secondary)
            hint = strings[placeholder]
            if (isDropdown) {
                background = null
                setPaddingRelative(owner.dp(12), owner.dp(10), owner.dp(4), owner.dp(10))
            } else {
                background = palette.inputBackground(owner)
                setPaddingRelative(owner.dp(12), owner.dp(10), owner.dp(12), owner.dp(10))
            }
        }
        with(view) {
            val isFirst = childCount == 0
            addView(TextView(owner).apply {
                val appearance = owner.outlookResourceId("TextAppearance.Outlook.Body2Strong", "style")
                if (appearance != 0) {
                    setTextAppearance(appearance)
                } else {
                    textSize = 13f
                    setTypeface(typeface, Typeface.BOLD)
                }
                text = strings[title]
                labelFor = input.id
                setTextColor(palette.secondary)
                setPadding(0, if (isFirst) 0 else owner.dp(12), 0, owner.dp(6))
            })
            if (input is AutoCompleteTextView && dropdown != null) {
                controls.add(dropdown)
                val row = LinearLayout(owner).apply {
                    id = View.generateViewId()
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = owner.dp(46)
                    background = palette.inputBackground(owner)
                    setAddStatesFromChildren(true)
                    addView(input, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                    addView(dropdown, owner.dp(44), owner.dp(44))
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
        private const val KEY_EDITED = "keyEdited"

        /** Creates one set of editable fields per dialog. Providers with no user input need no form. */
        fun createAll(
            owner: Activity,
            settings: FeatureSettings,
            strings: ModuleResources,
            only: TranslationProvider<*>? = null,
        ) = buildMap {
            if (only == null || only == GoogleTranslateEngine) put(GoogleTranslateEngine, GoogleForm(owner, settings, strings))
            if (only == null || only == AzureTranslatorEngine) put(AzureTranslatorEngine, AzureForm(owner, settings, strings))
            if (only == null || only == OpenAICompatibleEngine) put(OpenAICompatibleEngine, OpenAIForm(owner, settings, strings))
            if (only == null || only == DeepLTranslatorEngine) put(DeepLTranslatorEngine, DeepLForm(owner, settings, strings))
        }
    }
}
