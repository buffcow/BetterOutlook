package io.github.buffcow.betteroutlook.hook.translation.ui.form

import android.app.Activity
import android.text.InputType
import android.widget.EditText
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.settings.FeatureSettings
import io.github.buffcow.betteroutlook.hook.translation.engine.GoogleTranslateEngine
import io.github.buffcow.betteroutlook.resource.ModuleResources

/**
 * Edits the optional Google Translate server and snapshots the address for testing or saving.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/28 16:35</p>
 */
internal class GoogleForm(owner: Activity, settings: FeatureSettings, strings: ModuleResources) :
    EngineForm<GoogleTranslateEngine>(owner, settings, strings, GoogleTranslateEngine) {
    private val address = field(
        EditText(owner), R.string.translation_google_server, R.string.translation_google_server_hint,
        InputType.TYPE_TEXT_VARIATION_URI, draftName = "address",
    ).apply { setText(saved?.address.orEmpty()) }

    override val canClear get() = saved?.address != null
    override val clearLabel get() = R.string.translation_google_reset
    override val clearConfirmation get() = strings[R.string.translation_google_confirm_reset]
    override val notice get() = strings[provider.notice]

    override fun snapshot(): () -> GoogleTranslateEngine {
        val url = address.inputValue()
        return { GoogleTranslateEngine.fromInput(url) }
    }
}
