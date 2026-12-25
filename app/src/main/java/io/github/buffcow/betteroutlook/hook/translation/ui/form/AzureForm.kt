package io.github.buffcow.betteroutlook.hook.translation.ui.form

import android.app.Activity
import android.widget.EditText
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.settings.FeatureSettings
import io.github.buffcow.betteroutlook.hook.translation.engine.AzureTranslatorEngine
import io.github.buffcow.betteroutlook.resource.ModuleResources

/**
 * Edits the Azure subscription key and region without exposing a previously saved key.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/24 10:50</p>
 */
internal class AzureForm(owner: Activity, settings: FeatureSettings, strings: ModuleResources) :
    EngineForm<AzureTranslatorEngine>(owner, settings, strings, AzureTranslatorEngine) {
    private val key = keyField(
        R.string.translation_azure_key, R.string.translation_azure_key_hint, R.string.translation_azure_key_saved,
    )
    private val region = field(
        EditText(owner), R.string.translation_azure_region, R.string.translation_azure_region_hint, draftName = "region",
    ).apply { setText(saved?.region.orEmpty()) }

    override fun snapshot(): () -> AzureTranslatorEngine {
        val location = region.inputValue()
        val secret = key.inputValue()
        val previous = saved
        return { AzureTranslatorEngine.fromInput(location, secret, previous) }
    }
}
