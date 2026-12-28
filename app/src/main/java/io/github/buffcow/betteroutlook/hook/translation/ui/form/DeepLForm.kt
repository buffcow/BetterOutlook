package io.github.buffcow.betteroutlook.hook.translation.ui.form

import android.app.Activity
import android.view.View
import android.widget.EditText
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.hook.settings.FeatureSettings
import io.github.buffcow.betteroutlook.hook.translation.engine.DeepLTranslatorEngine
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationClient
import io.github.buffcow.betteroutlook.resource.ModuleResources

/**
 * Edits the DeepL API key and leaves endpoint selection to the engine for both testing and saving.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/28 11:31</p>
 */
internal class DeepLForm(owner: Activity, settings: FeatureSettings, strings: ModuleResources) :
    EngineForm<DeepLTranslatorEngine>(owner, settings, strings, DeepLTranslatorEngine) {
    private val client = settings.translationClient
    private val key = keyField(R.string.translation_api_key, R.string.translation_api_key_hint) { it.decryptKey() }
    private var query: TranslationClient.Task? = null
    private var pendingRefresh = false
    private val usage = DeepLUsageView(owner, palette, strings, ::refreshIfReady, ::refreshUsage)

    init {
        view.addView(usage)
    }

    override fun snapshot(): () -> DeepLTranslatorEngine {
        val secret = keyValue()
        val previous = saved
        return { DeepLTranslatorEngine.fromInput(secret, previous) }
    }

    override fun onSavedKeyLoaded() = scheduleRefresh()

    override fun onTestSucceeded() = scheduleRefresh()

    private fun scheduleRefresh() {
        // The compatibility dialog binds all engines at once. Wait until DeepL is actually visible.
        pendingRefresh = true
        refreshIfReady()
    }

    override fun onEdited(input: EditText) {
        pendingRefresh = false
        usage.clear()
        cancelPending()
    }

    override fun setBusy(busy: Boolean) {
        super.setBusy(busy)
        updateControls()
        refreshIfReady()
    }

    override fun cancelPending() {
        query?.cancel()
        query = null
        updateControls()
    }

    private fun updateControls() = with(usage) {
        val available = canSubmit && !key.text.isNullOrBlank()
        if (!available) {
            pendingRefresh = false
            clear()
        }
        visibility = if (available) View.VISIBLE else View.GONE
        updateRefresh(available && view.isEnabled, loading = query != null)
    }

    private fun refreshIfReady() {
        if (pendingRefresh) refreshUsage()
    }

    private fun refreshUsage() {
        if (query != null || !view.isEnabled || !usage.isShown || owner.run { isFinishing || isDestroyed }) return
        val secret = keyValue()
        if (secret.isEmpty()) return
        pendingRefresh = false
        query = client.submit({ DeepLTranslatorEngine.usage(this, secret) }) loaded@{ result ->
            query = null
            if (owner.run { isFinishing || isDestroyed } || keyValue() != secret) return@loaded
            updateControls()
            result.fold(
                onSuccess = usage::display,
                onFailure = { usage.failure(TranslationClient.failure(it).description(strings)) },
            )
        }
        updateControls()
    }
}
